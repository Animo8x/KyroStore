package com.example.upload

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.data.local.UploadDao
import com.example.data.local.UploadStatus
import com.example.data.local.UploadTaskEntity
import com.example.data.local.UploadTaskType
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

data class StagedMediaEntry(
    val filePath: String,
    val mimeType: String,
    val displayName: String,
    val sizeBytes: Long
) {
    fun serialize(): String =
        "${filePath}|${mimeType}|${displayName.replace("|", "_").replace("\n", " ")}|$sizeBytes"

    companion object {
        fun parseAll(serialized: String): List<StagedMediaEntry> {
            if (serialized.isBlank()) return emptyList()
            return serialized.lines()
                .mapNotNull { line ->
                    val trimmed = line.trim()
                    if (trimmed.isBlank()) return@mapNotNull null
                    val parts = trimmed.split("|")
                    val path = parts.getOrNull(0).orEmpty()
                    if (path.isBlank()) return@mapNotNull null
                    val mime = parts.getOrNull(1).orEmpty().ifBlank { "image/jpeg" }
                    val name = parts.getOrNull(2).orEmpty().ifBlank { File(path).name }
                    val size = parts.getOrNull(3)?.toLongOrNull() ?: File(path).length().coerceAtLeast(0L)
                    StagedMediaEntry(path, mime, name, size)
                }
        }
    }
}

data class AutoPublishPayload(
    val publisherUsername: String,
    val appName: String,
    val developerName: String,
    val packageName: String,
    val description: String,
    val whatsNew: String,
    val categoryName: String,
    val ageRatingName: String,
    val iconUrl: String,
    val pendingIcon: PreparedMedia?,
    val screenshotUrls: List<String>,
    val pendingScreenshots: List<PreparedMedia>,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val apkSha256: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Long,
    val statusName: String = "PUBLISHED"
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
        existingAppId: String,
        taskType: UploadTaskType = UploadTaskType.APK
    ): Flow<UploadTaskEntity?> =
        uploadDao.observeLatestByTypeForForm(publisherId, mode, existingAppId, taskType.name)

    suspend fun startApkUpload(
        publisherId: String,
        mode: String,
        existingAppId: String,
        apk: InspectedApk,
        appNameHint: String = ""
    ): String = withContext(Dispatchers.IO) {
        val existingTasks = uploadDao.getForFormByType(
            publisherId,
            mode,
            existingAppId,
            UploadTaskType.APK.name
        ).filter { it.statusEnum() != UploadStatus.PUBLISHED }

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
            updatedAtMillis = System.currentTimeMillis(),
            taskType = UploadTaskType.APK.name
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

    suspend fun startIconUpload(
        publisherId: String,
        mode: String,
        existingAppId: String,
        prepared: PreparedMedia,
        appNameHint: String = "",
        packageNameHint: String = ""
    ): String = withContext(Dispatchers.IO) {
        val existingTasks = uploadDao.getForFormByType(
            publisherId,
            mode,
            existingAppId,
            UploadTaskType.ICON.name
        ).filter { it.statusEnum() != UploadStatus.PUBLISHED }

        existingTasks.forEach { old ->
            cancelUpload(old.taskId)
        }

        val taskId = "icon_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val stagingDir = ApkUploadService.getUploadStagingDir(context)
        val ext = when (prepared.mimeType) {
            "image/webp" -> "webp"
            "image/png" -> "png"
            else -> "jpg"
        }
        val stagedFile = File(stagingDir, "${taskId}.$ext")

        if (prepared.file.exists() && prepared.file.absolutePath != stagedFile.absolutePath) {
            prepared.file.copyTo(stagedFile, overwrite = true)
            runCatching { prepared.file.delete() }
        }
        val sizeBytes = if (stagedFile.exists()) stagedFile.length() else prepared.sizeBytes
        val entry = StagedMediaEntry(
            filePath = stagedFile.absolutePath,
            mimeType = prepared.mimeType,
            displayName = prepared.displayName,
            sizeBytes = sizeBytes
        )

        val entity = UploadTaskEntity(
            taskId = taskId,
            publisherId = publisherId,
            mode = mode,
            existingAppId = existingAppId,
            fileName = prepared.displayName.ifBlank { stagedFile.name },
            localFilePath = stagedFile.absolutePath,
            packageName = packageNameHint.trim(),
            versionName = "1.0",
            versionCode = 1L,
            totalBytes = sizeBytes,
            bytesUploaded = 0L,
            status = UploadStatus.QUEUED.name,
            supportsPauseResume = true,
            formAppName = appNameHint.trim(),
            updatedAtMillis = System.currentTimeMillis(),
            taskType = UploadTaskType.ICON.name,
            mediaItemsSerialized = entry.serialize(),
            completedUrlsSerialized = "",
            completedItemsCount = 0,
            totalItemsCount = 1
        )
        uploadDao.upsert(entity)

        val intent = Intent(context, ApkUploadService::class.java).apply {
            action = ApkUploadService.ACTION_START
            putExtra(ApkUploadService.EXTRA_TASK_ID, taskId)
            putExtra(ApkUploadService.EXTRA_TITLE_HINT, entity.fileName)
        }
        ContextCompat.startForegroundService(context, intent)
        taskId
    }

    suspend fun startScreenshotsUpload(
        publisherId: String,
        mode: String,
        existingAppId: String,
        preparedList: List<PreparedMedia>,
        existingUrlCount: Int = 0,
        appNameHint: String = "",
        packageNameHint: String = ""
    ): String? = withContext(Dispatchers.IO) {
        if (preparedList.isEmpty()) return@withContext null

        val oldTasks = uploadDao.getForFormByType(
            publisherId,
            mode,
            existingAppId,
            UploadTaskType.SCREENSHOTS.name
        ).filter { it.statusEnum() != UploadStatus.PUBLISHED }

        // Preserve still-pending items, partial chunk checkpoint, and partial completed URLs if adding more screenshots mid-batch
        val carriedCompletedUrls = mutableListOf<String>()
        val carriedPendingEntries = mutableListOf<StagedMediaEntry>()
        var carriedCompletedBytes = 0L
        var carriedActiveManifestId = ""
        var carriedActiveNextChunk = 0
        var carriedActiveChunkCount = 0
        var carriedActiveUploadedBytes = 0L

        oldTasks.forEach { old ->
            val oldStatus = old.statusEnum()
            if (oldStatus == UploadStatus.COMPLETED) {
                // Already delivered to form text field; remove task row cleanly without deleting uploaded files
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(5000 + (abs(old.taskId.hashCode()) % 10000) * 15)
                uploadDao.deleteById(old.taskId)
            } else {
                // Stop active worker cleanly first via pause broadcast WITHOUT wiping un-uploaded staged files
                context.startService(
                    Intent(context, ApkUploadService::class.java).apply {
                        action = ApkUploadService.ACTION_PAUSE
                        putExtra(ApkUploadService.EXTRA_TASK_ID, old.taskId)
                    }
                )
                carriedCompletedUrls.addAll(
                    old.completedUrlsSerialized.lines().map { it.trim() }.filter { it.isNotBlank() }
                )
                val allOldItems = StagedMediaEntry.parseAll(old.mediaItemsSerialized)
                val remainingIdx = old.completedItemsCount.coerceIn(0, allOldItems.size)
                val finishedItemsBytes = allOldItems.take(remainingIdx).sumOf { it.sizeBytes }
                carriedCompletedBytes += finishedItemsBytes
                if (carriedPendingEntries.isEmpty() && old.manifestId.isNotBlank() && old.nextChunkIndex > 0) {
                    val activeEntry = allOldItems.getOrNull(remainingIdx)
                    if (activeEntry != null && File(activeEntry.filePath).exists()) {
                        carriedActiveManifestId = old.manifestId
                        carriedActiveNextChunk = old.nextChunkIndex
                        carriedActiveChunkCount = old.chunkCount
                        carriedActiveUploadedBytes = (old.bytesUploaded - finishedItemsBytes)
                            .coerceIn(0L, activeEntry.sizeBytes)
                    }
                }
                allOldItems.drop(remainingIdx).forEach { entry ->
                    if (File(entry.filePath).exists()) {
                        carriedPendingEntries.add(entry)
                    }
                }
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(5000 + (abs(old.taskId.hashCode()) % 10000) * 15)
                uploadDao.deleteById(old.taskId)
            }
        }

        val taskId = "shots_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val stagingDir = ApkUploadService.getUploadStagingDir(context)
        val remainingSlots = (8 - existingUrlCount.coerceAtLeast(0) - carriedPendingEntries.size)
            .coerceAtLeast(0)
        val itemsToStage = if (remainingSlots > 0) preparedList.take(remainingSlots) else preparedList.take(8)

        val newEntries = mutableListOf<StagedMediaEntry>()
        itemsToStage.forEachIndexed { idx, media ->
            val ext = when (media.mimeType) {
                "image/webp" -> "webp"
                "image/png" -> "png"
                else -> "jpg"
            }
            val dest = File(stagingDir, "${taskId}_$idx.$ext")
            if (media.file.exists() && media.file.absolutePath != dest.absolutePath) {
                media.file.copyTo(dest, overwrite = true)
                runCatching { media.file.delete() }
            }
            if (dest.exists()) {
                newEntries.add(
                    StagedMediaEntry(
                        filePath = dest.absolutePath,
                        mimeType = media.mimeType,
                        displayName = media.displayName,
                        sizeBytes = dest.length()
                    )
                )
            }
        }

        // Rebuild serialized list keeping placeholder slots for already-completed items if any,
        // or cleanly starting at completedItemsCount = 0 with only pending entries + new entries
        val allPending = (carriedPendingEntries + newEntries).take(8)
        if (allPending.isEmpty()) return@withContext null

        val completedCount = carriedCompletedUrls.size
        val placeholderCompleted = carriedCompletedUrls.mapIndexed { idx, _ ->
            StagedMediaEntry(
                filePath = "__done__$idx",
                mimeType = "image/webp",
                displayName = "screenshot_$idx",
                sizeBytes = 0L
            )
        }
        val combinedItems = placeholderCompleted + allPending
        val totalBytes = carriedCompletedBytes + allPending.sumOf { it.sizeBytes }
        val initialBytesUploaded = (carriedCompletedBytes + carriedActiveUploadedBytes)
            .coerceAtMost(totalBytes)

        val entity = UploadTaskEntity(
            taskId = taskId,
            publisherId = publisherId,
            mode = mode,
            existingAppId = existingAppId,
            fileName = allPending.firstOrNull()?.displayName ?: "screenshots",
            localFilePath = allPending.firstOrNull()?.filePath.orEmpty(),
            packageName = packageNameHint.trim(),
            versionName = "1.0",
            versionCode = 1L,
            totalBytes = totalBytes.coerceAtLeast(1L),
            bytesUploaded = initialBytesUploaded,
            status = UploadStatus.QUEUED.name,
            supportsPauseResume = true,
            manifestId = carriedActiveManifestId,
            nextChunkIndex = carriedActiveNextChunk,
            chunkCount = carriedActiveChunkCount,
            formAppName = appNameHint.trim(),
            updatedAtMillis = System.currentTimeMillis(),
            taskType = UploadTaskType.SCREENSHOTS.name,
            mediaItemsSerialized = combinedItems.joinToString("\n") { it.serialize() },
            completedUrlsSerialized = carriedCompletedUrls.joinToString("\n"),
            completedItemsCount = completedCount,
            totalItemsCount = combinedItems.size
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
            packageName = payload.packageName.trim().ifBlank { current.packageName },
            sha256 = payload.apkSha256.trim().ifBlank { current.sha256 },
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
            formApkUrl = payload.apkUrl,
            formApkSizeBytes = payload.apkSizeBytes,
            formVersionName = payload.versionName.trim(),
            formVersionCode = payload.versionCode,
            formMinSdk = payload.minSdk,
            formStatus = payload.statusName,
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
            deleteLocalFilesForTask(task)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notifId = 5000 + (abs(task.taskId.hashCode()) % 10000) * 15
            nm.cancel(notifId)
            uploadDao.deleteById(task.taskId)
        }
    }

    private fun deleteLocalFilesForTask(task: UploadTaskEntity) {
        if (task.localFilePath.isNotBlank()) runCatching { File(task.localFilePath).delete() }
        if (task.pendingIconPath.isNotBlank()) runCatching { File(task.pendingIconPath).delete() }
        if (task.pendingScreenshotPathsSerialized.isNotBlank()) {
            task.pendingScreenshotPathsSerialized.lines().forEach { line ->
                val path = line.substringBefore("|")
                if (path.isNotBlank()) runCatching { File(path).delete() }
            }
        }
        StagedMediaEntry.parseAll(task.mediaItemsSerialized).forEach { entry ->
            if (!entry.filePath.startsWith("__done__")) {
                runCatching { File(entry.filePath).delete() }
            }
        }
    }
}
