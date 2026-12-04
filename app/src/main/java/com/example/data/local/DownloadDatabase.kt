package com.example.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED
}

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey val appId: String,
    val appName: String,
    val packageName: String,
    val iconUrl: String,
    val apkUrl: String,
    val versionName: String,
    val versionCode: Long,
    val filePath: String,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val status: String = DownloadStatus.QUEUED.name,
    val supportsRange: Boolean = true,
    val eTag: String = "",
    val errorMessage: String = "",
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    fun statusEnum(): DownloadStatus =
        DownloadStatus.entries.firstOrNull { it.name == status } ?: DownloadStatus.QUEUED

    val progressFraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
}

enum class UploadStatus {
    QUEUED,
    UPLOADING,
    PAUSED,
    COMPLETED,
    PUBLISHING,
    PUBLISHED,
    FAILED
}

enum class UploadTaskType {
    APK,
    ICON,
    SCREENSHOTS
}

@Entity(tableName = "upload_tasks")
data class UploadTaskEntity(
    @PrimaryKey val taskId: String,
    val publisherId: String,
    val mode: String,
    val existingAppId: String = "",
    val fileName: String,
    val localFilePath: String,
    val packageName: String,
    val appLabel: String = "",
    val versionName: String,
    val versionCode: Long,
    val minSdk: Long = 24L,
    val sha256: String = "",
    val totalBytes: Long = 0L,
    val bytesUploaded: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val status: String = UploadStatus.QUEUED.name,
    val supportsPauseResume: Boolean = true,
    val manifestId: String = "",
    val nextChunkIndex: Int = 0,
    val chunkCount: Int = 0,
    val uploadedApkUrl: String = "",
    val errorHttpCode: Int? = null,
    val errorMessage: String = "",
    val autoPublishRequested: Boolean = false,
    val publisherUsername: String = "",
    val formAppName: String = "",
    val formDeveloperName: String = "",
    val formDescription: String = "",
    val formWhatsNew: String = "",
    val formCategory: String = "",
    val formAgeRating: String = "",
    val formIconUrl: String = "",
    val pendingIconPath: String = "",
    val pendingIconMime: String = "",
    val formScreenshotUrlsSerialized: String = "",
    val pendingScreenshotPathsSerialized: String = "",
    val formVersionName: String = "",
    val formVersionCode: Long = 1L,
    val formMinSdk: Long = 24L,
    val publishedAppId: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val taskType: String = UploadTaskType.APK.name,
    val mediaItemsSerialized: String = "",
    val completedUrlsSerialized: String = "",
    val completedItemsCount: Int = 0,
    val totalItemsCount: Int = 0,
    val formApkUrl: String = "",
    val formApkSizeBytes: Long = 0L,
    val formStatus: String = "PUBLISHED"
) {
    fun statusEnum(): UploadStatus =
        UploadStatus.entries.firstOrNull { it.name == status } ?: UploadStatus.QUEUED

    fun taskTypeEnum(): UploadTaskType =
        UploadTaskType.entries.firstOrNull { it.name == taskType } ?: UploadTaskType.APK

    val progressFraction: Float
        get() = if (totalBytes > 0L) (bytesUploaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)

    val isActiveUpload: Boolean
        get() = statusEnum() in setOf(
            UploadStatus.QUEUED,
            UploadStatus.UPLOADING,
            UploadStatus.PUBLISHING
        )

    val displayTitle: String
        get() = formAppName.ifBlank { appLabel }.ifBlank { fileName }
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM download_tasks ORDER BY updatedAtMillis DESC")
    fun observeAll(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE appId = :appId LIMIT 1")
    fun observeById(appId: String): Flow<DownloadTaskEntity?>

    @Query("SELECT * FROM download_tasks WHERE appId = :appId LIMIT 1")
    suspend fun getById(appId: String): DownloadTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: DownloadTaskEntity)

    @Query("DELETE FROM download_tasks WHERE appId = :appId")
    suspend fun deleteById(appId: String)

    @Query("SELECT COUNT(*) FROM download_tasks WHERE status IN ('QUEUED', 'DOWNLOADING')")
    suspend fun countActive(): Int
}

@Dao
interface UploadDao {
    @Query("SELECT * FROM upload_tasks WHERE publisherId = :publisherId ORDER BY updatedAtMillis DESC")
    fun observeByPublisher(publisherId: String): Flow<List<UploadTaskEntity>>

    @Query("SELECT * FROM upload_tasks WHERE taskId = :taskId LIMIT 1")
    fun observeById(taskId: String): Flow<UploadTaskEntity?>

    @Query(
        "SELECT * FROM upload_tasks " +
            "WHERE publisherId = :publisherId AND mode = :mode AND existingAppId = :existingAppId " +
            "AND taskType = :taskType AND status != 'PUBLISHED' " +
            "ORDER BY updatedAtMillis DESC LIMIT 1"
    )
    fun observeLatestByTypeForForm(
        publisherId: String,
        mode: String,
        existingAppId: String,
        taskType: String
    ): Flow<UploadTaskEntity?>

    @Query(
        "SELECT * FROM upload_tasks " +
            "WHERE publisherId = :publisherId AND mode = :mode AND existingAppId = :existingAppId " +
            "AND taskType = :taskType AND status != 'PUBLISHED' " +
            "ORDER BY updatedAtMillis DESC LIMIT 1"
    )
    suspend fun getLatestByTypeForForm(
        publisherId: String,
        mode: String,
        existingAppId: String,
        taskType: String
    ): UploadTaskEntity?

    @Query(
        "SELECT * FROM upload_tasks " +
            "WHERE publisherId = :publisherId AND mode = :mode AND existingAppId = :existingAppId " +
            "AND taskType = :taskType"
    )
    suspend fun getForFormByType(
        publisherId: String,
        mode: String,
        existingAppId: String,
        taskType: String
    ): List<UploadTaskEntity>

    @Query(
        "SELECT * FROM upload_tasks " +
            "WHERE publisherId = :publisherId AND mode = :mode AND existingAppId = :existingAppId"
    )
    suspend fun getForForm(
        publisherId: String,
        mode: String,
        existingAppId: String
    ): List<UploadTaskEntity>

    @Query("SELECT * FROM upload_tasks WHERE taskId = :taskId LIMIT 1")
    suspend fun getById(taskId: String): UploadTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: UploadTaskEntity)

    @Query("DELETE FROM upload_tasks WHERE taskId = :taskId")
    suspend fun deleteById(taskId: String)

    @Query("SELECT COUNT(*) FROM upload_tasks WHERE status IN ('QUEUED', 'UPLOADING', 'PUBLISHING')")
    suspend fun countActive(): Int
}

@Database(
    entities = [DownloadTaskEntity::class, UploadTaskEntity::class],
    version = 4,
    exportSchema = false
)
abstract class DownloadDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun uploadDao(): UploadDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS upload_tasks (
                        taskId TEXT NOT NULL PRIMARY KEY,
                        publisherId TEXT NOT NULL,
                        mode TEXT NOT NULL,
                        existingAppId TEXT NOT NULL,
                        fileName TEXT NOT NULL,
                        localFilePath TEXT NOT NULL,
                        packageName TEXT NOT NULL,
                        appLabel TEXT NOT NULL,
                        versionName TEXT NOT NULL,
                        versionCode INTEGER NOT NULL,
                        minSdk INTEGER NOT NULL,
                        sha256 TEXT NOT NULL,
                        totalBytes INTEGER NOT NULL,
                        bytesUploaded INTEGER NOT NULL,
                        speedBytesPerSec INTEGER NOT NULL,
                        etaSeconds INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        supportsPauseResume INTEGER NOT NULL,
                        manifestId TEXT NOT NULL,
                        nextChunkIndex INTEGER NOT NULL,
                        chunkCount INTEGER NOT NULL,
                        uploadedApkUrl TEXT NOT NULL,
                        errorHttpCode INTEGER,
                        errorMessage TEXT NOT NULL,
                        autoPublishRequested INTEGER NOT NULL,
                        publisherUsername TEXT NOT NULL,
                        formAppName TEXT NOT NULL,
                        formDeveloperName TEXT NOT NULL,
                        formDescription TEXT NOT NULL,
                        formWhatsNew TEXT NOT NULL,
                        formCategory TEXT NOT NULL,
                        formAgeRating TEXT NOT NULL,
                        formIconUrl TEXT NOT NULL,
                        pendingIconPath TEXT NOT NULL,
                        pendingIconMime TEXT NOT NULL,
                        formScreenshotUrlsSerialized TEXT NOT NULL,
                        pendingScreenshotPathsSerialized TEXT NOT NULL,
                        formVersionName TEXT NOT NULL,
                        formVersionCode INTEGER NOT NULL,
                        formMinSdk INTEGER NOT NULL,
                        publishedAppId TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE upload_tasks ADD COLUMN taskType TEXT NOT NULL DEFAULT 'APK'")
                db.execSQL("ALTER TABLE upload_tasks ADD COLUMN mediaItemsSerialized TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE upload_tasks ADD COLUMN completedUrlsSerialized TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE upload_tasks ADD COLUMN completedItemsCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE upload_tasks ADD COLUMN totalItemsCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE upload_tasks ADD COLUMN formApkUrl TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE upload_tasks ADD COLUMN formApkSizeBytes INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE upload_tasks ADD COLUMN formStatus TEXT NOT NULL DEFAULT 'PUBLISHED'")
            }
        }
    }
}
