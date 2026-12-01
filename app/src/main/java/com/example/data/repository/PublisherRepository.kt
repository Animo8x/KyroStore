package com.example.data.repository

import android.content.Context
import android.net.Uri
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder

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
            val cleanScreenshots = screenshotUrls.map { it.trim() }.filter { it.isNotBlank() }.take(8)
            require(appName.trim().length in 2..80)
            require(developerName.trim().length in 2..80)
            require(ApkInspector.isValidPackageName(packageName.trim()))
            require(description.trim().length in 10..4000)
            require(ApkInspector.isValidHttpsUrl(iconUrl.trim()))
            require(ApkInspector.isValidHttpsUrl(apkUrl.trim()))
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
                iconUrl = iconUrl.trim(),
                screenshotUrls = cleanScreenshots,
                apkUrl = apkUrl.trim(),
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

            val cleanScreenshots = screenshotUrls.map { it.trim() }.filter { it.isNotBlank() }.take(8)
            require(appName.trim().length in 2..80)
            require(developerName.trim().length in 2..80)
            require(description.trim().length in 10..4000)
            require(ApkInspector.isValidHttpsUrl(iconUrl.trim()))
            require(ApkInspector.isValidHttpsUrl(apkUrl.trim()))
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
                "iconUrl" to iconUrl.trim(),
                "screenshotUrls" to cleanScreenshots,
                "apkUrl" to apkUrl.trim(),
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

    /**
     * Uploads a local file (APK, icon, or screenshot) directly to Firebase Storage over HTTPS
     * using the authenticated user's Firebase ID Token.
     */
    suspend fun uploadUriToFirebaseStorage(
        uri: Uri,
        objectPath: String,
        mimeType: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            requireUserId()
            val bucket = appContext.getString(R.string.google_storage_bucket)
            if (bucket.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Storage bucket not configured"))
            }
            val tokenResult = auth.currentUser?.getIdToken(false)?.await()
            val idToken = tokenResult?.token
                ?: return@withContext Result.failure(IllegalStateException("Missing auth token"))

            val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext Result.failure(IllegalStateException("Cannot read selected file"))

            val encodedName = URLEncoder.encode(objectPath, "UTF-8")
            val uploadUrl =
                "https://firebasestorage.googleapis.com/v0/b/$bucket/o?uploadType=media&name=$encodedName"

            val request = Request.Builder()
                .url(uploadUrl)
                .addHeader("Authorization", "Firebase $idToken")
                .post(bytes.toRequestBody(mimeType.toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${response.code}: ${bodyStr.take(180)}")
                    )
                }
                val json = JSONObject(bodyStr)
                val name = json.getString("name")
                val downloadTokens = json.optString("downloadTokens", "")
                val encodedResultName = URLEncoder.encode(name, "UTF-8")
                val downloadUrl = if (downloadTokens.isNotBlank()) {
                    "https://firebasestorage.googleapis.com/v0/b/$bucket/o/$encodedResultName?alt=media&token=$downloadTokens"
                } else {
                    "https://firebasestorage.googleapis.com/v0/b/$bucket/o/$encodedResultName?alt=media"
                }
                Result.success(downloadUrl)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
