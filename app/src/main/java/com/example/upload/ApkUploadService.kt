package com.example.upload

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.KyroStoreApp
import com.example.MainActivity
import com.example.R
import com.example.data.local.UploadDao
import com.example.data.local.UploadStatus
import com.example.data.local.UploadTaskEntity
import com.example.data.local.UploadTaskType
import com.example.data.model.AgeRating
import com.example.data.model.AppCategory
import com.example.data.model.AppStatus
import com.example.data.repository.PublisherRepository
import com.example.data.repository.StorageUploadException
import com.example.download.ApkDownloadService
import com.example.system.ApkInspector
import com.example.util.FormatUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class ApkUploadService : Service() {

    private data class ProgressCheckpoint(
        val itemIndex: Int = 0,
        val manifestId: String = "",
        val chunkCount: Int = 0,
        val nextChunkIndex: Int = 0,
        val bytesUploaded: Long = 0L
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, MutableSet<Call>>()
    private val latestCheckpoints = ConcurrentHashMap<String, ProgressCheckpoint>()
    private val pauseFlags = ConcurrentHashMap<String, Boolean>()
    private val cancelFlags = ConcurrentHashMap<String, Boolean>()
    private val dbMutexes = ConcurrentHashMap<String, Mutex>()

    @Volatile
    private var currentForegroundNotifId: Int? = null

    private fun mutexFor(taskId: String): Mutex = dbMutexes.getOrPut(taskId) { Mutex() }

    private fun registerCall(taskId: String, call: Call) {
        val set = activeCalls.getOrPut(taskId) { Collections.synchronizedSet(mutableSetOf()) }
        set.add(call)
        if (pauseFlags[taskId] == true || cancelFlags[taskId] == true) {
            runCatching { call.cancel() }
        }
    }

    private fun cancelActiveCalls(taskId: String) {
        val set = activeCalls[taskId] ?: return
        val snapshot = synchronized(set) { set.toList() }
        snapshot.forEach { call -> runCatching { call.cancel() } }
    }

    private val appContainer by lazy { (application as KyroStoreApp).container }
    private val uploadDao: UploadDao by lazy { appContainer.downloadDatabase.uploadDao() }
    private val publisherRepository: PublisherRepository by lazy { appContainer.publisherRepository }
    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        activeJobs.keys.forEach { taskId ->
            pauseFlags[taskId] = true
            cancelActiveCalls(taskId)
            activeJobs[taskId]?.cancel()
        }
        stopSelf(startId)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return START_NOT_STICKY

        when (action) {
            ACTION_START, ACTION_RESUME, ACTION_REQUEST_AUTO_PUBLISH -> {
                val hintTitle = intent.getStringExtra(EXTRA_TITLE_HINT).orEmpty()
                    .ifBlank { getString(R.string.app_name) }
                startForegroundCompat(
                    notifIdFor(taskId),
                    buildPreparingNotification(taskId, hintTitle)
                )
                launchUploadOrPublishWorker(taskId)
            }
            ACTION_PAUSE -> {
                pauseFlags[taskId] = true
                cancelActiveCalls(taskId)
                val runningJob = activeJobs[taskId]
                runningJob?.cancel()
                serviceScope.launch {
                    runningJob?.join()
                    mutexFor(taskId).withLock {
                        persistPausedStateLocked(taskId, null)
                    }
                    stopForegroundIfIdle()
                }
            }
            ACTION_CANCEL -> {
                cancelFlags[taskId] = true
                pauseFlags[taskId] = false
                cancelActiveCalls(taskId)
                val runningJob = activeJobs[taskId]
                runningJob?.cancel()
                serviceScope.launch {
                    runningJob?.join()
                    mutexFor(taskId).withLock {
                        transferForegroundIfNeeded(taskId)
                        cleanupCancelledTask(taskId)
                    }
                    stopForegroundIfIdle()
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun persistPausedStateLocked(taskId: String, fallbackTask: UploadTaskEntity?) {
        val existing = uploadDao.getById(taskId) ?: fallbackTask ?: return
        if (existing.statusEnum() in setOf(
                UploadStatus.COMPLETED,
                UploadStatus.PUBLISHED,
                UploadStatus.PUBLISHING
            )
        ) {
            return
        }
        val cp = latestCheckpoints[taskId]
        val sameItem = cp != null && cp.itemIndex == existing.completedItemsCount
        val mergedManifestId = if (sameItem && cp!!.manifestId.isNotBlank()) cp.manifestId else existing.manifestId
        val mergedChunkCount = if (sameItem) maxOf(existing.chunkCount, cp!!.chunkCount) else existing.chunkCount
        val mergedNextChunk = if (sameItem) maxOf(existing.nextChunkIndex, cp!!.nextChunkIndex) else existing.nextChunkIndex
        val mergedBytes = maxOf(existing.bytesUploaded, cp?.bytesUploaded ?: 0L)
            .coerceAtMost(existing.totalBytes.coerceAtLeast(1L))

        val paused = existing.copy(
            status = UploadStatus.PAUSED.name,
            manifestId = mergedManifestId,
            chunkCount = mergedChunkCount,
            nextChunkIndex = mergedNextChunk,
            bytesUploaded = mergedBytes,
            speedBytesPerSec = 0L,
            etaSeconds = -1L,
            updatedAtMillis = System.currentTimeMillis()
        )
        uploadDao.upsert(paused)
        transferForegroundIfNeeded(taskId)
        showPausedNotification(paused)
    }

    private fun launchUploadOrPublishWorker(taskId: String) {
        if (activeJobs[taskId]?.isActive == true) return
        pauseFlags[taskId] = false
        cancelFlags[taskId] = false

        val job = serviceScope.launch {
            val initialTask = uploadDao.getById(taskId) ?: run {
                activeJobs.remove(taskId)
                stopForegroundIfIdle()
                return@launch
            }
            var currentTask: UploadTaskEntity = initialTask

            try {
                when (initialTask.taskTypeEnum()) {
                    UploadTaskType.APK -> {
                        val finishedTask = runApkUploadStep(initialTask) ?: return@launch
                        currentTask = finishedTask
                        val latest = uploadDao.getById(taskId) ?: finishedTask
                        if (!latest.autoPublishRequested) {
                            val completed = latest.copy(
                                status = UploadStatus.COMPLETED.name,
                                errorHttpCode = null,
                                errorMessage = "",
                                updatedAtMillis = System.currentTimeMillis()
                            )
                            uploadDao.upsert(completed)
                            transferForegroundIfNeeded(taskId)
                            showCompletedNotification(completed)
                            return@launch
                        }
                        executeAutoPublish(latest)
                    }
                    UploadTaskType.ICON, UploadTaskType.SCREENSHOTS -> {
                        val finishedTask = runMediaUploadStep(initialTask) ?: return@launch
                        currentTask = finishedTask
                        val latest = uploadDao.getById(taskId) ?: finishedTask
                        if (!latest.autoPublishRequested) {
                            val completed = latest.copy(
                                status = UploadStatus.COMPLETED.name,
                                errorHttpCode = null,
                                errorMessage = "",
                                updatedAtMillis = System.currentTimeMillis()
                            )
                            uploadDao.upsert(completed)
                            transferForegroundIfNeeded(taskId)
                            showCompletedNotification(completed)
                            return@launch
                        }
                        executeAutoPublish(latest)
                    }
                }
            } catch (_: PublisherRepository.UploadPausedException) {
                withContext(NonCancellable) {
                    mutexFor(taskId).withLock {
                        persistPausedStateLocked(taskId, currentTask)
                    }
                }
            } catch (_: CancellationException) {
                withContext(NonCancellable) {
                    mutexFor(taskId).withLock {
                        transferForegroundIfNeeded(taskId)
                        if (cancelFlags[taskId] == true) {
                            cleanupCancelledTask(taskId)
                        } else if (pauseFlags[taskId] == true) {
                            persistPausedStateLocked(taskId, currentTask)
                        }
                    }
                }
            } catch (e: Exception) {
                mutexFor(taskId).withLock {
                    val latest = uploadDao.getById(taskId) ?: currentTask
                    val storageEx = e as? StorageUploadException
                    val isOfflinePause = latest.supportsPauseResume &&
                        !appContainer.connectivityObserver.isOnlineNow()
                    if (isOfflinePause) {
                        persistPausedStateLocked(taskId, latest)
                    } else {
                        val updated = latest.copy(
                            status = UploadStatus.FAILED.name,
                            speedBytesPerSec = 0L,
                            etaSeconds = -1L,
                            errorHttpCode = storageEx?.httpCode,
                            errorMessage = storageEx?.message ?: e.localizedMessage ?: "Upload failed",
                            updatedAtMillis = System.currentTimeMillis()
                        )
                        uploadDao.upsert(updated)
                        transferForegroundIfNeeded(taskId)
                        showFailedNotification(updated)
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    activeCalls.remove(taskId)
                    activeJobs.remove(taskId)
                    stopForegroundIfIdle()
                }
            }
        }

        activeJobs[taskId] = job
    }

    private suspend fun runApkUploadStep(initialTask: UploadTaskEntity): UploadTaskEntity? {
        val taskId = initialTask.taskId
        var currentTask = initialTask

        val stagedApkFile = ensureStagedInFilesDir(currentTask)
        if (stagedApkFile != null && stagedApkFile.absolutePath != currentTask.localFilePath) {
            currentTask = currentTask.copy(
                localFilePath = stagedApkFile.absolutePath,
                updatedAtMillis = System.currentTimeMillis()
            )
            uploadDao.upsert(currentTask)
        }

        if (ApkInspector.isValidHttpsUrl(currentTask.uploadedApkUrl)) {
            return currentTask
        }

        val localFile = File(currentTask.localFilePath)
        if (!localFile.exists() || localFile.length() <= 0L) {
            val failed = currentTask.copy(
                status = UploadStatus.FAILED.name,
                errorHttpCode = 0,
                errorMessage = "Staged APK file no longer exists on device",
                updatedAtMillis = System.currentTimeMillis()
            )
            uploadDao.upsert(failed)
            transferForegroundIfNeeded(taskId)
            showFailedNotification(failed)
            return null
        }

        val totalApkBytes = localFile.length()
        val initialResumeBytes = currentTask.bytesUploaded.coerceIn(0L, totalApkBytes)
        currentTask = currentTask.copy(
            status = UploadStatus.UPLOADING.name,
            errorHttpCode = null,
            errorMessage = "",
            totalBytes = totalApkBytes,
            bytesUploaded = initialResumeBytes,
            updatedAtMillis = System.currentTimeMillis()
        )
        uploadDao.upsert(currentTask)
        latestCheckpoints[taskId] = ProgressCheckpoint(
            itemIndex = 0,
            manifestId = currentTask.manifestId,
            chunkCount = currentTask.chunkCount,
            nextChunkIndex = currentTask.nextChunkIndex,
            bytesUploaded = initialResumeBytes
        )
        notificationManager.notify(notifIdFor(taskId), buildProgressNotification(currentTask))

        val stamp = System.currentTimeMillis()
        val safePkg = currentTask.packageName.ifBlank { "app_$stamp" }
        val objectPath =
            "publishers/${currentTask.publisherId}/$safePkg/${currentTask.versionCode}_$stamp.apk"

        var lastReportTime = System.currentTimeMillis()
        var lastReportBytes = initialResumeBytes
        var lastReportedChunk = currentTask.nextChunkIndex

        val uploadResult = publisherRepository.uploadApkResumable(
            file = localFile,
            objectPath = objectPath,
            sha256 = currentTask.sha256,
            existingManifestId = currentTask.manifestId,
            startChunkIndex = currentTask.nextChunkIndex,
            isPaused = { pauseFlags[taskId] == true },
            isCancelled = { cancelFlags[taskId] == true },
            onCallCreated = { call -> registerCall(taskId, call) },
            onModeResolved = { supportsPause, manifestId, chunkCount ->
                withContext(NonCancellable) {
                    latestCheckpoints.compute(taskId) { _, prev ->
                        val cur = prev ?: ProgressCheckpoint()
                        cur.copy(
                            manifestId = manifestId.ifBlank { cur.manifestId },
                            chunkCount = maxOf(cur.chunkCount, chunkCount)
                        )
                    }
                    mutexFor(taskId).withLock {
                        val latest = uploadDao.getById(taskId) ?: initialTask
                        val updated = latest.copy(
                            supportsPauseResume = supportsPause,
                            manifestId = manifestId.ifBlank { latest.manifestId },
                            chunkCount = chunkCount.coerceAtLeast(latest.chunkCount),
                            updatedAtMillis = System.currentTimeMillis()
                        )
                        uploadDao.upsert(updated)
                    }
                }
            },
            onProgress = { sent, total, completedChunks ->
                val safeTotal = total.coerceAtLeast(sent).coerceAtLeast(1L)
                val monotonicSent = maxOf(sent, initialResumeBytes).coerceAtMost(safeTotal)
                latestCheckpoints.compute(taskId) { _, prev ->
                    val cur = prev ?: ProgressCheckpoint()
                    cur.copy(
                        nextChunkIndex = maxOf(cur.nextChunkIndex, completedChunks),
                        bytesUploaded = maxOf(cur.bytesUploaded, monotonicSent)
                    )
                }

                val now = System.currentTimeMillis()
                val elapsedMs = now - lastReportTime
                val chunkAdvanced = completedChunks > lastReportedChunk
                if (chunkAdvanced || elapsedMs >= 250L || sent >= total) {
                    val deltaBytes = (monotonicSent - lastReportBytes).coerceAtLeast(0L)
                    val speedBps = if (elapsedMs > 0L) (deltaBytes * 1000L) / elapsedMs else 0L
                    val remaining = (safeTotal - monotonicSent).coerceAtLeast(0L)
                    val etaSec = if (speedBps > 0L && remaining > 0L) remaining / speedBps else -1L

                    serviceScope.launch {
                        mutexFor(taskId).withLock {
                            val latest = uploadDao.getById(taskId) ?: return@withLock
                            if (latest.statusEnum() == UploadStatus.PAUSED ||
                                pauseFlags[taskId] == true ||
                                cancelFlags[taskId] == true
                            ) {
                                return@withLock
                            }
                            val updated = latest.copy(
                                bytesUploaded = maxOf(latest.bytesUploaded, monotonicSent).coerceAtMost(safeTotal),
                                totalBytes = safeTotal,
                                speedBytesPerSec = speedBps,
                                etaSeconds = etaSec,
                                nextChunkIndex = maxOf(latest.nextChunkIndex, completedChunks),
                                status = UploadStatus.UPLOADING.name,
                                updatedAtMillis = now
                            )
                            uploadDao.upsert(updated)
                            notificationManager.notify(
                                notifIdFor(taskId),
                                buildProgressNotification(updated)
                            )
                        }
                    }

                    lastReportTime = now
                    lastReportBytes = monotonicSent
                    lastReportedChunk = completedChunks
                }
            }
        )

        val uploadedUrl = uploadResult.getOrElse { err ->
            mutexFor(taskId).withLock {
                val latest = uploadDao.getById(taskId) ?: initialTask
                val storageEx = err as? StorageUploadException
                val isOfflinePause = latest.supportsPauseResume &&
                    !appContainer.connectivityObserver.isOnlineNow()
                if (isOfflinePause) {
                    persistPausedStateLocked(taskId, latest)
                } else {
                    val failed = latest.copy(
                        status = UploadStatus.FAILED.name,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        errorHttpCode = storageEx?.httpCode,
                        errorMessage = storageEx?.message ?: err.localizedMessage ?: "Upload failed",
                        updatedAtMillis = System.currentTimeMillis()
                    )
                    uploadDao.upsert(failed)
                    transferForegroundIfNeeded(taskId)
                    showFailedNotification(failed)
                }
            }
            return null
        }

        runCatching { localFile.delete() }
        latestCheckpoints.remove(taskId)
        return mutexFor(taskId).withLock {
            val latestAfterUpload = uploadDao.getById(taskId) ?: initialTask
            val done = latestAfterUpload.copy(
                uploadedApkUrl = uploadedUrl,
                bytesUploaded = latestAfterUpload.totalBytes,
                speedBytesPerSec = 0L,
                etaSeconds = 0L,
                nextChunkIndex = latestAfterUpload.chunkCount,
                updatedAtMillis = System.currentTimeMillis()
            )
            uploadDao.upsert(done)
            done
        }
    }

    private suspend fun runMediaUploadStep(initialTask: UploadTaskEntity): UploadTaskEntity? {
        val taskId = initialTask.taskId
        val entries = StagedMediaEntry.parseAll(initialTask.mediaItemsSerialized)
        if (entries.isEmpty()) {
            val existingDoneUrls = initialTask.completedUrlsSerialized.lines()
                .map { it.trim() }
                .filter { ApkInspector.isValidHttpsUrl(it) }
            if (existingDoneUrls.isNotEmpty()) {
                return initialTask
            }
            val failed = initialTask.copy(
                status = UploadStatus.FAILED.name,
                errorHttpCode = 0,
                errorMessage = "No staged images found to upload",
                updatedAtMillis = System.currentTimeMillis()
            )
            uploadDao.upsert(failed)
            transferForegroundIfNeeded(taskId)
            showFailedNotification(failed)
            return null
        }

        val totalItems = entries.size.coerceAtLeast(1)
        val totalBytes = entries.sumOf { it.sizeBytes }.coerceAtLeast(initialTask.totalBytes).coerceAtLeast(1L)
        val completedUrls = initialTask.completedUrlsSerialized.lines()
            .map { ApkInspector.normalizeHttpsUrl(it) }
            .filter { ApkInspector.isValidHttpsUrl(it) }
            .toMutableList()
        var startIdx = initialTask.completedItemsCount.coerceIn(0, totalItems)
        var completedBytesBeforeCurrent = entries.take(startIdx).sumOf { it.sizeBytes }

        // Preserve partial progress of the active in-progress item across Pause/Resume (never reset to 0!)
        val activeEntryBytes = entries.getOrNull(startIdx)?.sizeBytes ?: 0L
        val maxAllowedInitial = (completedBytesBeforeCurrent + activeEntryBytes).coerceAtMost(totalBytes)
        val initialResumeBytes = maxOf(completedBytesBeforeCurrent, initialTask.bytesUploaded)
            .coerceIn(completedBytesBeforeCurrent.coerceAtMost(totalBytes), maxAllowedInitial)

        var working = initialTask.copy(
            status = UploadStatus.UPLOADING.name,
            supportsPauseResume = true,
            totalBytes = totalBytes,
            bytesUploaded = initialResumeBytes,
            totalItemsCount = totalItems,
            completedItemsCount = startIdx,
            errorHttpCode = null,
            errorMessage = "",
            updatedAtMillis = System.currentTimeMillis()
        )
        uploadDao.upsert(working)
        latestCheckpoints[taskId] = ProgressCheckpoint(
            itemIndex = startIdx,
            manifestId = working.manifestId,
            chunkCount = working.chunkCount,
            nextChunkIndex = working.nextChunkIndex,
            bytesUploaded = initialResumeBytes
        )
        notificationManager.notify(notifIdFor(taskId), buildProgressNotification(working))

        val stamp = System.currentTimeMillis()
        val safePkg = working.packageName.ifBlank { "app_$stamp" }

        for (idx in startIdx until totalItems) {
            if (cancelFlags[taskId] == true) throw CancellationException("Cancelled by user")
            if (pauseFlags[taskId] == true) throw PublisherRepository.UploadPausedException()

            val entry = entries[idx]
            if (entry.filePath.startsWith("__done__")) {
                startIdx = idx + 1
                continue
            }

            val file = File(entry.filePath)
            if (!file.exists() || file.length() <= 0L) {
                val failed = working.copy(
                    status = UploadStatus.FAILED.name,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    errorHttpCode = 0,
                    errorMessage = "Staged image file is missing on device (${entry.displayName})",
                    updatedAtMillis = System.currentTimeMillis()
                )
                uploadDao.upsert(failed)
                transferForegroundIfNeeded(taskId)
                showFailedNotification(failed)
                return null
            }

            val itemManifestId = if (idx == startIdx) working.manifestId else ""
            val itemStartChunk = if (idx == startIdx) working.nextChunkIndex else 0
            val itemResumeFloorBytes = if (idx == startIdx) {
                (initialResumeBytes - completedBytesBeforeCurrent).coerceIn(0L, file.length())
            } else {
                0L
            }

            var lastReportTime = System.currentTimeMillis()
            var lastSentForFile = itemResumeFloorBytes
            var lastReportedChunk = itemStartChunk

            val ext = when (entry.mimeType) {
                "image/png" -> "png"
                "image/jpeg" -> "jpg"
                else -> "webp"
            }
            val objectPath = if (working.taskTypeEnum() == UploadTaskType.ICON) {
                "publishers/${working.publisherId}/$safePkg/icon_$stamp.$ext"
            } else {
                "publishers/${working.publisherId}/$safePkg/screen_${idx}_$stamp.$ext"
            }

            val res = publisherRepository.uploadMediaResumable(
                file = file,
                objectPath = objectPath,
                mimeType = entry.mimeType,
                existingManifestId = itemManifestId,
                startChunkIndex = itemStartChunk,
                isPaused = { pauseFlags[taskId] == true },
                isCancelled = { cancelFlags[taskId] == true },
                onCallCreated = { call -> registerCall(taskId, call) },
                onModeResolved = { supportsPause, manifestId, chunkCount ->
                    withContext(NonCancellable) {
                        latestCheckpoints.compute(taskId) { _, prev ->
                            val cur = prev ?: ProgressCheckpoint(itemIndex = idx)
                            if (cur.itemIndex == idx) {
                                cur.copy(
                                    manifestId = manifestId.ifBlank { cur.manifestId },
                                    chunkCount = maxOf(cur.chunkCount, chunkCount)
                                )
                            } else cur
                        }
                        mutexFor(taskId).withLock {
                            val latest = uploadDao.getById(taskId) ?: working
                            val updated = latest.copy(
                                supportsPauseResume = supportsPause,
                                manifestId = manifestId.ifBlank { latest.manifestId },
                                chunkCount = maxOf(latest.chunkCount, chunkCount),
                                updatedAtMillis = System.currentTimeMillis()
                            )
                            uploadDao.upsert(updated)
                            working = updated
                        }
                    }
                },
                onProgress = { sent, fileTotal, completedChunks ->
                    val monotonicItemSent = maxOf(sent, itemResumeFloorBytes).coerceAtMost(fileTotal)
                    val overallSent = (completedBytesBeforeCurrent + monotonicItemSent).coerceAtMost(totalBytes)
                    latestCheckpoints.compute(taskId) { _, prev ->
                        val cur = prev ?: ProgressCheckpoint(itemIndex = idx)
                        if (cur.itemIndex == idx) {
                            cur.copy(
                                nextChunkIndex = maxOf(cur.nextChunkIndex, completedChunks),
                                bytesUploaded = maxOf(cur.bytesUploaded, overallSent)
                            )
                        } else cur
                    }

                    val now = System.currentTimeMillis()
                    val elapsedMs = now - lastReportTime
                    val chunkAdvanced = completedChunks > lastReportedChunk
                    if (chunkAdvanced || elapsedMs >= 220L || sent >= fileTotal) {
                        val deltaBytes = (monotonicItemSent - lastSentForFile).coerceAtLeast(0L)
                        val speedBps = if (elapsedMs > 0L) (deltaBytes * 1000L) / elapsedMs else 0L
                        val remaining = (totalBytes - overallSent).coerceAtLeast(0L)
                        val etaSec = if (speedBps > 0L && remaining > 0L) remaining / speedBps else -1L

                        serviceScope.launch {
                            mutexFor(taskId).withLock {
                                val latest = uploadDao.getById(taskId) ?: return@withLock
                                if (latest.statusEnum() == UploadStatus.PAUSED ||
                                    pauseFlags[taskId] == true ||
                                    cancelFlags[taskId] == true
                                ) {
                                    return@withLock
                                }
                                val updated = latest.copy(
                                    fileName = entry.displayName,
                                    bytesUploaded = maxOf(latest.bytesUploaded, overallSent).coerceAtMost(totalBytes),
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = speedBps,
                                    etaSeconds = etaSec,
                                    nextChunkIndex = maxOf(latest.nextChunkIndex, completedChunks),
                                    completedItemsCount = idx,
                                    totalItemsCount = totalItems,
                                    status = UploadStatus.UPLOADING.name,
                                    updatedAtMillis = now
                                )
                                uploadDao.upsert(updated)
                                notificationManager.notify(
                                    notifIdFor(taskId),
                                    buildProgressNotification(updated)
                                )
                            }
                        }

                        lastReportTime = now
                        lastSentForFile = monotonicItemSent
                        lastReportedChunk = completedChunks
                    }
                }
            )

            val uploadedUrl = res.getOrElse { err ->
                mutexFor(taskId).withLock {
                    val latest = uploadDao.getById(taskId) ?: working
                    val storageEx = err as? StorageUploadException
                    val isOfflinePause = !appContainer.connectivityObserver.isOnlineNow()
                    if (isOfflinePause) {
                        persistPausedStateLocked(taskId, latest)
                    } else {
                        val failed = latest.copy(
                            status = UploadStatus.FAILED.name,
                            speedBytesPerSec = 0L,
                            etaSeconds = -1L,
                            errorHttpCode = storageEx?.httpCode,
                            errorMessage = storageEx?.message ?: err.localizedMessage ?: "Image upload failed",
                            updatedAtMillis = System.currentTimeMillis()
                        )
                        uploadDao.upsert(failed)
                        transferForegroundIfNeeded(taskId)
                        showFailedNotification(failed)
                    }
                }
                return null
            }

            // Item succeeded -> delete staged image file and checkpoint URL immediately; reset manifest for next item
            runCatching { file.delete() }
            if (!completedUrls.contains(uploadedUrl)) {
                completedUrls.add(uploadedUrl)
            }
            completedBytesBeforeCurrent += entry.sizeBytes

            latestCheckpoints[taskId] = ProgressCheckpoint(
                itemIndex = idx + 1,
                manifestId = "",
                chunkCount = 0,
                nextChunkIndex = 0,
                bytesUploaded = completedBytesBeforeCurrent.coerceAtMost(totalBytes)
            )

            working = mutexFor(taskId).withLock {
                val latest = uploadDao.getById(taskId) ?: working
                val checkpoint = latest.copy(
                    fileName = entry.displayName,
                    completedUrlsSerialized = completedUrls.joinToString("\n"),
                    completedItemsCount = idx + 1,
                    totalItemsCount = totalItems,
                    manifestId = "",
                    chunkCount = 0,
                    nextChunkIndex = 0,
                    bytesUploaded = completedBytesBeforeCurrent.coerceAtMost(totalBytes),
                    totalBytes = totalBytes,
                    speedBytesPerSec = 0L,
                    updatedAtMillis = System.currentTimeMillis()
                )
                uploadDao.upsert(checkpoint)
                notificationManager.notify(notifIdFor(taskId), buildProgressNotification(checkpoint))
                checkpoint
            }
        }

        latestCheckpoints.remove(taskId)
        return mutexFor(taskId).withLock {
            val latest = uploadDao.getById(taskId) ?: working
            val done = latest.copy(
                completedUrlsSerialized = completedUrls.joinToString("\n"),
                completedItemsCount = totalItems,
                totalItemsCount = totalItems,
                manifestId = "",
                chunkCount = 0,
                nextChunkIndex = 0,
                bytesUploaded = latest.totalBytes,
                speedBytesPerSec = 0L,
                etaSeconds = 0L,
                updatedAtMillis = System.currentTimeMillis()
            )
            uploadDao.upsert(done)
            done
        }
    }

    private suspend fun executeAutoPublish(task: UploadTaskEntity) {
        val publishingTask = task.copy(
            status = UploadStatus.PUBLISHING.name,
            errorHttpCode = null,
            errorMessage = "",
            updatedAtMillis = System.currentTimeMillis()
        )
        uploadDao.upsert(publishingTask)
        notificationManager.notify(notifIdFor(task.taskId), buildPublishingNotification(publishingTask))

        val stamp = System.currentTimeMillis()
        val safePkg = task.packageName.ifBlank { "app_$stamp" }

        // 1) Resolve APK URL & size (join or finish background APK task if needed)
        var resolvedApkUrl = ApkInspector.normalizeHttpsUrl(
            task.uploadedApkUrl.ifBlank { task.formApkUrl }
        )
        var resolvedApkSize = if (task.taskTypeEnum() == UploadTaskType.APK && task.totalBytes > 0L) {
            task.totalBytes
        } else {
            task.formApkSizeBytes
        }
        var resolvedSha256 = task.sha256

        if (!ApkInspector.isValidHttpsUrl(resolvedApkUrl)) {
            val apkTask = uploadDao.getLatestByTypeForForm(
                task.publisherId,
                task.mode,
                task.existingAppId,
                UploadTaskType.APK.name
            )
            if (apkTask != null) {
                activeJobs[apkTask.taskId]?.join()
                val refreshedApk = uploadDao.getById(apkTask.taskId) ?: apkTask
                val readyApk = if (ApkInspector.isValidHttpsUrl(refreshedApk.uploadedApkUrl)) {
                    refreshedApk
                } else {
                    runApkUploadStep(refreshedApk)
                }
                if (readyApk == null || !ApkInspector.isValidHttpsUrl(readyApk.uploadedApkUrl)) {
                    markAutoPublishFailed(
                        publishingTask,
                        IllegalStateException(
                            refreshedApk.errorMessage.ifBlank { getString(R.string.form_validation_apk_url) }
                        )
                    )
                    return
                }
                resolvedApkUrl = ApkInspector.normalizeHttpsUrl(readyApk.uploadedApkUrl)
                if (resolvedApkSize <= 0L) resolvedApkSize = readyApk.totalBytes
                if (resolvedSha256.isBlank()) resolvedSha256 = readyApk.sha256
            }
        }

        if (!ApkInspector.isValidHttpsUrl(resolvedApkUrl) || resolvedApkSize <= 0L) {
            markAutoPublishFailed(
                publishingTask,
                IllegalStateException(getString(R.string.form_validation_apk_url))
            )
            return
        }

        // 2) Resolve Icon URL (from form, active/paused ICON background task, or staged pendingIconPath)
        var resolvedIconUrl = ApkInspector.normalizeHttpsUrl(task.formIconUrl)
        if (!ApkInspector.isValidHttpsUrl(resolvedIconUrl)) {
            if (task.taskTypeEnum() == UploadTaskType.ICON) {
                resolvedIconUrl = ApkInspector.normalizeHttpsUrl(
                    task.completedUrlsSerialized.lines().firstOrNull { it.isNotBlank() }.orEmpty()
                )
            } else {
                val iconTask = uploadDao.getLatestByTypeForForm(
                    task.publisherId,
                    task.mode,
                    task.existingAppId,
                    UploadTaskType.ICON.name
                )
                if (iconTask != null) {
                    activeJobs[iconTask.taskId]?.join()
                    val refreshedIcon = uploadDao.getById(iconTask.taskId) ?: iconTask
                    val existingUrl = refreshedIcon.completedUrlsSerialized.lines()
                        .firstOrNull { ApkInspector.isValidHttpsUrl(ApkInspector.normalizeHttpsUrl(it)) }
                    resolvedIconUrl = if (existingUrl != null) {
                        ApkInspector.normalizeHttpsUrl(existingUrl)
                    } else {
                        val completedIcon = runMediaUploadStep(refreshedIcon)
                        ApkInspector.normalizeHttpsUrl(
                            completedIcon?.completedUrlsSerialized?.lines()?.firstOrNull().orEmpty()
                        )
                    }
                }
            }
        }
        if (!ApkInspector.isValidHttpsUrl(resolvedIconUrl) && task.pendingIconPath.isNotBlank()) {
            val iconFile = File(task.pendingIconPath)
            if (iconFile.exists() && iconFile.length() > 0L) {
                val iconRes = publisherRepository.uploadMediaResumable(
                    file = iconFile,
                    objectPath = "publishers/${task.publisherId}/$safePkg/icon_$stamp.png",
                    mimeType = task.pendingIconMime.ifBlank { "image/png" }
                )
                resolvedIconUrl = iconRes.getOrElse { err ->
                    markAutoPublishFailed(publishingTask, err)
                    return
                }
                runCatching { iconFile.delete() }
            }
        }

        if (!ApkInspector.isValidHttpsUrl(resolvedIconUrl)) {
            markAutoPublishFailed(
                publishingTask,
                IllegalStateException(getString(R.string.form_validation_icon_url))
            )
            return
        }

        // 3) Resolve Screenshots URLs (form + SCREENSHOTS background task + pendingScreenshotPaths)
        val finalScreenshots = task.formScreenshotUrlsSerialized.lines()
            .map { ApkInspector.normalizeHttpsUrl(it) }
            .filter { ApkInspector.isValidHttpsUrl(it) }
            .distinct()
            .toMutableList()

        if (task.taskTypeEnum() == UploadTaskType.SCREENSHOTS) {
            task.completedUrlsSerialized.lines()
                .map { ApkInspector.normalizeHttpsUrl(it) }
                .filter { ApkInspector.isValidHttpsUrl(it) }
                .forEach { if (!finalScreenshots.contains(it) && finalScreenshots.size < 8) finalScreenshots.add(it) }
        } else {
            val shotsTask = uploadDao.getLatestByTypeForForm(
                task.publisherId,
                task.mode,
                task.existingAppId,
                UploadTaskType.SCREENSHOTS.name
            )
            if (shotsTask != null) {
                activeJobs[shotsTask.taskId]?.join()
                val refreshedShots = uploadDao.getById(shotsTask.taskId) ?: shotsTask
                val readyShots = if (refreshedShots.completedItemsCount < refreshedShots.totalItemsCount &&
                    refreshedShots.statusEnum() != UploadStatus.COMPLETED
                ) {
                    runMediaUploadStep(refreshedShots) ?: refreshedShots
                } else {
                    refreshedShots
                }
                readyShots.completedUrlsSerialized.lines()
                    .map { ApkInspector.normalizeHttpsUrl(it) }
                    .filter { ApkInspector.isValidHttpsUrl(it) }
                    .forEach {
                        if (!finalScreenshots.contains(it) && finalScreenshots.size < 8) {
                            finalScreenshots.add(it)
                        }
                    }
            }
        }

        if (task.pendingScreenshotPathsSerialized.isNotBlank()) {
            val entries = task.pendingScreenshotPathsSerialized.lines().filter { it.isNotBlank() }
            entries.forEachIndexed { idx, line ->
                val parts = line.split("|", limit = 2)
                val file = File(parts[0])
                val mime = parts.getOrElse(1) { "image/jpeg" }
                if (file.exists() && file.length() > 0L && finalScreenshots.size < 8) {
                    val shotRes = publisherRepository.uploadMediaResumable(
                        file = file,
                        objectPath = "publishers/${task.publisherId}/$safePkg/screen_${idx}_$stamp.jpg",
                        mimeType = mime
                    )
                    val shotUrl = shotRes.getOrElse { err ->
                        markAutoPublishFailed(publishingTask, err)
                        return
                    }
                    if (!finalScreenshots.contains(shotUrl)) {
                        finalScreenshots.add(shotUrl)
                    }
                    runCatching { file.delete() }
                }
            }
        }

        val category = AppCategory.fromRaw(task.formCategory)
        val ageRating = AgeRating.fromRaw(task.formAgeRating)
        val targetStatus = AppStatus.fromRaw(task.formStatus)
        val versionName = task.formVersionName.ifBlank { task.versionName }
        val versionCode = task.formVersionCode.coerceAtLeast(task.versionCode).coerceAtLeast(1L)
        val minSdk = task.formMinSdk.coerceIn(21L, 36L)

        val publishedAppIdResult: Result<String> =
            if (task.mode == "UPDATE_VERSION" && task.existingAppId.isNotBlank()) {
                val existing = publisherRepository.getAppById(task.existingAppId)
                if (existing == null) {
                    Result.failure(IllegalStateException("Target app could not be found for update."))
                } else {
                    publisherRepository.updateAppInfoOrVersion(
                        existingApp = existing,
                        appName = task.formAppName,
                        developerName = task.formDeveloperName,
                        description = task.formDescription,
                        whatsNew = task.formWhatsNew,
                        category = category,
                        ageRating = ageRating,
                        iconUrl = resolvedIconUrl,
                        screenshotUrls = finalScreenshots.take(8),
                        apkUrl = resolvedApkUrl,
                        apkSizeBytes = resolvedApkSize,
                        apkSha256 = resolvedSha256,
                        versionName = versionName,
                        versionCode = versionCode,
                        minSdk = minSdk,
                        status = targetStatus
                    ).map { existing.id }
                }
            } else {
                publisherRepository.publishNewApp(
                    publisherUsername = task.publisherUsername.ifBlank { "publisher" },
                    appName = task.formAppName,
                    developerName = task.formDeveloperName,
                    packageName = task.packageName,
                    description = task.formDescription,
                    whatsNew = task.formWhatsNew,
                    category = category,
                    ageRating = ageRating,
                    iconUrl = resolvedIconUrl,
                    screenshotUrls = finalScreenshots.take(8),
                    apkUrl = resolvedApkUrl,
                    apkSizeBytes = resolvedApkSize,
                    apkSha256 = resolvedSha256,
                    versionName = versionName,
                    versionCode = versionCode,
                    minSdk = minSdk,
                    status = targetStatus
                )
            }

        val publishedAppId = publishedAppIdResult.getOrElse { err ->
            markAutoPublishFailed(publishingTask, err)
            return
        }

        // Clean up any sibling completed form tasks so dashboard stays tidy
        uploadDao.getForForm(task.publisherId, task.mode, task.existingAppId)
            .filter { it.taskId != task.taskId && it.statusEnum() != UploadStatus.PUBLISHED }
            .forEach { sibling ->
                notificationManager.cancel(notifIdFor(sibling.taskId))
                uploadDao.deleteById(sibling.taskId)
            }

        val finished = publishingTask.copy(
            formIconUrl = resolvedIconUrl,
            pendingIconPath = "",
            formScreenshotUrlsSerialized = finalScreenshots.joinToString("\n"),
            pendingScreenshotPathsSerialized = "",
            status = UploadStatus.PUBLISHED.name,
            publishedAppId = publishedAppId,
            errorHttpCode = null,
            errorMessage = "",
            updatedAtMillis = System.currentTimeMillis()
        )
        uploadDao.upsert(finished)
        transferForegroundIfNeeded(task.taskId)
        showPublishedNotification(finished)
    }

    private suspend fun markAutoPublishFailed(task: UploadTaskEntity, err: Throwable) {
        val storageEx = err as? StorageUploadException
        val failed = task.copy(
            status = UploadStatus.FAILED.name,
            errorHttpCode = storageEx?.httpCode,
            errorMessage = storageEx?.message ?: err.localizedMessage ?: "Publish failed",
            updatedAtMillis = System.currentTimeMillis()
        )
        uploadDao.upsert(failed)
        transferForegroundIfNeeded(task.taskId)
        showFailedNotification(failed)
    }

    private suspend fun cleanupCancelledTask(taskId: String) {
        val existing = uploadDao.getById(taskId)
        if (existing != null) {
            if (existing.localFilePath.isNotBlank()) {
                runCatching { File(existing.localFilePath).delete() }
            }
            if (existing.pendingIconPath.isNotBlank()) {
                runCatching { File(existing.pendingIconPath).delete() }
            }
            if (existing.pendingScreenshotPathsSerialized.isNotBlank()) {
                existing.pendingScreenshotPathsSerialized.lines().forEach { line ->
                    val path = line.substringBefore("|")
                    if (path.isNotBlank()) runCatching { File(path).delete() }
                }
            }
            StagedMediaEntry.parseAll(existing.mediaItemsSerialized).forEach { entry ->
                if (!entry.filePath.startsWith("__done__")) {
                    runCatching { File(entry.filePath).delete() }
                }
            }
            if (existing.statusEnum() != UploadStatus.PUBLISHED) {
                if (existing.manifestId.isNotBlank()) {
                    publisherRepository.deleteApkManifestByIdIfOwned(existing.manifestId)
                }
                if (existing.taskTypeEnum() == UploadTaskType.APK && existing.uploadedApkUrl.isNotBlank()) {
                    publisherRepository.deleteApkManifestIfOwned(existing.uploadedApkUrl)
                }
                if (existing.taskTypeEnum() == UploadTaskType.ICON ||
                    existing.taskTypeEnum() == UploadTaskType.SCREENSHOTS
                ) {
                    existing.completedUrlsSerialized.lines().filter { it.isNotBlank() }.forEach { url ->
                        publisherRepository.deleteMediaIfOwned(url)
                    }
                }
            }
            latestCheckpoints.remove(taskId)
            uploadDao.deleteById(taskId)
        }
        notificationManager.cancel(notifIdFor(taskId))
    }

    private fun ensureStagedInFilesDir(task: UploadTaskEntity): File? {
        if (task.localFilePath.isBlank()) return null
        val current = File(task.localFilePath)
        if (!current.exists()) return null
        val stagingDir = getUploadStagingDir(this)
        if (current.parentFile?.absolutePath == stagingDir.absolutePath) {
            return current
        }
        val dest = File(stagingDir, "upload_${sanitizeFileName(task.taskId)}.apk")
        return runCatching {
            current.copyTo(dest, overwrite = true)
            current.delete()
            dest
        }.getOrElse { current }
    }

    private fun startForegroundCompat(notifId: Int, notification: Notification) {
        currentForegroundNotifId = notifId
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                notifId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(notifId, notification)
        }
    }

    private suspend fun transferForegroundIfNeeded(finishedTaskId: String) {
        val finishedNotifId = notifIdFor(finishedTaskId)
        if (currentForegroundNotifId != finishedNotifId) return

        val otherId = activeJobs.entries.firstOrNull { (id, job) ->
            id != finishedTaskId && job.isActive
        }?.key
        if (otherId != null) {
            val otherTask = uploadDao.getById(otherId)
            if (otherTask != null) {
                startForegroundCompat(notifIdFor(otherId), buildProgressNotification(otherTask))
                return
            }
        }
        currentForegroundNotifId = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
    }

    private suspend fun stopForegroundIfIdle() {
        val hasRunning = activeJobs.values.any { it.isActive }
        if (!hasRunning && uploadDao.countActive() == 0) {
            currentForegroundNotifId = null
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            stopSelf()
        }
    }

    private fun uploadingTitleFor(task: UploadTaskEntity): String = when (task.taskTypeEnum()) {
        UploadTaskType.APK -> getString(R.string.notif_uploading_title, task.displayTitle)
        UploadTaskType.ICON -> getString(
            R.string.notif_uploading_icon_title,
            task.formAppName.ifBlank { task.fileName }
        )
        UploadTaskType.SCREENSHOTS -> {
            val total = task.totalItemsCount.coerceAtLeast(1)
            val currentIdx = (task.completedItemsCount + 1).coerceAtMost(total)
            getString(R.string.notif_uploading_screenshots_title, currentIdx, total)
        }
    }

    private fun pausedTitleFor(task: UploadTaskEntity): String = when (task.taskTypeEnum()) {
        UploadTaskType.APK -> getString(R.string.notif_upload_paused_title, task.displayTitle)
        UploadTaskType.ICON -> getString(
            R.string.notif_upload_paused_title,
            "${getString(R.string.upload_type_icon)} (${task.fileName})"
        )
        UploadTaskType.SCREENSHOTS -> getString(
            R.string.notif_upload_paused_title,
            getString(
                R.string.upload_type_screenshots,
                task.completedItemsCount,
                task.totalItemsCount.coerceAtLeast(1)
            )
        )
    }

    private fun buildPreparingNotification(taskId: String, title: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.notif_uploading_title, title))
            .setContentText(getString(R.string.upload_status_queued))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, 0, true)
            .setContentIntent(createOpenPendingIntent(taskId = taskId, openPublisherOnly = true))
            .build()
    }

    private fun buildProgressNotification(task: UploadTaskEntity): Notification {
        val pauseIntent = PendingIntent.getService(
            this,
            notifIdFor(task.taskId) + 1,
            Intent(this, ApkUploadService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_TASK_ID, task.taskId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            this,
            notifIdFor(task.taskId) + 2,
            Intent(this, ApkUploadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, task.taskId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val progressText = if (task.totalBytes > 0L) {
            "${FormatUtils.formatBytes(task.bytesUploaded)} / ${FormatUtils.formatBytes(task.totalBytes)} (${task.progressPercent}%)"
        } else {
            FormatUtils.formatBytes(task.bytesUploaded)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(uploadingTitleFor(task))
            .setContentText(progressText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, task.progressPercent, task.totalBytes <= 0L)
            .setContentIntent(
                createOpenPendingIntent(
                    taskId = task.taskId,
                    openFormMode = task.mode,
                    openPublisherOnly = task.autoPublishRequested || task.mode == "UPDATE_VERSION"
                )
            )

        if (task.supportsPauseResume) {
            builder.addAction(0, getString(R.string.btn_pause), pauseIntent)
        }
        builder.addAction(0, getString(R.string.btn_cancel_download), cancelIntent)
        return builder.build()
    }

    private fun buildPublishingNotification(task: UploadTaskEntity): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.notif_publishing_title, task.displayTitle))
            .setContentText(getString(R.string.upload_status_publishing))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, 100, true)
            .setContentIntent(createOpenPendingIntent(taskId = task.taskId, openPublisherOnly = true))
            .build()
    }

    private fun showPausedNotification(task: UploadTaskEntity) {
        val resumeRawIntent = Intent(this, ApkUploadService::class.java).apply {
            action = ACTION_RESUME
            putExtra(EXTRA_TASK_ID, task.taskId)
            putExtra(EXTRA_TITLE_HINT, task.displayTitle)
        }
        val resumePendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                notifIdFor(task.taskId) + 3,
                resumeRawIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                notifIdFor(task.taskId) + 3,
                resumeRawIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val cancelIntent = PendingIntent.getService(
            this,
            notifIdFor(task.taskId) + 4,
            Intent(this, ApkUploadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, task.taskId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(pausedTitleFor(task))
            .setContentText(
                getString(
                    R.string.download_bytes_progress,
                    FormatUtils.formatBytes(task.bytesUploaded),
                    FormatUtils.formatBytes(task.totalBytes)
                )
            )
            .setOngoing(false)
            .setProgress(100, task.progressPercent, false)
            .setContentIntent(
                createOpenPendingIntent(
                    taskId = task.taskId,
                    openFormMode = task.mode,
                    openPublisherOnly = task.autoPublishRequested || task.mode == "UPDATE_VERSION"
                )
            )
            .addAction(0, getString(R.string.btn_resume), resumePendingIntent)
            .addAction(0, getString(R.string.btn_cancel_download), cancelIntent)
            .build()
        notificationManager.notify(notifIdFor(task.taskId), notif)
    }

    private fun showCompletedNotification(task: UploadTaskEntity) {
        val title = when (task.taskTypeEnum()) {
            UploadTaskType.APK -> getString(R.string.notif_upload_completed_title, task.displayTitle)
            UploadTaskType.ICON -> getString(R.string.notif_upload_icon_completed_title)
            UploadTaskType.SCREENSHOTS -> getString(
                R.string.notif_upload_screenshots_completed_title,
                task.completedItemsCount.coerceAtLeast(1)
            )
        }
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title)
            .setContentText(getString(R.string.notif_upload_completed_body))
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(
                createOpenPendingIntent(
                    taskId = task.taskId,
                    openFormMode = task.mode,
                    openPublisherOnly = task.mode == "UPDATE_VERSION"
                )
            )
            .build()
        notificationManager.notify(notifIdFor(task.taskId), notif)
    }

    private fun showPublishedNotification(task: UploadTaskEntity) {
        val openIntent = if (task.publishedAppId.isNotBlank()) {
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(ApkDownloadService.EXTRA_OPEN_APP_ID, task.publishedAppId)
            }
        } else {
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_PUBLISHER, true)
            }
        }
        val pi = PendingIntent.getActivity(
            this,
            notifIdFor(task.taskId) + 12,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(getString(R.string.notif_published_title, task.displayTitle))
            .setContentText(getString(R.string.notif_published_body))
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .build()
        notificationManager.notify(notifIdFor(task.taskId), notif)
    }

    private fun showFailedNotification(task: UploadTaskEntity) {
        val retryRawIntent = Intent(this, ApkUploadService::class.java).apply {
            action = ACTION_RESUME
            putExtra(EXTRA_TASK_ID, task.taskId)
            putExtra(EXTRA_TITLE_HINT, task.displayTitle)
        }
        val retryPi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                notifIdFor(task.taskId) + 5,
                retryRawIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                notifIdFor(task.taskId) + 5,
                retryRawIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(getString(R.string.notif_upload_failed_title, task.displayTitle))
            .setContentText(task.errorMessage.ifBlank { getString(R.string.form_storage_error_hint, "") })
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(createOpenPendingIntent(taskId = task.taskId, openPublisherOnly = true))
            .addAction(0, getString(R.string.action_retry), retryPi)
            .build()
        notificationManager.notify(notifIdFor(task.taskId), notif)
    }

    private fun createOpenPendingIntent(
        taskId: String,
        openFormMode: String? = null,
        openPublisherOnly: Boolean = false
    ): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (openPublisherOnly || openFormMode.isNullOrBlank()) {
                putExtra(EXTRA_OPEN_PUBLISHER, true)
            } else {
                putExtra(EXTRA_OPEN_UPLOAD_FORM_MODE, openFormMode)
            }
        }
        return PendingIntent.getActivity(
            this,
            notifIdFor(taskId) + 10,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun notifIdFor(taskId: String): Int = 5000 + (abs(taskId.hashCode()) % 10000) * 15

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "kyrostore_uploads_channel"
        const val ACTION_START = "com.example.action.START_UPLOAD"
        const val ACTION_PAUSE = "com.example.action.PAUSE_UPLOAD"
        const val ACTION_RESUME = "com.example.action.RESUME_UPLOAD"
        const val ACTION_CANCEL = "com.example.action.CANCEL_UPLOAD"
        const val ACTION_REQUEST_AUTO_PUBLISH = "com.example.action.REQUEST_AUTO_PUBLISH"

        const val EXTRA_TASK_ID = "extra_upload_task_id"
        const val EXTRA_TITLE_HINT = "extra_upload_title_hint"
        const val EXTRA_OPEN_PUBLISHER = "extra_open_publisher"
        const val EXTRA_OPEN_UPLOAD_FORM_MODE = "extra_open_upload_form_mode"

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notif_upload_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notif_upload_channel_desc)
                    setShowBadge(true)
                }
                manager.createNotificationChannel(channel)
            }
        }

        fun getUploadStagingDir(context: Context): File =
            File(context.filesDir, "kyro_pending_uploads").apply { mkdirs() }
    }
}
