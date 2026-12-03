package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.firestore.OperationType
import com.example.data.firestore.handleFirestoreError
import com.example.data.model.AgeRating
import com.example.data.model.AppCategory
import com.example.data.model.AppStatus
import com.example.data.model.PublisherProfile
import com.example.data.model.StoreApp
import com.example.system.ApkInspector
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import android.util.Base64
import com.example.system.KyroCloudUrls
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class StorageUploadException(
    val httpCode: Int,
    override val message: String
) : IllegalStateException(message)

class PublisherRepository(
    private val db: FirebaseFirestore,
    private val httpClient: OkHttpClient,
    private val appContext: Context,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private val usernameRegex = Regex("^[a-zA-Z0-9_.]{3,30}$")

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing publisher actions.")

    fun observePublisherProfile(uid: String): Flow<PublisherProfile?> = flow {
        if (uid.isBlank()) {
            emit(null)
            return@flow
        }
        val path = "publishers/$uid"
        emitAll(
            db.collection("publishers").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(
                        PublisherProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(firestoreError ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeMyApps(uid: String): Flow<List<StoreApp>> = flow {
        if (uid.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "apps"
        emitAll(
            db.collection("apps")
                .whereEqualTo("publisherId", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        StoreApp::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt ?: it.createdAt }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(firestoreError ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createPublisherProfile(
        username: String,
        displayName: String,
        bio: String
    ): Result<Unit> {
        val trimmedUser = username.trim()
        val trimmedDisplay = displayName.trim()
        val trimmedBio = bio.trim()
        val lower = trimmedUser.lowercase()

        return try {
            val uid = requireUserId()
            require(usernameRegex.matches(trimmedUser)) { "Invalid username format" }
            require(trimmedDisplay.length in 2..60) { "Display name must be 2..60 chars" }
            require(trimmedBio.length <= 300) { "Bio max 300 chars" }

            val usernameDoc = db.collection("usernames").document(lower).get().await()
            if (usernameDoc.exists()) {
                return Result.failure(IllegalStateException("USERNAME_TAKEN"))
            }

            val batch = db.batch()
            batch.set(
                db.collection("usernames").document(lower),
                mapOf(
                    "userId" to uid,
                    "usernameLower" to lower,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            val profilePayload = mapOf<String, Any?>(
                "userId" to uid,
                "username" to trimmedUser,
                "usernameLower" to lower,
                "displayName" to trimmedDisplay,
                "bio" to trimmedBio.takeIf { it.isNotEmpty() },
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            batch.set(db.collection("publishers").document(uid), profilePayload)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "publishers/${auth.currentUser?.uid}")
            Result.failure(e)
        }
    }

    suspend fun publishNewApp(
        publisherUsername: String,
        appName: String,
        developerName: String,
        packageName: String,
        description: String,
        whatsNew: String,
        category: AppCategory,
        ageRating: AgeRating,
        iconUrl: String,
        screenshotUrls: List<String>,
        apkUrl: String,
        apkSizeBytes: Long,
        apkSha256: String,
        versionName: String,
        versionCode: Long,
        minSdk: Long
    ): Result<String> {
        val docRef = db.collection("apps").document()
        return try {
            val uid = requireUserId()
            val cleanScreenshots = screenshotUrls.map { ApkInspector.normalizeHttpsUrl(it) }.filter { it.isNotBlank() }.take(8)
            val normIcon = ApkInspector.normalizeHttpsUrl(iconUrl)
            val normApk = ApkInspector.normalizeHttpsUrl(apkUrl)
            require(appName.trim().length in 2..80)
            require(developerName.trim().length in 2..80)
            require(ApkInspector.isValidPackageName(packageName.trim()))
            require(description.trim().length in 10..4000)
            require(ApkInspector.isValidHttpsUrl(normIcon))
            require(ApkInspector.isValidHttpsUrl(normApk))
            require(cleanScreenshots.all { ApkInspector.isValidHttpsUrl(it) })
            require(apkSizeBytes > 0L)
            require(versionName.trim().length in 1..40)
            require(versionCode >= 1L)
            require(minSdk in 21L..36L)

            val keywords = ApkInspector.buildSearchKeywords(
                appName = appName.trim(),
                developerName = developerName.trim(),
                description = description.trim(),
                packageName = packageName.trim()
            )
            val app = StoreApp(
                publisherId = uid,
                publisherUsername = publisherUsername,
                appName = appName.trim(),
                developerName = developerName.trim(),
                packageName = packageName.trim(),
                description = description.trim(),
                whatsNew = whatsNew.trim(),
                category = category.name,
                ageRating = ageRating.name,
                iconUrl = normIcon,
                screenshotUrls = cleanScreenshots,
                apkUrl = normApk,
                apkSizeBytes = apkSizeBytes,
                apkSha256 = apkSha256.trim(),
                versionName = versionName.trim(),
                versionCode = versionCode,
                minSdk = minSdk,
                status = AppStatus.PUBLISHED.name,
                featured = false,
                searchKeywords = keywords
            )
            docRef.set(app.toCreateMap()).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateAppInfoOrVersion(
        existingApp: StoreApp,
        appName: String,
        developerName: String,
        description: String,
        whatsNew: String,
        category: AppCategory,
        ageRating: AgeRating,
        iconUrl: String,
        screenshotUrls: List<String>,
        apkUrl: String,
        apkSizeBytes: Long,
        apkSha256: String,
        versionName: String,
        versionCode: Long,
        minSdk: Long,
        status: AppStatus
    ): Result<Unit> {
        val path = "apps/${existingApp.id}"
        return try {
            val uid = requireUserId()
            check(existingApp.publisherId == uid) { "Only the owner publisher can update this app." }
            require(versionCode >= existingApp.versionCode) {
                "New versionCode ($versionCode) cannot be lower than current (${existingApp.versionCode})."
            }

            val cleanScreenshots = screenshotUrls.map { ApkInspector.normalizeHttpsUrl(it) }.filter { it.isNotBlank() }.take(8)
            val normIcon = ApkInspector.normalizeHttpsUrl(iconUrl)
            val normApk = ApkInspector.normalizeHttpsUrl(apkUrl)
            require(appName.trim().length in 2..80)
            require(developerName.trim().length in 2..80)
            require(description.trim().length in 10..4000)
            require(ApkInspector.isValidHttpsUrl(normIcon))
            require(ApkInspector.isValidHttpsUrl(normApk))
            require(cleanScreenshots.all { ApkInspector.isValidHttpsUrl(it) })
            require(apkSizeBytes > 0L)
            require(versionName.trim().length in 1..40)
            require(minSdk in 21L..36L)

            val keywords = ApkInspector.buildSearchKeywords(
                appName = appName.trim(),
                developerName = developerName.trim(),
                description = description.trim(),
                packageName = existingApp.packageName
            )

            val updates = mapOf<String, Any?>(
                "appName" to appName.trim(),
                "developerName" to developerName.trim(),
                "description" to description.trim(),
                "whatsNew" to whatsNew.trim(),
                "category" to category.name,
                "ageRating" to ageRating.name,
                "iconUrl" to normIcon,
                "screenshotUrls" to cleanScreenshots,
                "apkUrl" to normApk,
                "apkSizeBytes" to apkSizeBytes,
                "apkSha256" to apkSha256.trim(),
                "versionName" to versionName.trim(),
                "versionCode" to versionCode,
                "minSdk" to minSdk,
                "status" to status.name,
                "searchKeywords" to keywords,
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            db.collection("apps").document(existingApp.id).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteApp(app: StoreApp): Result<Unit> {
        val path = "apps/${app.id}"
        return try {
            val uid = requireUserId()
            check(app.publisherId == uid) { "Only the owner publisher can delete this app." }
            db.collection("apps").document(app.id).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    @Volatile
    private var resolvedStorageBucket: String? = null

    @Volatile
    private var storageBucketMissing: Boolean = false

    private val uploadHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.MINUTES)
            .writeTimeout(15, TimeUnit.MINUTES)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    class UploadPausedException : CancellationException("Upload paused by user or offline")

    suspend fun getAppById(appId: String): StoreApp? {
        if (appId.isBlank()) return null
        return runCatching {
            val snap = db.collection("apps").document(appId).get().await()
            if (snap.exists()) {
                snap.toObject(StoreApp::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            } else {
                null
            }
        }.getOrNull()
    }

    suspend fun deleteApkManifestIfOwned(apkUrl: String) {
        val manifestId = KyroCloudUrls.extractApkManifestId(apkUrl) ?: return
        runCatching {
            db.collection("apk_manifests").document(manifestId).delete().await()
        }
    }

    suspend fun deleteMediaIfOwned(mediaUrl: String) {
        val clean = ApkInspector.normalizeHttpsUrl(mediaUrl)
        val uri = runCatching { android.net.Uri.parse(clean) }.getOrNull() ?: return
        val mediaId = KyroCloudUrls.extractMediaId(uri) ?: return
        runCatching {
            db.collection("app_media").document(mediaId).delete().await()
        }
    }

    private fun probeAvailableStorageBucket(idToken: String): String? {
        resolvedStorageBucket?.let { return it }
        if (storageBucketMissing) return null

        val configuredBucket = appContext.getString(R.string.google_storage_bucket).trim()
        if (configuredBucket.isBlank()) {
            storageBucketMissing = true
            return null
        }

        val projectId = appContext.getString(R.string.project_id).trim()
        val bucketsToTry = buildList {
            add(configuredBucket)
            if (configuredBucket.endsWith(".firebasestorage.app") && projectId.isNotBlank()) {
                val legacy = "$projectId.appspot.com"
                if (legacy != configuredBucket) add(legacy)
            }
        }

        val probeClient = uploadHttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()

        var sawDefiniteMissing = false
        for (bucket in bucketsToTry) {
            val probeUrl = "https://firebasestorage.googleapis.com/v0/b/$bucket/o?maxResults=1"
            val req = Request.Builder()
                .url(probeUrl)
                .get()
                .addHeader("Authorization", "Firebase $idToken")
                .addHeader("x-firebase-gmpid", appContext.getString(R.string.google_app_id))
                .build()
            val code = runCatching {
                probeClient.newCall(req).execute().use { it.code }
            }.getOrDefault(-1)

            if (code in 200..299) {
                resolvedStorageBucket = bucket
                return bucket
            }
            if (code == 404 || code == 403) {
                sawDefiniteMissing = true
            }
        }

        if (sawDefiniteMissing) {
            storageBucketMissing = true
        }
        return null
    }

    /**
     * Resumable background-friendly APK uploader used by ApkUploadService.
     * Supports chunk-level Pause/Resume + automatic per-chunk retries on weak connections.
     */
    suspend fun uploadApkResumable(
        file: File,
        objectPath: String,
        sha256: String = "",
        existingManifestId: String = "",
        startChunkIndex: Int = 0,
        isPaused: () -> Boolean = { false },
        isCancelled: () -> Boolean = { false },
        onModeResolved: (supportsPauseResume: Boolean, manifestId: String, chunkCount: Int) -> Unit = { _, _, _ -> },
        onProgress: (bytesSent: Long, totalBytes: Long, completedChunks: Int) -> Unit = { _, _, _ -> }
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            if (!file.exists() || !file.isFile || file.length() <= 0L) {
                return@withContext Result.failure(
                    StorageUploadException(0, "Local staged APK file is missing or empty")
                )
            }

            val totalBytes = file.length()
            val idToken = auth.currentUser?.getIdToken(false)?.await()?.token
                ?: return@withContext Result.failure(StorageUploadException(401, "Missing auth token"))

            // If a Storage bucket exists and no Firestore manifest resume is already in progress, use Storage
            if (existingManifestId.isBlank()) {
                val activeBucket = probeAvailableStorageBucket(idToken)
                if (activeBucket != null) {
                    onModeResolved(false, "", 0)
                    val attempt = executeStreamingUpload(
                        file = file,
                        bucket = activeBucket,
                        objectPath = objectPath,
                        mimeType = "application/vnd.android.package-archive",
                        idToken = idToken,
                        onProgress = { sent, total ->
                            if (isCancelled()) throw CancellationException("Cancelled by user")
                            if (isPaused()) throw UploadPausedException()
                            onProgress(sent, total, 0)
                        }
                    )
                    if (attempt.isSuccess) return@withContext attempt

                    val failure = attempt.exceptionOrNull()
                    if (failure is StorageUploadException && failure.httpCode == 401) {
                        val refreshed = auth.currentUser?.getIdToken(true)?.await()?.token
                        if (!refreshed.isNullOrBlank()) {
                            val retry = executeStreamingUpload(
                                file = file,
                                bucket = activeBucket,
                                objectPath = objectPath,
                                mimeType = "application/vnd.android.package-archive",
                                idToken = refreshed,
                                onProgress = { sent, total ->
                                    if (isCancelled()) throw CancellationException("Cancelled by user")
                                    if (isPaused()) throw UploadPausedException()
                                    onProgress(sent, total, 0)
                                }
                            )
                            if (retry.isSuccess) return@withContext retry
                        }
                    }
                    if (failure is StorageUploadException && failure.httpCode != 404 && failure.httpCode != 403) {
                        return@withContext Result.failure(failure)
                    }
                    storageBucketMissing = true
                    resolvedStorageBucket = null
                }
            }

            uploadApkChunksToFirestore(
                uid = uid,
                file = file,
                sha256 = sha256,
                existingManifestId = existingManifestId,
                startChunkIndex = startChunkIndex,
                isPaused = isPaused,
                isCancelled = isCancelled,
                onManifestReady = { manifestId, chunkCount ->
                    onModeResolved(true, manifestId, chunkCount)
                },
                onProgress = onProgress
            )
        } catch (p: UploadPausedException) {
            throw p
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(
                StorageUploadException(0, t.localizedMessage ?: t::class.java.simpleName)
            )
        }
    }

    /**
     * Probes Firebase Storage with a 0-byte GET before attempting a streaming upload (so non-existent
     * Storage buckets never trigger HTTP/2 RST_STREAM mid-body). When Storage is unprovisioned,
     * uploads seamlessly to Firestore Cloud Media (images) or chunked Firestore APK Hosting (up to 50 MB).
     */
    suspend fun uploadFileToFirebaseStorage(
        file: File,
        objectPath: String,
        mimeType: String,
        sha256: String = "",
        onProgress: (bytesSent: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            if (!file.exists() || !file.isFile || file.length() <= 0L) {
                return@withContext Result.failure(
                    StorageUploadException(0, "Local prepared file is missing or empty")
                )
            }

            val totalBytes = file.length()
            onProgress(0L, totalBytes)

            val idToken = auth.currentUser?.getIdToken(false)?.await()?.token
                ?: return@withContext Result.failure(StorageUploadException(401, "Missing auth token"))

            val activeBucket = probeAvailableStorageBucket(idToken)
            if (activeBucket != null) {
                val attempt = executeStreamingUpload(
                    file = file,
                    bucket = activeBucket,
                    objectPath = objectPath,
                    mimeType = mimeType,
                    idToken = idToken,
                    onProgress = onProgress
                )
                if (attempt.isSuccess) return@withContext attempt

                val failure = attempt.exceptionOrNull()
                if (failure is StorageUploadException && failure.httpCode == 401) {
                    val refreshed = auth.currentUser?.getIdToken(true)?.await()?.token
                    if (!refreshed.isNullOrBlank()) {
                        val retry = executeStreamingUpload(
                            file = file,
                            bucket = activeBucket,
                            objectPath = objectPath,
                            mimeType = mimeType,
                            idToken = refreshed,
                            onProgress = onProgress
                        )
                        if (retry.isSuccess) return@withContext retry
                    }
                }
                if (failure is StorageUploadException && failure.httpCode != 404 && failure.httpCode != 403) {
                    return@withContext Result.failure(failure)
                }
                storageBucketMissing = true
                resolvedStorageBucket = null
            }

            // Upload via Firestore Cloud Media / Chunked APK Hosting
            if (mimeType.startsWith("image/")) {
                uploadImageToFirestoreMedia(uid = uid, file = file, mimeType = mimeType, onProgress = onProgress)
            } else {
                uploadApkChunksToFirestore(
                    uid = uid,
                    file = file,
                    sha256 = sha256,
                    onProgress = { sent, total, _ -> onProgress(sent, total) }
                )
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Result.failure(
                StorageUploadException(0, t.localizedMessage ?: t::class.java.simpleName)
            )
        }
    }

    /**
     * Resumable & retry-resilient background image uploader for app icons and screenshots.
     * Supports Pause/Resume interruption and weak-network automatic retries.
     */
    suspend fun uploadMediaResumable(
        file: File,
        objectPath: String,
        mimeType: String,
        isPaused: () -> Boolean = { false },
        isCancelled: () -> Boolean = { false },
        onProgress: (bytesSent: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            if (!file.exists() || !file.isFile || file.length() <= 0L) {
                return@withContext Result.failure(
                    StorageUploadException(0, "Local prepared media file is missing or empty")
                )
            }
            if (isCancelled()) throw CancellationException("Cancelled by user")
            if (isPaused()) throw UploadPausedException()

            val totalBytes = file.length()
            onProgress(0L, totalBytes)

            val idToken = auth.currentUser?.getIdToken(false)?.await()?.token
                ?: return@withContext Result.failure(StorageUploadException(401, "Missing auth token"))

            val activeBucket = probeAvailableStorageBucket(idToken)
            if (activeBucket != null) {
                val attempt = executeStreamingUpload(
                    file = file,
                    bucket = activeBucket,
                    objectPath = objectPath,
                    mimeType = mimeType,
                    idToken = idToken,
                    onProgress = { sent, total ->
                        if (isCancelled()) throw CancellationException("Cancelled by user")
                        if (isPaused()) throw UploadPausedException()
                        onProgress(sent, total)
                    }
                )
                if (attempt.isSuccess) return@withContext attempt

                val failure = attempt.exceptionOrNull()
                if (failure is StorageUploadException && failure.httpCode == 401) {
                    val refreshed = auth.currentUser?.getIdToken(true)?.await()?.token
                    if (!refreshed.isNullOrBlank()) {
                        val retry = executeStreamingUpload(
                            file = file,
                            bucket = activeBucket,
                            objectPath = objectPath,
                            mimeType = mimeType,
                            idToken = refreshed,
                            onProgress = { sent, total ->
                                if (isCancelled()) throw CancellationException("Cancelled by user")
                                if (isPaused()) throw UploadPausedException()
                                onProgress(sent, total)
                            }
                        )
                        if (retry.isSuccess) return@withContext retry
                    }
                }
                if (failure is StorageUploadException && failure.httpCode != 404 && failure.httpCode != 403) {
                    return@withContext Result.failure(failure)
                }
                storageBucketMissing = true
                resolvedStorageBucket = null
            }

            uploadImageToFirestoreMedia(
                uid = uid,
                file = file,
                mimeType = mimeType,
                isPaused = isPaused,
                isCancelled = isCancelled,
                onProgress = onProgress
            )
        } catch (p: UploadPausedException) {
            throw p
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(
                StorageUploadException(0, t.localizedMessage ?: t::class.java.simpleName)
            )
        }
    }

    private suspend fun uploadImageToFirestoreMedia(
        uid: String,
        file: File,
        mimeType: String,
        isPaused: () -> Boolean = { false },
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long) -> Unit
    ): Result<String> {
        val total = file.length()
        if (total > 750_000L) {
            return Result.failure(StorageUploadException(413, "Image exceeds 750 KB limit"))
        }
        if (isCancelled()) throw CancellationException("Cancelled by user")
        if (isPaused()) throw UploadPausedException()

        onProgress((total / 3L).coerceAtLeast(1L), total)
        val bytes = file.readBytes()
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val mediaId = "m_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        val safeMime = when (mimeType) {
            "image/png", "image/jpeg", "image/webp" -> mimeType
            else -> "image/jpeg"
        }
        val mediaRef = db.collection("app_media").document(mediaId)
        val payload = mapOf(
            "ownerId" to uid,
            "mimeType" to safeMime,
            "sizeBytes" to bytes.size,
            "dataBase64" to encoded,
            "createdAt" to FieldValue.serverTimestamp()
        )

        var attempt = 0
        var lastErr: Throwable? = null
        while (attempt < 5) {
            if (isCancelled()) throw CancellationException("Cancelled by user")
            if (isPaused()) throw UploadPausedException()
            try {
                val alreadyExists = if (attempt > 0) {
                    runCatching { mediaRef.get().await().exists() }.getOrDefault(false)
                } else {
                    false
                }
                if (!alreadyExists) {
                    mediaRef.set(payload).await()
                }
                if (isCancelled()) {
                    runCatching { mediaRef.delete().await() }
                    throw CancellationException("Cancelled by user")
                }
                if (isPaused()) {
                    runCatching { mediaRef.delete().await() }
                    throw UploadPausedException()
                }
                onProgress(total, total)
                return Result.success(KyroCloudUrls.mediaUrl(mediaId))
            } catch (t: Throwable) {
                if (t is UploadPausedException || t is CancellationException) throw t
                if (t is FirebaseFirestoreException &&
                    t.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                ) {
                    val existsNow = runCatching { mediaRef.get().await().exists() }.getOrDefault(false)
                    if (existsNow) {
                        onProgress(total, total)
                        return Result.success(KyroCloudUrls.mediaUrl(mediaId))
                    }
                    return Result.failure(StorageUploadException(403, t.localizedMessage ?: "Permission denied"))
                }
                lastErr = t
                attempt++
                if (attempt < 5) {
                    val waitMs = 1500L * attempt
                    var waited = 0L
                    while (waited < waitMs) {
                        if (isCancelled()) throw CancellationException("Cancelled by user")
                        if (isPaused()) throw UploadPausedException()
                        kotlinx.coroutines.delay(250L)
                        waited += 250L
                    }
                }
            }
        }
        val ffe = lastErr?.let { err ->
            generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        }
        val code = if (ffe?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) 403 else 0
        return Result.failure(
            StorageUploadException(code, lastErr?.localizedMessage ?: "Failed to upload image")
        )
    }

    private suspend fun uploadApkChunksToFirestore(
        uid: String,
        file: File,
        sha256: String,
        existingManifestId: String = "",
        startChunkIndex: Int = 0,
        isPaused: () -> Boolean = { false },
        isCancelled: () -> Boolean = { false },
        onManifestReady: (manifestId: String, chunkCount: Int) -> Unit = { _, _ -> },
        onProgress: (bytesSent: Long, totalBytes: Long, completedChunks: Int) -> Unit
    ): Result<String> {
        val total = file.length()
        val maxFirestoreApkBytes = 50L * 1024L * 1024L // 50 MB
        if (total > maxFirestoreApkBytes) {
            return Result.failure(StorageUploadException(413, "APK exceeds 50 MB without Firebase Storage"))
        }
        val chunkSize = 450 * 1024 // 450 KB raw -> ~600 KB base64 (< 750 KB rule cap)
        val chunkCount = ((total + chunkSize - 1) / chunkSize).toInt().coerceAtLeast(1)
        val resumeStart = startChunkIndex.coerceIn(0, chunkCount)

        val manifestId = existingManifestId.trim().ifBlank {
            "a_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        }
        val manifestRef = db.collection("apk_manifests").document(manifestId)

        val manifestPayload = mapOf<String, Any?>(
            "ownerId" to uid,
            "fileName" to file.name.take(200),
            "sizeBytes" to total,
            "chunkCount" to chunkCount,
            "chunkSizeBytes" to chunkSize,
            "sha256" to sha256.takeIf { it.isNotBlank() }?.take(64),
            "createdAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }

        // Only create manifest if it does not exist yet (firestore.rules sets allow update: if false)
        val manifestExists = if (existingManifestId.isNotBlank()) {
            runCatching { manifestRef.get().await().exists() }.getOrDefault(false)
        } else {
            false
        }
        if (!manifestExists) {
            manifestRef.set(manifestPayload).await()
        }
        onManifestReady(manifestId, chunkCount)

        val initialUploaded = (resumeStart.toLong() * chunkSize.toLong()).coerceAtMost(total)
        val uploadedBytes = AtomicLong(initialUploaded)
        onProgress(initialUploaded, total, resumeStart)

        if (resumeStart >= chunkCount) {
            return Result.success(KyroCloudUrls.apkUrl(manifestId))
        }

        try {
            FileInputStream(file).use { input ->
                var skipped = 0L
                val toSkip = resumeStart.toLong() * chunkSize.toLong()
                while (skipped < toSkip) {
                    val s = input.skip(toSkip - skipped)
                    if (s <= 0L) {
                        val b = input.read()
                        if (b == -1) break
                        skipped += 1L
                    } else {
                        skipped += s
                    }
                }

                val batchBuffer = ArrayList<Pair<Int, String>>(3)
                val batchSizes = ArrayList<Int>(3)
                val rawBuf = ByteArray(chunkSize)

                suspend fun writeChunkWithRetry(chunkIdx: Int, encoded: String) {
                    val chunkRef = manifestRef.collection("chunks").document(chunkIdx.toString())
                    val chunkPayload = mapOf(
                        "ownerId" to uid,
                        "index" to chunkIdx,
                        "dataBase64" to encoded
                    )
                    var attempt = 0
                    var lastErr: Throwable? = null
                    while (attempt < 5) {
                        if (isCancelled()) throw CancellationException("Cancelled by user")
                        if (isPaused()) throw UploadPausedException()
                        try {
                            // On first batch after resume or any retry, guard against already-existing chunk (update is denied)
                            val mustCheckExists = attempt > 0 || chunkIdx < resumeStart + 3
                            val alreadyPresent = if (mustCheckExists) {
                                runCatching { chunkRef.get().await().exists() }.getOrDefault(false)
                            } else {
                                false
                            }
                            if (!alreadyPresent) {
                                chunkRef.set(chunkPayload).await()
                            }
                            return
                        } catch (t: Throwable) {
                            if (t is UploadPausedException || t is CancellationException) throw t
                            if (t is FirebaseFirestoreException &&
                                t.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                            ) {
                                val existsNow = runCatching { chunkRef.get().await().exists() }.getOrDefault(false)
                                if (existsNow) return
                                throw t
                            }
                            lastErr = t
                            attempt++
                            if (attempt < 5) {
                                kotlinx.coroutines.delay(1500L * attempt)
                            }
                        }
                    }
                    throw lastErr ?: IllegalStateException("Failed to upload chunk #$chunkIdx")
                }

                suspend fun flushBatch(batch: List<Pair<Int, String>>, byteSizes: List<Int>) {
                    coroutineScope {
                        batch.mapIndexed { i, (chunkIdx, encoded) ->
                            val chunkBytes = byteSizes[i]
                            async(Dispatchers.IO) {
                                writeChunkWithRetry(chunkIdx, encoded)
                                uploadedBytes.addAndGet(chunkBytes.toLong())
                            }
                        }.awaitAll()
                    }
                    val highestCompleted = (batch.maxOf { it.first } + 1).coerceAtMost(chunkCount)
                    onProgress(uploadedBytes.get().coerceAtMost(total), total, highestCompleted)
                }

                for (index in resumeStart until chunkCount) {
                    if (isCancelled()) throw CancellationException("Cancelled by user")
                    if (isPaused()) throw UploadPausedException()

                    var offset = 0
                    while (offset < chunkSize) {
                        val read = input.read(rawBuf, offset, chunkSize - offset)
                        if (read <= 0) break
                        offset += read
                    }
                    if (offset <= 0) break

                    val encoded = Base64.encodeToString(rawBuf, 0, offset, Base64.NO_WRAP)
                    batchBuffer.add(index to encoded)
                    batchSizes.add(offset)

                    if (batchBuffer.size >= 3) {
                        flushBatch(batchBuffer.toList(), batchSizes.toList())
                        batchBuffer.clear()
                        batchSizes.clear()
                    }
                }
                if (batchBuffer.isNotEmpty()) {
                    flushBatch(batchBuffer.toList(), batchSizes.toList())
                }
            }
            return Result.success(KyroCloudUrls.apkUrl(manifestId))
        } catch (p: UploadPausedException) {
            throw p
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val ffe = generateSequence(t) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            val code = if (ffe?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) 403 else 0
            return Result.failure(StorageUploadException(code, t.localizedMessage ?: "Failed to upload APK chunks"))
        }
    }

    private fun executeStreamingUpload(
        file: File,
        bucket: String,
        objectPath: String,
        mimeType: String,
        idToken: String,
        onProgress: (Long, Long) -> Unit
    ): Result<String> {
        val encodedName = URLEncoder.encode(objectPath, "UTF-8").replace("+", "%20")
        val uploadUrl =
            "https://firebasestorage.googleapis.com/v0/b/$bucket/o?uploadType=media&name=$encodedName"

        val body = ProgressFileRequestBody(file, mimeType.toMediaType(), onProgress)
        val request = Request.Builder()
            .url(uploadUrl)
            .addHeader("Authorization", "Firebase $idToken")
            .addHeader("x-firebase-gmpid", appContext.getString(R.string.google_app_id))
            .post(body)
            .build()

        uploadHttpClient.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val parsedMsg = runCatching {
                    JSONObject(bodyStr).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: response.message
                return Result.failure(StorageUploadException(response.code, parsedMsg))
            }
            val json = JSONObject(bodyStr)
            val name = json.optString("name", objectPath)
            val rawTokens = json.optString("downloadTokens", "")
            val firstToken = rawTokens.split(",").firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            val encodedResultName = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
            val downloadUrl = if (firstToken.isNotBlank()) {
                "https://firebasestorage.googleapis.com/v0/b/$bucket/o/$encodedResultName?alt=media&token=$firstToken"
            } else {
                "https://firebasestorage.googleapis.com/v0/b/$bucket/o/$encodedResultName?alt=media"
            }
            return Result.success(downloadUrl)
        }
    }

    private class ProgressFileRequestBody(
        private val file: File,
        private val contentType: MediaType,
        private val onProgress: (Long, Long) -> Unit
    ) : RequestBody() {
        override fun contentType(): MediaType = contentType
        override fun contentLength(): Long = file.length()
        override fun writeTo(sink: BufferedSink) {
            val total = file.length()
            val buffer = ByteArray(16 * 1024)
            var sent = 0L
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    sink.write(buffer, 0, read)
                    sent += read
                    onProgress(sent.coerceAtMost(total), total)
                }
            }
        }
    }
}
