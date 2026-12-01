package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.DownloadTaskEntity
import com.example.download.DownloadController
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class DownloadsViewModel(
    private val downloadController: DownloadController
) : ViewModel() {

    val downloads: StateFlow<List<DownloadTaskEntity>> =
        downloadController.observeAllDownloads()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = emptyList()
            )

    fun pause(appId: String) = downloadController.pauseDownload(appId)
    fun resume(appId: String) = downloadController.resumeDownload(appId)
    fun cancel(appId: String) = downloadController.cancelDownload(appId)
    fun remove(task: DownloadTaskEntity) = downloadController.removeEntry(task)
}
