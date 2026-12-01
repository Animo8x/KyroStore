package com.example.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.KyroStoreApp
import com.example.MainActivity
import com.example.R
import com.example.data.local.DownloadDao
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.system.KyroCloudUrls
import com.example.util.FormatUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class ApkDownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pauseFlags = ConcurrentHashMap<String, Boolean>()
    private val cancelFlags = ConcurrentHashMap<String, Boolean>()

    private val appContainer by lazy { (application as KyroStoreApp).container }
    private val downloadDao: DownloadDao by lazy { appContainer.downloadDatabase.downloadDao() }
    private val httpClient: OkHttpClient by lazy { appContainer.downloadHttpClient }
    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        val appId = intent.getStringExtra(EXTRA_APP_ID) ?: return START_NOT_STICKY

        when (action) {
            ACTION_START -> {
                val appName = intent.getStringExtra(EXTRA_APP_NAME).orEmpty()
                val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty()
                val iconUrl = intent.getStringExtra(EXTRA_ICON_URL).orEmpty()
                val apkUrl = intent.getStringExtra(EXTRA_APK_URL).orEmpty()
                val versionName = intent.getStringExtra(EXTRA_VERSION_NAME).orEmpty()
                val versionCode = intent.getLongExtra(EXTRA_VERSION_CODE, 1L)
                val totalBytes = intent.getLongExtra(EXTRA_TOTAL_BYTES, 0L)
                startOrResumeDownload(
                    appId = appId,
                    appName = appName,
                    packageName = packageName,
                    iconUrl = iconUrl,
                    apkUrl = apkUrl,
                    versionName = versionName,
                    versionCode = versionCode,
                    expectedTotalBytes = totalBytes,
                    forceFresh = false
                )
            }
            ACTION_RESUME -> {
                serviceScope.launch {
                    val existing = downloadDao.getById(appId) ?: return@launch
                    startOrResumeDownload(
                        appId = existing.appId,
                        appName = existing.appName,
                        packageName = existing.packageName,
                        iconUrl = existing.iconUrl,
                        apkUrl = existing.apkUrl,
                        versionName = existing.versionName,
                        versionCode = existing.versionCode,
                        expectedTotalBytes = existing.totalBytes,
                        forceFresh = false
                    )
                }
            }
            ACTION_PAUSE -> {
                pauseFlags[appId] = true
                activeJobs[appId]?.cancel()
                serviceScope.launch {
                    val existing = downloadDao.getById(appId) ?: return@launch
                    val pausedTask = existing.copy(
                        status = DownloadStatus.PAUSED.name,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        updatedAtMillis = System.currentTimeMillis()
                    )
                    downloadDao.upsert(pausedTask)
                    showPausedNotification(pausedTask)
                    stopForegroundIfIdle()
                }
            }
            ACTION_CANCEL -> {
                cancelFlags[appId] = true
                pauseFlags[appId] = false
                activeJobs[appId]?.cancel()
                serviceScope.launch {
                    val existing = downloadDao.getById(appId)
                    if (existing != null) {
                        File(existing.filePath).delete()
                        File("${existing.filePath}.part").delete()
                        downloadDao.deleteById(appId)
                    }
                    notificationManager.cancel(notifIdFor(appId))
                    stopForegroundIfIdle()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startOrResumeDownload(
        appId: String,
        appName: String,
        packageName: String,
        iconUrl: String,
        apkUrl: String,
        versionName: String,
        versionCode: Long,
        expectedTotalBytes: Long,
        forceFresh: Boolean
    ) {
        if (activeJobs[appId]?.isActive == true) return
        pauseFlags[appId] = false
        cancelFlags[appId] = false

        val apksDir = getApkStorageDir(this)
        val finalFile = File(apksDir, "${sanitizeFileName(appId)}_v${versionCode}.apk")
        val partFile = File(apksDir, "${sanitizeFileName(appId)}_v${versionCode}.apk.part")
        if (forceFresh) {
            finalFile.delete()
            partFile.delete()
        }

        val initialNotif = buildProgressNotification(
            appId = appId,
            appName = appName,
            percent = 0,
            downloaded = if (partFile.exists()) partFile.length() else 0L,
            total = expectedTotalBytes
        )
        startForegroundCompat(notifIdFor(appId), initialNotif)

        val job = serviceScope.launch {
            var currentTask = DownloadTaskEntity(
                appId = appId,
                appName = appName,
                packageName = packageName,
                iconUrl = iconUrl,
                apkUrl = apkUrl,
                versionName = versionName,
                versionCode = versionCode,
                filePath = finalFile.absolutePath,
                bytesDownloaded = if (partFile.exists()) partFile.length() else 0L,
                totalBytes = expectedTotalBytes,
                status = DownloadStatus.QUEUED.name,
                updatedAtMillis = System.currentTimeMillis()
            )
            downloadDao.upsert(currentTask)

            if (!apkUrl.startsWith("https://")) {
                val failed = currentTask.copy(
                    status = DownloadStatus.FAILED.name,
                    errorMessage = "HTTPS is required for all APK downloads.",
                    updatedAtMillis = System.currentTimeMillis()
                )
                downloadDao.upsert(failed)
                showFailedNotification(failed)
                activeJobs.remove(appId)
                stopForegroundIfIdle()
                return@launch
            }

            try {
                val manifestId = KyroCloudUrls.extractApkManifestId(apkUrl)
                if (manifestId != null) {
                    downloadFromFirestoreChunks(
                        manifestId = manifestId,
                        appId = appId,
                        appName = appName,
                        partFile = partFile,
                        finalFile = finalFile,
                        initialTask = currentTask
                    )
                } else {
                    val existingBytes = if (partFile.exists()) partFile.length() else 0L
                    val existingDb = downloadDao.getById(appId)
                    val savedETag = existingDb?.eTag.orEmpty()

                    val reqBuilder = Request.Builder().url(apkUrl)
                    if (existingBytes > 0L) {
                        reqBuilder.addHeader("Range", "bytes=$existingBytes-")
                        if (savedETag.isNotBlank()) {
                            reqBuilder.addHeader("If-Range", savedETag)
                        }
                    }

                    httpClient.newCall(reqBuilder.build()).execute().use { response ->
                        // Handle 416 Range Not Satisfiable (already complete or server changed)
                        if (response.code == 416 && existingBytes > 0L) {
                            partFile.delete()
                            throw RetryFreshException()
                        }
                        if (!response.isSuccessful) {
                            throw IOException("HTTP ${response.code} ${response.message}")
                        }

                        val body = response.body ?: throw IOException("Empty HTTP response body")
                        val isPartial = response.code == 206
                        val acceptRanges = response.header("Accept-Ranges").orEmpty()
                        val supportsRange = isPartial || acceptRanges.equals("bytes", ignoreCase = true)
                        val eTag = response.header("ETag").orEmpty().ifBlank { savedETag }

                        val contentLength = body.contentLength().coerceAtLeast(0L)
                        val startOffset = if (isPartial) existingBytes else 0L
                        val resolvedTotal = when {
                            isPartial -> {
                                parseTotalFromContentRange(response.header("Content-Range"))
                                    ?: (startOffset + contentLength).takeIf { contentLength > 0L }
                                    ?: expectedTotalBytes
                            }
                            contentLength > 0L -> contentLength
                            else -> expectedTotalBytes
                        }

                        if (!isPartial && partFile.exists()) {
                            partFile.delete()
                        }

                        currentTask = currentTask.copy(
                            bytesDownloaded = startOffset,
                            totalBytes = resolvedTotal,
                            status = DownloadStatus.DOWNLOADING.name,
                            supportsRange = supportsRange,
                            eTag = eTag,
                            errorMessage = "",
                            updatedAtMillis = System.currentTimeMillis()
                        )
                        downloadDao.upsert(currentTask)

                        var downloaded = startOffset
                        var lastReportTime = System.currentTimeMillis()
                        var lastReportBytes = startOffset
                        var reportedFirstChunk = false

                        body.byteStream().use { input ->
                            FileOutputStream(partFile, isPartial).use { output ->
                                val buffer = ByteArray(16 * 1024)
                                while (true) {
                                    if (cancelFlags[appId] == true) {
                                        throw CancellationException("Cancelled by user")
                                    }
                                    if (pauseFlags[appId] == true) {
                                        throw PausedByUserException()
                                    }
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    downloaded += read

                                    val now = System.currentTimeMillis()
                                    val elapsedMs = now - lastReportTime
                                    if (!reportedFirstChunk || elapsedMs >= 350L) {
                                        reportedFirstChunk = true
                                        val deltaBytes = (downloaded - lastReportBytes).coerceAtLeast(0L)
                                        val speedBps = if (elapsedMs > 0L) (deltaBytes * 1000L) / elapsedMs else 0L
                                        val remaining = (resolvedTotal - downloaded).coerceAtLeast(0L)
                                        val etaSec = if (speedBps > 0L && resolvedTotal > 0L) remaining / speedBps else -1L

                                        currentTask = currentTask.copy(
                                            bytesDownloaded = downloaded,
                                            totalBytes = resolvedTotal.coerceAtLeast(downloaded),
                                            speedBytesPerSec = speedBps,
                                            etaSeconds = etaSec,
                                            status = DownloadStatus.DOWNLOADING.name,
                                            updatedAtMillis = now
                                        )
                                        downloadDao.upsert(currentTask)
                                        notificationManager.notify(
                                            notifIdFor(appId),
                                            buildProgressNotification(
                                                appId = appId,
                                                appName = appName,
                                                percent = currentTask.progressPercent,
                                                downloaded = downloaded,
                                                total = currentTask.totalBytes
                                            )
                                        )
                                        lastReportTime = now
                                        lastReportBytes = downloaded
                                    }
                                }
                                output.flush()
                            }
                        }

                        if (finalFile.exists()) finalFile.delete()
                        if (!partFile.renameTo(finalFile)) {
                            partFile.copyTo(finalFile, overwrite = true)
                            partFile.delete()
                        }

                        val completedTask = currentTask.copy(
                            bytesDownloaded = finalFile.length(),
                            totalBytes = finalFile.length(),
                            speedBytesPerSec = 0L,
                            etaSeconds = 0L,
                            status = DownloadStatus.COMPLETED.name,
                            errorMessage = "",
                            updatedAtMillis = System.currentTimeMillis()
                        )
                        downloadDao.upsert(completedTask)
                        showCompletedNotification(completedTask)
                        appContainer.storeRepository.incrementDownloadCountIfSignedIn(appId)
                    }
                }
            } catch (_: PausedByUserException) {
                val latestBytes = if (partFile.exists()) partFile.length() else currentTask.bytesDownloaded
                val pausedTask = currentTask.copy(
                    bytesDownloaded = latestBytes,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    status = DownloadStatus.PAUSED.name,
                    updatedAtMillis = System.currentTimeMillis()
                )
                downloadDao.upsert(pausedTask)
                showPausedNotification(pausedTask)
            } catch (_: CancellationException) {
                if (cancelFlags[appId] == true) {
                    partFile.delete()
                    finalFile.delete()
                    downloadDao.deleteById(appId)
                    notificationManager.cancel(notifIdFor(appId))
                } else if (pauseFlags[appId] == true) {
                    val latestBytes = if (partFile.exists()) partFile.length() else currentTask.bytesDownloaded
                    val pausedTask = currentTask.copy(
                        bytesDownloaded = latestBytes,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        status = DownloadStatus.PAUSED.name,
                        updatedAtMillis = System.currentTimeMillis()
                    )
                    downloadDao.upsert(pausedTask)
                    showPausedNotification(pausedTask)
                }
            } catch (_: RetryFreshException) {
                activeJobs.remove(appId)
                startOrResumeDownload(
                    appId = appId,
                    appName = appName,
                    packageName = packageName,
                    iconUrl = iconUrl,
                    apkUrl = apkUrl,
                    versionName = versionName,
                    versionCode = versionCode,
                    expectedTotalBytes = expectedTotalBytes,
                    forceFresh = true
                )
                return@launch
            } catch (e: Exception) {
                val latestBytes = if (partFile.exists()) partFile.length() else currentTask.bytesDownloaded
                val canResumeOnNet = currentTask.supportsRange && latestBytes > 0L
                val failedTask = currentTask.copy(
                    bytesDownloaded = latestBytes,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    status = if (canResumeOnNet && !appContainer.connectivityObserver.isOnlineNow()) {
                        DownloadStatus.PAUSED.name
                    } else {
                        DownloadStatus.FAILED.name
                    },
                    errorMessage = e.localizedMessage ?: "Download interrupted",
                    updatedAtMillis = System.currentTimeMillis()
                )
                downloadDao.upsert(failedTask)
                if (failedTask.statusEnum() == DownloadStatus.PAUSED) {
                    showPausedNotification(failedTask)
                } else {
                    showFailedNotification(failedTask)
                }
            } finally {
                activeJobs.remove(appId)
                stopForegroundIfIdle()
            }
        }
        activeJobs[appId] = job
    }

    private suspend fun downloadFromFirestoreChunks(
        manifestId: String,
        appId: String,
        appName: String,
        partFile: File,
        finalFile: File,
        initialTask: DownloadTaskEntity
    ) {
        val manifestRef = appContainer.firestore.collection("apk_manifests").document(manifestId)
        val manifestSnap = manifestRef.get().await()
        if (!manifestSnap.exists()) {
            throw IOException("Cloud APK manifest not found")
        }
        val totalBytes = manifestSnap.getLong("sizeBytes") ?: initialTask.totalBytes
        val chunkCount = (manifestSnap.getLong("chunkCount") ?: 0L).toInt()
        val chunkSizeBytes = (manifestSnap.getLong("chunkSizeBytes") ?: 0L)
        if (chunkCount <= 0 || chunkSizeBytes <= 0L) {
            throw IOException("Invalid APK manifest metadata")
        }

        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        val startChunk = (existingBytes / chunkSizeBytes).toInt().coerceIn(0, chunkCount)
        val alignedOffset = startChunk.toLong() * chunkSizeBytes

        var currentTask = initialTask.copy(
            bytesDownloaded = alignedOffset,
            totalBytes = totalBytes,
            status = DownloadStatus.DOWNLOADING.name,
            supportsRange = true,
            errorMessage = "",
            updatedAtMillis = System.currentTimeMillis()
        )
        downloadDao.upsert(currentTask)

        var downloaded = alignedOffset
        var lastReportTime = System.currentTimeMillis()
        var lastReportBytes = alignedOffset

        RandomAccessFile(partFile, "rw").use { raf ->
            raf.setLength(alignedOffset)
            raf.seek(alignedOffset)

            for (index in startChunk until chunkCount) {
                if (cancelFlags[appId] == true) throw CancellationException("Cancelled by user")
                if (pauseFlags[appId] == true) throw PausedByUserException()

                val chunkSnap = manifestRef.collection("chunks").document(index.toString()).get().await()
                val base64 = chunkSnap.getString("dataBase64")
                    ?: throw IOException("Missing APK chunk #$index")
                val chunkBytes = Base64.decode(base64, Base64.DEFAULT)
                raf.write(chunkBytes)
                downloaded += chunkBytes.size

                val now = System.currentTimeMillis()
                val elapsedMs = (now - lastReportTime).coerceAtLeast(1L)
                val deltaBytes = (downloaded - lastReportBytes).coerceAtLeast(0L)
                val speedBps = (deltaBytes * 1000L) / elapsedMs
                val remaining = (totalBytes - downloaded).coerceAtLeast(0L)
                val etaSec = if (speedBps > 0L && totalBytes > 0L) remaining / speedBps else -1L

                currentTask = currentTask.copy(
                    bytesDownloaded = downloaded,
                    totalBytes = totalBytes.coerceAtLeast(downloaded),
                    speedBytesPerSec = speedBps,
                    etaSeconds = etaSec,
                    status = DownloadStatus.DOWNLOADING.name,
                    updatedAtMillis = now
                )
                downloadDao.upsert(currentTask)
                notificationManager.notify(
                    notifIdFor(appId),
                    buildProgressNotification(
                        appId = appId,
                        appName = appName,
                        percent = currentTask.progressPercent,
                        downloaded = downloaded,
                        total = currentTask.totalBytes
                    )
                )
                lastReportTime = now
                lastReportBytes = downloaded
            }
        }

        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }

        val completedTask = currentTask.copy(
            bytesDownloaded = finalFile.length(),
            totalBytes = finalFile.length(),
            speedBytesPerSec = 0L,
            etaSeconds = 0L,
            status = DownloadStatus.COMPLETED.name,
            errorMessage = "",
            updatedAtMillis = System.currentTimeMillis()
        )
        downloadDao.upsert(completedTask)
        showCompletedNotification(completedTask)
        appContainer.storeRepository.incrementDownloadCountIfSignedIn(appId)
    }

    private fun startForegroundCompat(notifId: Int, notification: Notification) {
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

    private suspend fun stopForegroundIfIdle() {
        val hasRunning = activeJobs.values.any { it.isActive }
        if (!hasRunning && downloadDao.countActive() == 0) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            stopSelf()
        }
    }

    private fun buildProgressNotification(
        appId: String,
        appName: String,
        percent: Int,
        downloaded: Long,
        total: Long
    ): Notification {
        val openAppIntent = createOpenAppPendingIntent(appId)
        val pauseIntent = PendingIntent.getService(
            this,
            notifIdFor(appId) + 1,
            Intent(this, ApkDownloadService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_APP_ID, appId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            this,
            notifIdFor(appId) + 2,
            Intent(this, ApkDownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_APP_ID, appId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val progressText = if (total > 0L) {
            "${FormatUtils.formatBytes(downloaded)} / ${FormatUtils.formatBytes(total)} ($percent%)"
        } else {
            FormatUtils.formatBytes(downloaded)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.notif_downloading_title, appName))
            .setContentText(progressText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, total <= 0L)
            .setContentIntent(openAppIntent)
            .addAction(0, getString(R.string.btn_pause), pauseIntent)
            .addAction(0, getString(R.string.btn_cancel_download), cancelIntent)
            .build()
    }

    private fun showPausedNotification(task: DownloadTaskEntity) {
        val resumeIntent = PendingIntent.getService(
            this,
            notifIdFor(task.appId) + 3,
            Intent(this, ApkDownloadService::class.java).apply {
                action = ACTION_RESUME
                putExtra(EXTRA_APP_ID, task.appId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(getString(R.string.notif_paused_title, task.appName))
            .setContentText(
                getString(
                    R.string.download_bytes_progress,
                    FormatUtils.formatBytes(task.bytesDownloaded),
                    FormatUtils.formatBytes(task.totalBytes)
                )
            )
            .setOngoing(false)
            .setProgress(100, task.progressPercent, false)
            .setContentIntent(createOpenAppPendingIntent(task.appId))
            .addAction(0, getString(R.string.btn_resume), resumeIntent)
            .build()
        notificationManager.notify(notifIdFor(task.appId), notif)
    }

    private fun showCompletedNotification(task: DownloadTaskEntity) {
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(getString(R.string.notif_completed_title, task.appName))
            .setContentText(getString(R.string.notif_completed_body))
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(createOpenAppPendingIntent(task.appId))
            .build()
        notificationManager.notify(notifIdFor(task.appId), notif)
    }

    private fun showFailedNotification(task: DownloadTaskEntity) {
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(getString(R.string.notif_failed_title, task.appName))
            .setContentText(task.errorMessage.ifBlank { getString(R.string.download_status_failed) })
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(createOpenAppPendingIntent(task.appId))
            .build()
        notificationManager.notify(notifIdFor(task.appId), notif)
    }

    private fun createOpenAppPendingIntent(appId: String): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_APP_ID, appId)
        }
        return PendingIntent.getActivity(
            this,
            notifIdFor(appId) + 10,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun parseTotalFromContentRange(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.lastIndexOf('/')
        if (slash == -1 || slash == header.lastIndex) return null
        return header.substring(slash + 1).trim().toLongOrNull()
    }

    private fun notifIdFor(appId: String): Int = 2000 + (abs(appId.hashCode()) % 10000) * 15

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private class PausedByUserException : Exception()
    private class RetryFreshException : Exception()

    companion object {
        const val CHANNEL_ID = "kyrostore_downloads_channel"
        const val ACTION_START = "com.example.action.START_DOWNLOAD"
        const val ACTION_PAUSE = "com.example.action.PAUSE_DOWNLOAD"
        const val ACTION_RESUME = "com.example.action.RESUME_DOWNLOAD"
        const val ACTION_CANCEL = "com.example.action.CANCEL_DOWNLOAD"

        const val EXTRA_APP_ID = "extra_app_id"
        const val EXTRA_APP_NAME = "extra_app_name"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_ICON_URL = "extra_icon_url"
        const val EXTRA_APK_URL = "extra_apk_url"
        const val EXTRA_VERSION_NAME = "extra_version_name"
        const val EXTRA_VERSION_CODE = "extra_version_code"
        const val EXTRA_TOTAL_BYTES = "extra_total_bytes"
        const val EXTRA_OPEN_APP_ID = "extra_open_app_id"

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notif_channel_desc)
                    setShowBadge(true)
                }
                manager.createNotificationChannel(channel)
            }
        }

        fun getApkStorageDir(context: Context): File {
            val externalDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            val baseDir = externalDir ?: context.filesDir
            return File(baseDir, "apks").apply { mkdirs() }
        }
    }
}
