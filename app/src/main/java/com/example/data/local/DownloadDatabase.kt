package com.example.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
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

@Database(entities = [DownloadTaskEntity::class], version = 1, exportSchema = false)
abstract class DownloadDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
}
