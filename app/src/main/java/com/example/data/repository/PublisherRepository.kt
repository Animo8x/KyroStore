package com.example.data.repository

import android.content.Context
import android.util.Base64
import com.example.R
import com.example.data.firestore.OperationType
import com.example.data.firestore.handleFirestoreError
import com.example.data.model.AgeRating
import com.example.data.model.AppCategory
import com.example.data.model.AppStatus
import com.example.data.model.PublisherProfile
import com.example.data.model.StoreApp
import com.example.system.ApkInspector
import com.example.system.KyroCloudUrls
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray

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
        minSdk: Long,
        status: AppStatus = AppStatus.PUBLISHED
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
                status = status.name,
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
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.MINUTES)
            .writeTimeout(5, TimeUnit.MINUTES)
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
        deleteApkManifestByIdIfOwned(manifestId)
    }

    suspend fun deleteApkManifestByIdIfOwned(manifestId: String) {
        val cleanId = manifestId.trim()
        if (cleanId.isBlank()) return
        runCatching {
            db.collection("apk_manifests").document(cleanId).delete().await()
        }
    }

    suspend fun deleteMediaIfOwned(mediaUrl: String) {
        val clean = ApkInspector.normalizeHttpsUrl(mediaUrl)
        val uri = runCatching { android.net.Uri.parse(clean) }.getOrNull() ?: return
        val mediaId = KyroCloudUrls.extractMediaId(uri) ?: return
        val chunkedManifestId = KyroCloudUrls.extractChunkedMediaManifestId(mediaId)
        if (chunkedManifestId != null) {
            deleteApkManifestByIdIfOwned(chunkedManifestId)
            return
        }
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
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(2500, TimeUnit.MILLISECONDS)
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
     * Uses 6 multiplexed HTTP/2 connections via Firestore REST `:commit` (or Firebase Storage if enabled)
     * with real-time byte streaming progress and contiguous chunk checkpoints.
     */
    suspend fun uploadApkResumable(
        file: File,
        objectPath: String,
        sha256: String = "",
        existingManifestId: String = "",
        startChunkIndex: Int = 0,
        isPaused: () -> Boolean = { false },
        isCancelled: () -> Boolean = { false },
        onCallCreated: (Call) -> Unit = {},
        onModeResolved: suspend (supportsPauseResume: Boolean, manifestId: String, chunkCount: Int) -> Unit = { _, _, _ -> },
        onProgress: (bytesSent: Long, totalBytes: Long, completedChunks: Int) -> Unit = { _, _, _ -> }
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId()
            if (!file.exists() || !file.isFile || file.length() <= 0L) {
                return@withContext Result.failure(
                    StorageUploadException(0, "Local staged APK file is missing or empty")
                )
            }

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
                        onCallCreated = onCallCreated,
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
                                onCallCreated = onCallCreated,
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

            uploadChunkedDocumentToFirestore(
                uid = uid,
                file = file,
                chunkSize = APK_CHUNK_SIZE_BYTES,
                manifestFileName = file.name.take(200).ifBlank { "app.apk" },
                sha256 = sha256,
                existingManifestId = existingManifestId,
                startChunkIndex = startChunkIndex,
                urlBuilder = KyroCloudUrls::apkUrl,
                isPaused = isPaused,
                isCancelled = isCancelled,
                onCallCreated = onCallCreated,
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
     * Probes Firebase Storage with a fast 0-byte GET. When Storage is unprovisioned,
     * uploads seamlessly via parallel HTTP/2 Firestore REST commits.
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

            if (mimeType.startsWith("image/")) {
                uploadMediaResumable(
                    file = file,
                    objectPath = objectPath,
                    mimeType = mimeType,
                    onProgress = { sent, total, _ -> onProgress(sent, total) }
                )
            } else {
                uploadChunkedDocumentToFirestore(
                    uid = uid,
                    file = file,
                    chunkSize = APK_CHUNK_SIZE_BYTES,
                    manifestFileName = file.name.take(200).ifBlank { "app.apk" },
                    sha256 = sha256,
                    urlBuilder = KyroCloudUrls::apkUrl,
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
     * Resumable, HTTP/2 parallel chunked uploader for App Icons and Screenshots.
     * Supports mid-image Pause/Resume from exact chunk checkpoint without resetting to 0%.
     */
    suspend fun uploadMediaResumable(
        file: File,
        objectPath: String,
        mimeType: String,
        existingManifestId: String = "",
        startChunkIndex: Int = 0,
        isPaused: () -> Boolean = { false },
        isCancelled: () -> Boolean = { false },
        onCallCreated: (Call) -> Unit = {},
        onModeResolved: suspend (supportsPauseResume: Boolean, manifestId: String, chunkCount: Int) -> Unit = { _, _, _ -> },
        onProgress: (bytesSent: Long, totalBytes: Long, completedChunks: Int) -> Unit = { _, _, _ -> }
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

            val idToken = auth.currentUser?.getIdToken(false)?.await()?.token
                ?: return@withContext Result.failure(StorageUploadException(401, "Missing auth token"))

            // Use Firebase Storage only if provisioned and not resuming an existing Firestore manifest
            if (existingManifestId.isBlank()) {
                val activeBucket = probeAvailableStorageBucket(idToken)
                if (activeBucket != null) {
                    val attempt = executeStreamingUpload(
                        file = file,
                        bucket = activeBucket,
                        objectPath = objectPath,
                        mimeType = mimeType,
                        idToken = idToken,
                        onCallCreated = onCallCreated,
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
                                mimeType = mimeType,
                                idToken = refreshed,
                                onCallCreated = onCallCreated,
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

            // Tiny < 100 byte edge-case image falls back to single app_media doc (rules require sizeBytes >= 100 for manifests)
            if (totalBytes < 100L) {
                return@withContext uploadSingleSmallImageToFirestoreMedia(
                    uid = uid,
                    file = file,
                    mimeType = mimeType,
                    isPaused = isPaused,
                    isCancelled = isCancelled,
                    onCallCreated = onCallCreated,
                    onProgress = { sent, total -> onProgress(sent, total, if (sent >= total) 1 else 0) }
                )
            }

            val ext = when (mimeType) {
                "image/png" -> "png"
                "image/jpeg" -> "jpg"
                else -> "webp"
            }
            val manifestFileName = file.name.take(200).ifBlank { "media.$ext" }
                .let { if (it.contains('.')) it else "$it.$ext" }

            uploadChunkedDocumentToFirestore(
                uid = uid,
                file = file,
                chunkSize = mediaChunkSizeFor(totalBytes),
                manifestFileName = manifestFileName,
                sha256 = "",
                existingManifestId = existingManifestId,
                startChunkIndex = startChunkIndex,
                urlBuilder = KyroCloudUrls::chunkedMediaUrl,
                isPaused = isPaused,
                isCancelled = isCancelled,
                onCallCreated = onCallCreated,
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

    private suspend fun uploadSingleSmallImageToFirestoreMedia(
        uid: String,
        file: File,
        mimeType: String,
        isPaused: () -> Boolean,
        isCancelled: () -> Boolean,
        onCallCreated: (Call) -> Unit,
        onProgress: (Long, Long) -> Unit
    ): Result<String> {
        val total = file.length()
        if (total > 750_000L) {
            return Result.failure(StorageUploadException(413, "Image exceeds 750 KB limit"))
        }
        val bytes = file.readBytes()
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val mediaId = "m_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        val safeMime = when (mimeType) {
            "image/png", "image/jpeg", "image/webp" -> mimeType
            else -> "image/webp"
        }

        val fields = linkedMapOf<String, JSONObject>(
            "ownerId" to strVal(uid),
            "mimeType" to strVal(safeMime),
            "sizeBytes" to intVal(bytes.size.toLong()),
            "dataBase64" to strVal(encoded)
        )

        val commitRes = executeFirestoreCreateWithRetry(
            documentPath = "app_media/$mediaId",
            fields = fields,
            serverTimestampField = "createdAt",
            isPaused = isPaused,
            isCancelled = isCancelled,
            onCallCreated = onCallCreated,
            onByteDelta = { written, jsonLen ->
                val approx = ((written.toDouble() / jsonLen.coerceAtLeast(1L)) * total)
                    .toLong()
                    .coerceIn(0L, total)
                onProgress(approx, total)
            }
        )

        return commitRes.fold(
            onSuccess = {
                onProgress(total, total)
                Result.success(KyroCloudUrls.mediaUrl(mediaId))
            },
            onFailure = { err ->
                if (err is UploadPausedException || err is CancellationException) throw err
                val storageErr = err as? StorageUploadException
                Result.failure(
                    storageErr ?: StorageUploadException(0, err.localizedMessage ?: "Failed to upload image")
                )
            }
        )
    }

    /**
     * Core parallel HTTP/2 chunked uploader targeting `apk_manifests/{manifestId}/chunks/{index}`.
     * Uses 6 concurrent OkHttp calls sharing HTTP/2, contiguous completed-chunk watermark tracking,
     * and REST `:commit` with `currentDocument.exists = false` so retries/resumes never hit extra GETs.
     */
    private suspend fun uploadChunkedDocumentToFirestore(
        uid: String,
        file: File,
        chunkSize: Int,
        manifestFileName: String,
        sha256: String,
        existingManifestId: String = "",
        startChunkIndex: Int = 0,
        urlBuilder: (String) -> String,
        isPaused: () -> Boolean = { false },
        isCancelled: () -> Boolean = { false },
        onCallCreated: (Call) -> Unit = {},
        onManifestReady: suspend (manifestId: String, chunkCount: Int) -> Unit = { _, _ -> },
        onProgress: (bytesSent: Long, totalBytes: Long, completedChunks: Int) -> Unit
    ): Result<String> {
        val total = file.length()
        val maxFirestoreBytes = 50L * 1024L * 1024L
        if (total > maxFirestoreBytes) {
            return Result.failure(StorageUploadException(413, "File exceeds 50 MB without Firebase Storage"))
        }
        val chunkCount = ((total + chunkSize - 1) / chunkSize).toInt().coerceIn(1, 120)
        val resumeStart = startChunkIndex.coerceIn(0, chunkCount)

        val manifestId = existingManifestId.trim().ifBlank {
            "a_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        }

        // Persist manifestId & chunkCount immediately before network traffic begins so Pause never loses it
        onManifestReady(manifestId, chunkCount)

        if (isCancelled()) throw CancellationException("Cancelled by user")
        if (isPaused()) throw UploadPausedException()

        val manifestFields = linkedMapOf<String, JSONObject>(
            "ownerId" to strVal(uid),
            "fileName" to strVal(manifestFileName.take(200).ifBlank { "file.bin" }),
            "sizeBytes" to intVal(total),
            "chunkCount" to intVal(chunkCount.toLong()),
            "chunkSizeBytes" to intVal(chunkSize.toLong())
        )
        val cleanSha = sha256.trim()
        if (cleanSha.isNotEmpty()) {
            manifestFields["sha256"] = strVal(cleanSha.take(64))
        }

        executeFirestoreCreateWithRetry(
            documentPath = "apk_manifests/$manifestId",
            fields = manifestFields,
            serverTimestampField = "createdAt",
            isPaused = isPaused,
            isCancelled = isCancelled,
            onCallCreated = onCallCreated,
            onByteDelta = { _, _ -> }
        ).getOrElse { err ->
            if (err is UploadPausedException || err is CancellationException) throw err
            val storageErr = err as? StorageUploadException
            return Result.failure(
                storageErr ?: StorageUploadException(0, err.localizedMessage ?: "Failed to create upload manifest")
            )
        }

        val confirmedStartBytes = (resumeStart.toLong() * chunkSize.toLong()).coerceAtMost(total)
        onProgress(confirmedStartBytes, total, resumeStart)

        if (resumeStart >= chunkCount) {
            return Result.success(urlBuilder(manifestId))
        }

        // Contiguous watermark state shared safely across 6 parallel HTTP/2 workers
        val stateLock = Any()
        val completedFlags = BooleanArray(chunkCount) { it < resumeStart }
        var contiguousDone = resumeStart
        val inFlightChunkBytes = AtomicLongArray(chunkCount)
        val nextIndexToClaim = AtomicInteger(resumeStart)

        fun computeChunkByteLength(chunkIdx: Int): Int {
            val offset = chunkIdx.toLong() * chunkSize.toLong()
            val remaining = (total - offset).coerceAtLeast(0L)
            return remaining.coerceAtMost(chunkSize.toLong()).toInt()
        }

        fun computeTotalSentBytesLocked(): Long {
            var sum = 0L
            for (i in 0 until chunkCount) {
                sum += if (completedFlags[i]) {
                    computeChunkByteLength(i).toLong()
                } else {
                    inFlightChunkBytes.get(i)
                }
            }
            return sum.coerceIn(0L, total)
        }

        val workerCount = (chunkCount - resumeStart).coerceIn(1, MAX_PARALLEL_UPLOAD_WORKERS)

        try {
            coroutineScope {
                val workers = List(workerCount) {
                    async(Dispatchers.IO) {
                        val rawBuf = ByteArray(chunkSize)
                        RandomAccessFile(file, "r").use { raf ->
                            while (true) {
                                if (isCancelled()) throw CancellationException("Cancelled by user")
                                if (isPaused()) throw UploadPausedException()

                                val chunkIdx = nextIndexToClaim.getAndIncrement()
                                if (chunkIdx >= chunkCount) break

                                val fileOffset = chunkIdx.toLong() * chunkSize.toLong()
                                val expectedLen = computeChunkByteLength(chunkIdx)
                                if (expectedLen <= 0) break

                                raf.seek(fileOffset)
                                var readTotal = 0
                                while (readTotal < expectedLen) {
                                    val r = raf.read(rawBuf, readTotal, expectedLen - readTotal)
                                    if (r <= 0) break
                                    readTotal += r
                                }
                                if (readTotal <= 0) break

                                val encoded = Base64.encodeToString(rawBuf, 0, readTotal, Base64.NO_WRAP)
                                val chunkFields = linkedMapOf<String, JSONObject>(
                                    "ownerId" to strVal(uid),
                                    "index" to intVal(chunkIdx.toLong()),
                                    "dataBase64" to strVal(encoded)
                                )

                                var lastProgressEmit = 0L
                                executeFirestoreCreateWithRetry(
                                    documentPath = "apk_manifests/$manifestId/chunks/$chunkIdx",
                                    fields = chunkFields,
                                    serverTimestampField = null,
                                    isPaused = isPaused,
                                    isCancelled = isCancelled,
                                    onCallCreated = onCallCreated,
                                    onByteDelta = { writtenJsonBytes, totalJsonBytes ->
                                        val approxChunkBytes = ((writtenJsonBytes.toDouble() / totalJsonBytes.coerceAtLeast(1L)) * readTotal)
                                            .toLong()
                                            .coerceIn(0L, readTotal.toLong())
                                        inFlightChunkBytes.set(chunkIdx, approxChunkBytes)

                                        val now = System.currentTimeMillis()
                                        if (now - lastProgressEmit >= 180L) {
                                            lastProgressEmit = now
                                            val (snapshotSent, snapshotContiguous) = synchronized(stateLock) {
                                                computeTotalSentBytesLocked() to contiguousDone
                                            }
                                            onProgress(snapshotSent, total, snapshotContiguous)
                                        }
                                    }
                                ).getOrElse { throw it }

                                inFlightChunkBytes.set(chunkIdx, 0L)
                                val (snapshotSent, snapshotContiguous) = synchronized(stateLock) {
                                    completedFlags[chunkIdx] = true
                                    while (contiguousDone < chunkCount && completedFlags[contiguousDone]) {
                                        contiguousDone++
                                    }
                                    computeTotalSentBytesLocked() to contiguousDone
                                }
                                onProgress(snapshotSent, total, snapshotContiguous)
                            }
                        }
                    }
                }
                workers.awaitAll()
            }

            onProgress(total, total, chunkCount)
            return Result.success(urlBuilder(manifestId))
        } catch (p: UploadPausedException) {
            throw p
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val storageErr = t as? StorageUploadException
            if (storageErr != null) {
                return Result.failure(storageErr)
            }
            val ffe = generateSequence(t) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            val code = if (ffe?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) 403 else 0
            return Result.failure(StorageUploadException(code, t.localizedMessage ?: "Failed to upload chunks"))
        }
    }

    /**
     * Executes a single Firestore REST v1 `:commit` document create with `currentDocument.exists = false`.
     * HTTP 200 and HTTP 409 (already exists from an earlier attempt/resume) both succeed immediately.
     * HTTP 401 refreshes the Firebase ID token once and retries cleanly.
     */
    private suspend fun executeFirestoreCreateWithRetry(
        documentPath: String,
        fields: Map<String, JSONObject>,
        serverTimestampField: String?,
        isPaused: () -> Boolean,
        isCancelled: () -> Boolean,
        onCallCreated: (Call) -> Unit,
        onByteDelta: (writtenBytes: Long, totalBodyBytes: Long) -> Unit
    ): Result<Unit> {
        val projectId = appContext.getString(R.string.project_id).trim()
        val databaseId = appContext.getString(R.string.firestore_database_id).trim()
            .ifBlank { "(default)" }
        val appId = appContext.getString(R.string.google_app_id).trim()

        val payloadBytes = buildFirestoreCreateCommitJson(
            projectId = projectId,
            databaseId = databaseId,
            documentPath = documentPath,
            fields = fields,
            serverTimestampField = serverTimestampField
        ).toByteArray(Charsets.UTF_8)

        val commitUrl =
            "https://firestore.googleapis.com/v1/projects/$projectId/databases/$databaseId/documents:commit"

        var attempt = 0
        var lastError: Throwable? = null
        var forceRefreshToken = false

        while (attempt < 5) {
            if (isCancelled()) throw CancellationException("Cancelled by user")
            if (isPaused()) throw UploadPausedException()

            val token = auth.currentUser?.getIdToken(forceRefreshToken)?.await()?.token
                ?: return Result.failure(StorageUploadException(401, "Missing auth token"))
            forceRefreshToken = false

            val body = CountingBytesRequestBody(
                bytes = payloadBytes,
                contentType = "application/json; charset=utf-8".toMediaType(),
                isPaused = isPaused,
                isCancelled = isCancelled,
                onBytesWritten = onByteDelta
            )

            val request = Request.Builder()
                .url(commitUrl)
                .post(body)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("x-firebase-gmpid", appId)
                .build()

            val call = uploadHttpClient.newCall(request)
            onCallCreated(call)

            try {
                call.execute().use { response ->
                    val respText = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        return Result.success(Unit)
                    }
                    // HTTP 409 CONFLICT or FAILED_PRECONDITION ("exists: false" failed) means document is ALREADY stored!
                    if (response.code == 409 ||
                        (response.code == 400 && respText.contains("ALREADY_EXISTS", ignoreCase = true))
                    ) {
                        return Result.success(Unit)
                    }
                    if (response.code == 401) {
                        forceRefreshToken = true
                        attempt++
                        continue
                    }
                    if (response.code == 403 || response.code == 400 || response.code == 413) {
                        val parsedMsg = runCatching {
                            JSONObject(respText).optJSONObject("error")?.optString("message")
                        }.getOrNull()?.takeIf { it.isNotBlank() } ?: respText.ifBlank { response.message }
                        return Result.failure(StorageUploadException(response.code, parsedMsg))
                    }
                    lastError = StorageUploadException(
                        response.code,
                        "HTTP ${response.code} ${response.message}"
                    )
                }
            } catch (p: UploadPausedException) {
                throw p
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (isCancelled()) throw CancellationException("Cancelled by user")
                if (isPaused()) throw UploadPausedException()
                lastError = t
            }

            attempt++
            if (attempt < 5) {
                val waitMs = 900L * attempt
                var waited = 0L
                while (waited < waitMs) {
                    if (isCancelled()) throw CancellationException("Cancelled by user")
                    if (isPaused()) throw UploadPausedException()
                    delay(150L)
                    waited += 150L
                }
            }
        }

        return Result.failure(
            lastError ?: StorageUploadException(0, "Network timeout uploading to Firestore")
        )
    }

    private fun executeStreamingUpload(
        file: File,
        bucket: String,
        objectPath: String,
        mimeType: String,
        idToken: String,
        onCallCreated: (Call) -> Unit = {},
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

        val call = uploadHttpClient.newCall(request)
        onCallCreated(call)

        call.execute().use { response ->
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

    private class CountingBytesRequestBody(
        private val bytes: ByteArray,
        private val contentType: MediaType,
        private val isPaused: () -> Boolean,
        private val isCancelled: () -> Boolean,
        private val onBytesWritten: (Long, Long) -> Unit
    ) : RequestBody() {
        override fun contentType(): MediaType = contentType
        override fun contentLength(): Long = bytes.size.toLong()
        override fun writeTo(sink: BufferedSink) {
            val total = bytes.size.toLong()
            val step = 16 * 1024
            var offset = 0
            while (offset < bytes.size) {
                if (isCancelled()) throw CancellationException("Cancelled by user")
                if (isPaused()) throw UploadPausedException()
                val count = minOf(step, bytes.size - offset)
                sink.write(bytes, offset, count)
                offset += count
                onBytesWritten(offset.toLong(), total)
            }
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

    companion object {
        const val APK_CHUNK_SIZE_BYTES = 450 * 1024 // 450 KB raw -> ~600 KB base64 (< 750 KB rule cap)
        const val MAX_PARALLEL_UPLOAD_WORKERS = 6

        fun mediaChunkSizeFor(totalBytes: Long): Int {
            // Deterministic chunk size per file byte length so Pause/Resume always aligns to identical chunks,
            // staying strictly inside firestore.rules: chunkSizeBytes in [1024..524288], chunkCount in [1..120].
            if (totalBytes <= 0L) return 2048
            val raw = ((totalBytes + 15L) / 16L).coerceIn(2048L, 65536L)
            val aligned = ((raw + 1023L) / 1024L) * 1024L
            val candidate = aligned.coerceIn(1024L, 524288L)
            val minNeededForRuleCap = ((totalBytes + 119L) / 120L).coerceAtLeast(1024L)
            return maxOf(candidate, minNeededForRuleCap).coerceIn(1024L, 524288L).toInt()
        }

        private fun strVal(value: String): JSONObject =
            JSONObject().put("stringValue", value)

        private fun intVal(value: Long): JSONObject =
            JSONObject().put("integerValue", value.toString())

        fun buildFirestoreCreateCommitJson(
            projectId: String,
            databaseId: String,
            documentPath: String,
            fields: Map<String, JSONObject>,
            serverTimestampField: String?
        ): String {
            val fieldsObj = JSONObject()
            fields.forEach { (k, v) -> fieldsObj.put(k, v) }

            val writeObj = JSONObject()
                .put("currentDocument", JSONObject().put("exists", false))
                .put(
                    "update",
                    JSONObject()
                        .put("name", "projects/$projectId/databases/$databaseId/documents/$documentPath")
                        .put("fields", fieldsObj)
                )

            if (!serverTimestampField.isNullOrBlank()) {
                val transform = JSONObject()
                    .put("fieldPath", serverTimestampField)
                    .put("setToServerValue", "REQUEST_TIME")
                writeObj.put("updateTransforms", JSONArray().put(transform))
            }

            return JSONObject()
                .put("writes", JSONArray().put(writeObj))
                .toString()
        }
    }
}
