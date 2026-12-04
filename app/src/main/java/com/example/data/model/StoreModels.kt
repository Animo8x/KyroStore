package com.example.data.model

import androidx.annotation.Keep
import androidx.annotation.StringRes
import com.example.R
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class AppCategory(@StringRes val labelRes: Int) {
    GAMES(R.string.cat_games),
    PRODUCTIVITY(R.string.cat_productivity),
    TOOLS(R.string.cat_tools),
    SOCIAL(R.string.cat_social),
    EDUCATION(R.string.cat_education),
    MEDIA(R.string.cat_media),
    UTILITIES(R.string.cat_utilities),
    FINANCE(R.string.cat_finance);

    companion object {
        fun fromRaw(raw: String): AppCategory =
            entries.firstOrNull { it.name == raw } ?: TOOLS
    }
}

enum class AgeRating(@StringRes val labelRes: Int) {
    EVERYONE(R.string.age_everyone),
    AGE_7(R.string.age_7),
    AGE_12(R.string.age_12),
    AGE_16(R.string.age_16),
    AGE_18(R.string.age_18);

    companion object {
        fun fromRaw(raw: String): AgeRating =
            entries.firstOrNull { it.name == raw } ?: EVERYONE
    }
}

enum class AppStatus(
    @StringRes val labelRes: Int,
    @StringRes val descRes: Int
) {
    PUBLISHED(R.string.visibility_public, R.string.visibility_public_desc),
    UNLISTED(R.string.visibility_unlisted, R.string.visibility_unlisted_desc),
    PRIVATE(R.string.visibility_private, R.string.visibility_private_desc);

    companion object {
        fun fromRaw(raw: String): AppStatus = when (raw) {
            PUBLISHED.name -> PUBLISHED
            UNLISTED.name -> UNLISTED
            PRIVATE.name, "UNPUBLISHED" -> PRIVATE
            else -> PUBLISHED
        }
    }
}

@Keep
@IgnoreExtraProperties
data class PublisherProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val username: String = "",
    val usernameLower: String = "",
    val displayName: String = "",
    val bio: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StoreApp(
    @DocumentId val id: String = "",
    val publisherId: String = "",
    val publisherUsername: String = "",
    val appName: String = "",
    val developerName: String = "",
    val packageName: String = "",
    val description: String = "",
    val whatsNew: String = "",
    val category: String = AppCategory.TOOLS.name,
    val ageRating: String = AgeRating.EVERYONE.name,
    val iconUrl: String = "",
    val screenshotUrls: List<String> = emptyList(),
    val apkUrl: String = "",
    val apkSizeBytes: Long = 0L,
    val apkSha256: String = "",
    val versionName: String = "1.0.0",
    val versionCode: Long = 1L,
    val minSdk: Long = 24L,
    val status: String = AppStatus.PUBLISHED.name,
    val featured: Boolean = false,
    val downloadCount: Long = 0L,
    val ratingSum: Long = 0L,
    val ratingCount: Long = 0L,
    val averageRating: Double = 0.0,
    val searchKeywords: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun categoryEnum(): AppCategory = AppCategory.fromRaw(category)
    fun ageRatingEnum(): AgeRating = AgeRating.fromRaw(ageRating)
    fun statusEnum(): AppStatus = AppStatus.fromRaw(status)

    fun toCreateMap(): Map<String, Any> {
        val raw = mapOf<String, Any?>(
            "publisherId" to publisherId,
            "publisherUsername" to publisherUsername,
            "appName" to appName,
            "developerName" to developerName,
            "packageName" to packageName,
            "description" to description,
            "whatsNew" to whatsNew.takeIf { it.isNotBlank() },
            "category" to category,
            "ageRating" to ageRating,
            "iconUrl" to iconUrl,
            "screenshotUrls" to screenshotUrls,
            "apkUrl" to apkUrl,
            "apkSizeBytes" to apkSizeBytes,
            "apkSha256" to apkSha256.takeIf { it.isNotBlank() },
            "versionName" to versionName,
            "versionCode" to versionCode,
            "minSdk" to minSdk,
            "status" to status,
            "featured" to false,
            "downloadCount" to 0L,
            "ratingSum" to 0L,
            "ratingCount" to 0L,
            "averageRating" to 0.0,
            "searchKeywords" to searchKeywords,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class AppReview(
    @DocumentId val id: String = "",
    val appId: String = "",
    val userId: String = "",
    val authorName: String = "",
    val rating: Long = 5L,
    val comment: String = "",
    val versionName: String = "1.0.0",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
