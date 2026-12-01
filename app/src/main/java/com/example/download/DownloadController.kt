package com.example.download

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.data.local.DownloadDao
import com.example.data.local.DownloadTaskEntity
import com.example.data.model.StoreApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.io.File

class DownloadController(
    private val context: Context,
    private val downloadDao: DownloadDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun observeAllDownloads(): Flow<List<DownloadTaskEntity>> = downloadDao.observeAll()

    fun observeDownload(appId: String): Flow<DownloadTaskEntity?> = downloadDao.observeById(appId)

    fun startDownload(app: StoreApp) {
        val intent = Intent(context, ApkDownloadService::class.java).apply {
            action = ApkDownloadService.ACTION_START
            putExtra(ApkDownloadService.EXTRA_APP_ID, app.id)
            putExtra(ApkDownloadService.EXTRA_APP_NAME, app.appName)
            putExtra(ApkDownloadService.EXTRA_PACKAGE_NAME, app.packageName)
            putExtra(ApkDownloadService.EXTRA_ICON_URL, app.iconUrl)
            putExtra(ApkDownloadService.EXTRA_APK_URL, app.apkUrl)
            putExtra(ApkDownloadService.EXTRA_VERSION_NAME, app.versionName)
            putExtra(ApkDownloadService.EXTRA_VERSION_CODE, app.versionCode)
            putExtra(ApkDownloadService.EXTRA_TOTAL_BYTES, app.apkSizeBytes)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun resumeDownload(appId: String) {
        val intent = Intent(context, ApkDownloadService::class.java).apply {
            action = ApkDownloadService.ACTION_RESUME
            putExtra(ApkDownloadService.EXTRA_APP_ID, appId)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun pauseDownload(appId: String) {
        val intent = Intent(context, ApkDownloadService::class.java).apply {
            action = ApkDownloadService.ACTION_PAUSE
            putExtra(ApkDownloadService.EXTRA_APP_ID, appId)
        }
        context.startService(intent)
    }

    fun cancelDownload(appId: String) {
        val intent = Intent(context, ApkDownloadService::class.java).apply {
            action = ApkDownloadService.ACTION_CANCEL
            putExtra(ApkDownloadService.EXTRA_APP_ID, appId)
        }
        context.startService(intent)
    }

    fun removeEntry(task: DownloadTaskEntity) {
        scope.launch {
            File(task.filePath).delete()
            File("${task.filePath}.part").delete()
            downloadDao.deleteById(task.appId)
        }
    }
}
