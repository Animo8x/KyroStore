package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.firestore.OperationType
import com.example.data.firestore.handleFirestoreError
import com.example.data.model.AppReview
import com.example.data.model.AppStatus
import com.example.data.model.StoreApp
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlin.math.roundToInt

class StoreRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    fun observePublishedApps(): Flow<List<StoreApp>> =
        db.collection("apps")
            .whereEqualTo("status", AppStatus.PUBLISHED.name)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    StoreApp::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                handleFirestoreError(firestoreError ?: error, OperationType.LIST, "apps")
                throw error
            }

    fun observeApp(appId: String): Flow<StoreApp?> =
        db.collection("apps")
            .document(appId)
            .snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) null
                else snapshot.toObject(
                    StoreApp::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                handleFirestoreError(firestoreError ?: error, OperationType.GET, "apps/$appId")
                throw error
            }

    fun observeReviews(appId: String): Flow<List<AppReview>> =
        db.collection("apps")
            .document(appId)
            .collection("reviews")
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    AppReview::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ).sortedByDescending { it.updatedAt ?: it.createdAt }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                handleFirestoreError(
                    firestoreError ?: error,
                    OperationType.LIST,
                    "apps/$appId/reviews"
                )
                throw error
            }

    suspend fun submitReview(
        appId: String,
        rating: Int,
        comment: String,
        versionName: String
    ): Result<Unit> {
        val path = "apps/$appId/reviews"
        return try {
            val user = auth.currentUser
                ?: return Result.failure(IllegalStateException("Sign in with Google to submit a review."))
            val uid = user.uid
            val trimmedComment = comment.trim()
            require(rating in 1..5) { "Rating must be between 1 and 5" }
            require(trimmedComment.isNotEmpty() && trimmedComment.length <= 1500) {
                "Comment must be 1 to 1500 characters"
            }

            val authorName = (user.displayName?.trim()?.takeIf { it.isNotBlank() }
                ?: user.email?.substringBefore('@')
                ?: "KyroStore User").take(60)

            val appRef = db.collection("apps").document(appId)
            val reviewRef = appRef.collection("reviews").document(uid)

            val appSnap = appRef.get().await()
            val currentSum = appSnap.getLong("ratingSum") ?: 0L
            val currentCount = appSnap.getLong("ratingCount") ?: 0L

            val existingReviewSnap = reviewRef.get().await()
            val batch = db.batch()

            val newSum: Long
            val newCount: Long
            if (existingReviewSnap.exists()) {
                val oldRating = existingReviewSnap.getLong("rating") ?: 0L
                newSum = (currentSum - oldRating + rating).coerceAtLeast(0L)
                newCount = currentCount.coerceAtLeast(1L)
                batch.update(
                    reviewRef,
                    mapOf(
                        "authorName" to authorName,
                        "rating" to rating.toLong(),
                        "comment" to trimmedComment,
                        "versionName" to versionName.take(40).ifBlank { "1.0.0" },
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                newSum = currentSum + rating
                newCount = currentCount + 1L
                batch.set(
                    reviewRef,
                    mapOf(
                        "appId" to appId,
                        "userId" to uid,
                        "authorName" to authorName,
                        "rating" to rating.toLong(),
                        "comment" to trimmedComment,
                        "versionName" to versionName.take(40).ifBlank { "1.0.0" },
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            val newAvg = if (newCount > 0L) {
                ((newSum.toDouble() / newCount.toDouble()) * 100.0).roundToInt() / 100.0
            } else {
                0.0
            }

            batch.update(
                appRef,
                mapOf(
                    "ratingSum" to newSum,
                    "ratingCount" to newCount,
                    "averageRating" to newAvg
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun incrementDownloadCountIfSignedIn(appId: String): Result<Unit> {
        if (auth.currentUser == null) return Result.success(Unit)
        val path = "apps/$appId"
        return try {
            db.collection("apps").document(appId)
                .update("downloadCount", FieldValue.increment(1L))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }
}
