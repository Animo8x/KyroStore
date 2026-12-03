package com.example.upload

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.data.local.UploadDao
import com.example.data.local.UploadStatus
import com.example.data.local.UploadTaskEntity
import com.example.system.InspectedApk
import com.example.system.PreparedMedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.abs

data class AutoPublishPayload(
    val publisherUsername: String,
    val appName: String,
    val developerName: String,
    val description: String,
    val whatsNew: String,
    val categoryName: String,
    val ageRatingName: String,
    val iconUrl: String,
    val pendingIcon: PreparedMedia?,
    val screenshotUrls: List<String>,
    val pendingScreenshots: List<PreparedMedia>,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Long
)

class UploadController(
    private val context: Context,
    private val uploadDao: UploadDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun observePublisherUploads(publisherId: String): Flow<List<UploadTaskEntity>> =
        uploadDao.observeByPublisher(publisherId)

    fun observeLatestForForm(
        publisherId: String,
        mode: String,
        existingAppId: String
    ): Flow<UploadTaskEntity?> = uploadDao.observeLatestForForm(publisherId, mode, existingAppId)

    suspend fun startApkUpload(
        publisherId: String,
        mode: String,
        existingAppId: String,
        apk: InspectedApk,
        appNameHint: String = ""
    ): String = withContext(Dispatchers.IO) {
        val existingTasks = uploadDao.getForForm(publisherId, mode, existingAppId)
            .filter { it.statusEnum() != UploadStatus.PUBLISHED }

        existingTasks.forEach { old ->
            cancelUpload(old.taskId)
        }

        val taskId = "up_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val stagingDir = ApkUploadService.getUploadStagingDir(context)
        val stagedFile = File(stagingDir, "upload_${taskId}.apk")

        val sourceFile = File(apk.cachedFilePath)
        if (sourceFile.exists() && sourceFile.absolutePath != stagedFile.absolutePath) {
            sourceFile.copyTo(stagedFile, overwrite = true)
            runCatching { sourceFile.delete() }
        }

        val entity = UploadTaskEntity(
            taskId = taskId,
            publisherId = publisherId,
            mode = mode,
            existingAppId = existingAppId,
            fileName = apk.fileName.ifBlank { stagedFile.name },
            localFilePath = stagedFile.absolutePath,
            packageName = apk.packageName,
            appLabel = apk.appLabel,
            versionName = apk.versionName,
            versionCode = apk.versionCode,
            minSdk = apk.minSdk,
            sha256 = apk.sha256,
            totalBytes = if (stagedFile.exists()) stagedFile.length() else apk.sizeBytes,
            bytesUploaded = 0L,
            status = UploadStatus.QUEUED.name,
            formAppName = appNameHint.trim().ifBlank { apk.appLabel },
            updatedAtMillis = System.currentTimeMillis()
        )
        uploadDao.upsert(entity)

        val intent = Intent(context, ApkUploadService::class.java).apply {
            action = ApkUploadService.ACTION_START
            putExtra(ApkUploadService.EXTRA_TASK_ID, taskId)
            putExtra(ApkUploadService.EXTRA_TITLE_HINT, entity.displayTitle)
        }
        ContextCompat.startForegroundService(context, intent)
        taskId
    }

    suspend fun queueAutoPublish(
        taskId: String,
        payload: AutoPublishPayload
    ) = withContext(Dispatchers.IO) {
        val current = uploadDao.getById(taskId) ?: return@withContext
        val stagingDir = ApkUploadService.getUploadStagingDir(context)

        var stagedIconPath = ""
        var stagedIconMime = ""
        if (payload.iconUrl.isBlank() && payload.pendingIcon != null && payload.pendingIcon.file.exists()) {
            val destIcon = File(stagingDir, "icon_${taskId}.bin")
            payload.pendingIcon.file.copyTo(destIcon, overwrite = true)
            stagedIconPath = destIcon.absolutePath
            stagedIconMime = payload.pendingIcon.mimeType
        }

        val stagedShots = mutableListOf<String>()
        payload.pendingScreenshots.forEachIndexed { idx, media ->
            if (media.file.exists()) {
                val destShot = File(stagingDir, "shot_${taskId}_$idx.bin")
                media.file.copyTo(destShot, overwrite = true)
                stagedShots.add("${destShot.absolutePath}|${media.mimeType}")
            }
        }

        val updated = current.copy(
            autoPublishRequested = true,
            publisherUsername = payload.publisherUsername,
            formAppName = payload.appName.trim(),
            formDeveloperName = payload.developerName.trim(),
            formDescription = payload.description.trim(),
            formWhatsNew = payload.whatsNew.trim(),
            formCategory = payload.categoryName,
            formAgeRating = payload.ageRatingName,
            formIconUrl = payload.iconUrl,
            pendingIconPath = stagedIconPath,
            pendingIconMime = stagedIconMime,
            formScreenshotUrlsSerialized = payload.screenshotUrls.joinToString("\n"),
            pendingScreenshotPathsSerialized = stagedShots.joinToString("\n"),
            formVersionName = payload.versionName.trim(),
            formVersionCode = payload.versionCode,
            formMinSdk = payload.minSdk,
            updatedAtMillis = System.currentTimeMillis()
        )
        uploadDao.upsert(updated)

        val intent = Intent(context, ApkUploadService::class.java).apply {
            action = ApkUploadService.ACTION_REQUEST_AUTO_PUBLISH
            putExtra(ApkUploadService.EXTRA_TASK_ID, taskId)
            putExtra(ApkUploadService.EXTRA_TITLE_HINT, updated.displayTitle)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun pauseUpload(taskId: String) {
        val intent = Intent(context, ApkUploadService::class.java).apply {
            action = ApkUploadService.ACTION_PAUSE
            putExtra(ApkUploadService.EXTRA_TASK_ID, taskId)
        }
        context.startService(intent)
    }

    fun resumeUpload(taskId: String, titleHint: String = "") {
        val intent = Intent(context, ApkUploadService::class.java).apply {
            action = ApkUploadService.ACTION_RESUME
            putExtra(ApkUploadService.EXTRA_TASK_ID, taskId)
            putExtra(ApkUploadService.EXTRA_TITLE_HINT, titleHint)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun cancelUpload(taskId: String) {
        val intent = Intent(context, ApkUploadService::class.java).apply {
            action = ApkUploadService.ACTION_CANCEL
            putExtra(ApkUploadService.EXTRA_TASK_ID, taskId)
        }
        context.startService(intent)
    }

    fun dismissTask(task: UploadTaskEntity) {
        scope.launch {
            if (task.localFilePath.isNotBlank()) runCatching { File(task.localFilePath).delete() }
            if (task.pendingIconPath.isNotBlank()) runCatching { File(task.pendingIconPath).delete() }
            if (task.pendingScreenshotPathsSerialized.isNotBlank()) {
                task.pendingScreenshotPathsSerialized.lines().forEach { line ->
                    val path = line.substringBefore("|")
                    if (path.isNotBlank()) runCatching { File(path).delete() }
                }
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notifId = 5000 + (abs(task.taskId.hashCode()) % 10000) * 15
            nm.cancel(notifId)
            uploadDao.deleteById(task.taskId)
        }
    }
}
