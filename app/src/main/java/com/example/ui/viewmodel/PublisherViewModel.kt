package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.UploadTaskEntity
import com.example.data.model.AgeRating
import com.example.data.model.AppCategory
import com.example.data.model.AppStatus
import com.example.data.model.PublisherProfile
import com.example.data.model.StoreApp
import com.example.data.model.UiState
import com.example.data.repository.PublisherRepository
import com.example.data.repository.StorageUploadException
import com.example.system.ApkInspector
import com.example.system.InspectedApk
import com.example.system.MediaPrepHelper
import com.example.system.PreparedMedia
import com.example.upload.AutoPublishPayload
import com.example.upload.UploadController
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class UploadQueueState(
    val isUploading: Boolean = false,
    val completedCount: Int = 0,
    val totalCount: Int = 0,
    val currentFileLabel: String = "",
    val bytesUploaded: Long = 0L,
    val currentFileTotalBytes: Long = 0L,
    val currentFileProgress: Float = 0f,
    val errorHttpCode: Int? = null,
    val errorDetail: String? = null,
    val lastUploadSucceeded: Boolean = false
) {
    val overallProgress: Float
        get() = if (totalCount <= 0) {
            0f
        } else {
            ((completedCount + currentFileProgress.coerceIn(0f, 1f)) / totalCount.toFloat())
                .coerceIn(0f, 1f)
        }
}

class PublisherViewModel(
    private val currentUserId: String,
    private val publisherRepository: PublisherRepository,
    private val uploadController: UploadController
) : ViewModel() {

    val profileState: StateFlow<UiState<PublisherProfile?>> =
        publisherRepository.observePublisherProfile(currentUserId)
            .map<PublisherProfile?, UiState<PublisherProfile?>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing publisher profile", root)
                emit(UiState.Error(root.localizedMessage ?: "Failed to load publisher profile"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    val myAppsState: StateFlow<UiState<List<StoreApp>>> =
        publisherRepository.observeMyApps(currentUserId)
            .map<List<StoreApp>, UiState<List<StoreApp>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing publisher apps", root)
                emit(UiState.Error(root.localizedMessage ?: "Failed to load your apps"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    val uploadTasksState: StateFlow<List<UploadTaskEntity>> =
        uploadController.observePublisherUploads(currentUserId)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = emptyList()
            )

    fun observeFormUploadTask(mode: String, existingAppId: String): Flow<UploadTaskEntity?> =
        uploadController.observeLatestForForm(currentUserId, mode, existingAppId)

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _isPreparingImages = MutableStateFlow(false)
    private val _isPreparingApk = MutableStateFlow(false)
    val isPreparingMedia: StateFlow<Boolean> =
        combine(_isPreparingImages, _isPreparingApk) { images, apk -> images || apk }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = false
            )

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _pendingIcon = MutableStateFlow<PreparedMedia?>(null)
    val pendingIcon: StateFlow<PreparedMedia?> = _pendingIcon.asStateFlow()

    private val _pendingScreenshots = MutableStateFlow<List<PreparedMedia>>(emptyList())
    val pendingScreenshots: StateFlow<List<PreparedMedia>> = _pendingScreenshots.asStateFlow()

    private val _imageUploadState = MutableStateFlow(UploadQueueState())
    val imageUploadState: StateFlow<UploadQueueState> = _imageUploadState.asStateFlow()

    private val _uploadedIconUrl = MutableStateFlow<String?>(null)
    val uploadedIconUrl: StateFlow<String?> = _uploadedIconUrl.asStateFlow()

    private val _uploadedScreenshotUrls = MutableStateFlow<List<String>>(emptyList())
    val uploadedScreenshotUrls: StateFlow<List<String>> = _uploadedScreenshotUrls.asStateFlow()

    private var imageUploadJob: Job? = null

    @Volatile
    private var latestPackageHint: String = ""

    fun clearError() {
        _errorMessage.value = null
    }

    fun clearImageUploadError() {
        _imageUploadState.value = _imageUploadState.value.copy(
            errorHttpCode = null,
            errorDetail = null,
            lastUploadSucceeded = false
        )
    }

    fun consumeUploadedIconUrl() {
        _uploadedIconUrl.value = null
    }

    fun consumeUploadedScreenshotUrls() {
        _uploadedScreenshotUrls.value = emptyList()
    }

    fun clearPendingIcon() {
        _pendingIcon.value?.let { runCatching { it.file.delete() } }
        _pendingIcon.value = null
        if (_pendingScreenshots.value.isEmpty() && _imageUploadState.value.isUploading) {
            imageUploadJob?.cancel()
            imageUploadJob = null
            _imageUploadState.value = UploadQueueState()
        }
    }

    fun removePendingScreenshot(index: Int) {
        val current = _pendingScreenshots.value.toMutableList()
        if (index in current.indices) {
            val removed = current.removeAt(index)
            runCatching { removed.file.delete() }
            _pendingScreenshots.value = current
        }
    }

    fun registerPublisher(
        username: String,
        displayName: String,
        bio: String,
        onUsernameTaken: () -> Unit,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = publisherRepository.createPublisherProfile(username, displayName, bio)
            _isBusy.value = false
            res.onSuccess { onSuccess() }
                .onFailure { err ->
                    if (err.message == "USERNAME_TAKEN") {
                        onUsernameTaken()
                    } else {
                        _errorMessage.value = err.localizedMessage ?: "Failed to register publisher"
                    }
                }
        }
    }

    fun inspectApkAndStartBackgroundUpload(
        context: Context,
        uri: Uri,
        modeName: String,
        existingAppForUpdate: StoreApp? = null,
        appNameHint: String = "",
        onInvalid: (String) -> Unit,
        onInspected: (InspectedApk) -> Unit
    ) {
        viewModelScope.launch {
            _isPreparingApk.value = true
            val displayName = MediaPrepHelper.queryDisplayName(context, uri)
            val res = ApkInspector.inspectUri(context, uri, displayName)
            res.onSuccess { apk ->
                if (existingAppForUpdate != null) {
                    if (apk.packageName != existingAppForUpdate.packageName) {
                        runCatching { java.io.File(apk.cachedFilePath).delete() }
                        _isPreparingApk.value = false
                        onInvalid("PACKAGE_MISMATCH:${existingAppForUpdate.packageName}")
                        return@onSuccess
                    }
                    if (apk.versionCode <= existingAppForUpdate.versionCode) {
                        runCatching { java.io.File(apk.cachedFilePath).delete() }
                        _isPreparingApk.value = false
                        onInvalid("VERSION_TOO_LOW:${apk.versionCode}:${existingAppForUpdate.versionCode}")
                        return@onSuccess
                    }
                }
                latestPackageHint = apk.packageName
                uploadController.startApkUpload(
                    publisherId = currentUserId,
                    mode = modeName,
                    existingAppId = existingAppForUpdate?.id.orEmpty(),
                    apk = apk,
                    appNameHint = appNameHint
                )
                _isPreparingApk.value = false
                onInspected(apk)
            }.onFailure { err ->
                _isPreparingApk.value = false
                onInvalid(err.localizedMessage ?: "Invalid APK")
            }
        }
    }

    fun pauseApkUpload(taskId: String) {
        uploadController.pauseUpload(taskId)
    }

    fun resumeApkUpload(taskId: String, titleHint: String = "") {
        uploadController.resumeUpload(taskId, titleHint)
    }

    fun cancelApkUpload(taskId: String) {
        uploadController.cancelUpload(taskId)
    }

    fun dismissUploadTask(task: UploadTaskEntity) {
        uploadController.dismissTask(task)
    }

    fun queueBackgroundAutoPublish(
        taskId: String,
        payload: AutoPublishPayload,
        onQueued: () -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            runCatching {
                uploadController.queueAutoPublish(taskId, payload)
            }.onSuccess {
                imageUploadJob?.cancel()
                imageUploadJob = null
                _pendingIcon.value?.let { runCatching { it.file.delete() } }
                _pendingIcon.value = null
                _pendingScreenshots.value.forEach { runCatching { it.file.delete() } }
                _pendingScreenshots.value = emptyList()
                _isBusy.value = false
                onQueued()
            }.onFailure { err ->
                _isBusy.value = false
                _errorMessage.value = err.localizedMessage ?: "Failed to queue background publish"
            }
        }
    }

    fun prepareIconUri(
        context: Context,
        uri: Uri,
        packageNameHint: String = "",
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isPreparingImages.value = true
            _imageUploadState.value = _imageUploadState.value.copy(
                errorHttpCode = null,
                errorDetail = null,
                lastUploadSucceeded = false
            )
            val res = MediaPrepHelper.prepareIcon(context, uri)
            _isPreparingImages.value = false
            res.onSuccess { prepared ->
                _pendingIcon.value?.let { old -> runCatching { old.file.delete() } }
                _pendingIcon.value = prepared
                if (packageNameHint.isNotBlank()) latestPackageHint = packageNameHint
                ensureImageUploadWorkerRunning()
            }.onFailure { err ->
                onError(err.localizedMessage ?: "Unable to read icon image")
            }
        }
    }

    fun prepareScreenshotUris(
        context: Context,
        uris: List<Uri>,
        packageNameHint: String = "",
        onError: (String) -> Unit
    ) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isPreparingImages.value = true
            _imageUploadState.value = _imageUploadState.value.copy(
                errorHttpCode = null,
                errorDetail = null,
                lastUploadSucceeded = false
            )
            val remainingSlots = (8 - _pendingScreenshots.value.size).coerceAtLeast(0)
            val targets = if (remainingSlots == 0) uris.take(8) else uris.take(remainingSlots)
            val res = MediaPrepHelper.prepareScreenshots(context, targets, maxCount = 8)
            _isPreparingImages.value = false
            res.onSuccess { preparedList ->
                if (remainingSlots == 0) {
                    _pendingScreenshots.value.forEach { runCatching { it.file.delete() } }
                    _pendingScreenshots.value = preparedList
                } else {
                    _pendingScreenshots.value = (_pendingScreenshots.value + preparedList).take(8)
                }
                if (packageNameHint.isNotBlank()) latestPackageHint = packageNameHint
                ensureImageUploadWorkerRunning()
            }.onFailure { err ->
                onError(err.localizedMessage ?: "Unable to read screenshot images")
            }
        }
    }

    fun uploadPendingImages(packageName: String = "") {
        if (packageName.isNotBlank()) latestPackageHint = packageName
        clearImageUploadError()
        ensureImageUploadWorkerRunning()
    }

    private fun countPendingImages(): Int {
        val hasIcon = _pendingIcon.value != null
        val screenCount = _pendingScreenshots.value.size
        return (if (hasIcon) 1 else 0) + screenCount
    }

    private fun ensureImageUploadWorkerRunning() {
        if (imageUploadJob?.isActive == true) return
        if (countPendingImages() == 0) return

        imageUploadJob = viewModelScope.launch {
            val stamp = System.currentTimeMillis()
            var completed = 0
            var screenshotIdx = 0

            while (true) {
                val safePkg = latestPackageHint.trim().ifBlank { "app_$stamp" }
                val totalNow = completed + countPendingImages()

                val icon = _pendingIcon.value
                if (icon != null) {
                    _imageUploadState.value = UploadQueueState(
                        isUploading = true,
                        completedCount = completed,
                        totalCount = totalNow,
                        currentFileLabel = icon.displayName,
                        bytesUploaded = 0L,
                        currentFileTotalBytes = icon.sizeBytes,
                        currentFileProgress = 0f
                    )
                    val res = publisherRepository.uploadFileToFirebaseStorage(
                        file = icon.file,
                        objectPath = "publishers/$currentUserId/$safePkg/icon_${stamp}_$completed.png",
                        mimeType = icon.mimeType,
                        onProgress = { sent, total ->
                            updateImageFileProgress(sent, total)
                        }
                    )
                    val url = res.getOrElse { err ->
                        publishImageUploadFailure(err, completed, totalNow)
                        return@launch
                    }
                    _uploadedIconUrl.value = url
                    if (_pendingIcon.value?.file?.absolutePath == icon.file.absolutePath) {
                        _pendingIcon.value = null
                    }
                    runCatching { icon.file.delete() }
                    completed++
                    continue
                }

                val screen = _pendingScreenshots.value.firstOrNull()
                if (screen != null) {
                    _imageUploadState.value = UploadQueueState(
                        isUploading = true,
                        completedCount = completed,
                        totalCount = totalNow,
                        currentFileLabel = screen.displayName,
                        bytesUploaded = 0L,
                        currentFileTotalBytes = screen.sizeBytes,
                        currentFileProgress = 0f
                    )
                    val currentIdx = screenshotIdx++
                    val res = publisherRepository.uploadFileToFirebaseStorage(
                        file = screen.file,
                        objectPath = "publishers/$currentUserId/$safePkg/screen_${currentIdx}_$stamp.jpg",
                        mimeType = screen.mimeType,
                        onProgress = { sent, total ->
                            updateImageFileProgress(sent, total)
                        }
                    )
                    val url = res.getOrElse { err ->
                        publishImageUploadFailure(err, completed, totalNow)
                        return@launch
                    }
                    val updatedUrls = _uploadedScreenshotUrls.value.toMutableList()
                    if (!updatedUrls.contains(url)) updatedUrls.add(url)
                    _uploadedScreenshotUrls.value = updatedUrls

                    val remaining = _pendingScreenshots.value.toMutableList()
                    remaining.removeAll { it.file.absolutePath == screen.file.absolutePath }
                    runCatching { screen.file.delete() }
                    _pendingScreenshots.value = remaining
                    completed++
                    continue
                }

                break
            }

            _imageUploadState.value = UploadQueueState(
                isUploading = false,
                completedCount = completed,
                totalCount = completed,
                currentFileLabel = "",
                bytesUploaded = 0L,
                currentFileTotalBytes = 0L,
                currentFileProgress = 1f,
                lastUploadSucceeded = completed > 0
            )
        }
    }

    private fun updateImageFileProgress(sent: Long, total: Long) {
        val current = _imageUploadState.value
        if (!current.isUploading) return
        val safeTotal = total.coerceAtLeast(current.currentFileTotalBytes).coerceAtLeast(1L)
        val fraction = (sent.toFloat() / safeTotal.toFloat()).coerceIn(0f, 1f)
        _imageUploadState.value = current.copy(
            bytesUploaded = sent.coerceAtMost(safeTotal),
            currentFileTotalBytes = safeTotal,
            currentFileProgress = fraction
        )
    }

    private fun publishImageUploadFailure(err: Throwable, completed: Int, total: Int) {
        if (err is CancellationException) throw err
        val storageEx = err as? StorageUploadException
        _imageUploadState.value = UploadQueueState(
            isUploading = false,
            completedCount = completed,
            totalCount = total,
            currentFileLabel = "",
            bytesUploaded = 0L,
            currentFileTotalBytes = 0L,
            currentFileProgress = 0f,
            errorHttpCode = storageEx?.httpCode,
            errorDetail = storageEx?.message ?: err.localizedMessage ?: "Image upload failed",
            lastUploadSucceeded = false
        )
    }

    fun publishNewApp(
        publisherUsername: String,
        appName: String,
        developerName: String,
        packageName: String,
        description: String,
        whatsNew: String,
        category: AppCategory,
        ageRating: AgeRating,
        iconUrl: String,
        screenshotUrls: List<String>,
        apkUrl: String,
        apkSizeBytes: Long,
        apkSha256: String,
        versionName: String,
        versionCode: Long,
        minSdk: Long,
        linkedUploadTask: UploadTaskEntity? = null,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = publisherRepository.publishNewApp(
                publisherUsername = publisherUsername,
                appName = appName,
                developerName = developerName,
                packageName = packageName,
                description = description,
                whatsNew = whatsNew,
                category = category,
                ageRating = ageRating,
                iconUrl = iconUrl,
                screenshotUrls = screenshotUrls,
                apkUrl = apkUrl,
                apkSizeBytes = apkSizeBytes,
                apkSha256 = apkSha256,
                versionName = versionName,
                versionCode = versionCode,
                minSdk = minSdk
            )
            _isBusy.value = false
            res.onSuccess {
                linkedUploadTask?.let { uploadController.dismissTask(it) }
                onSuccess()
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Failed to publish app"
            }
        }
    }

    fun updateApp(
        existingApp: StoreApp,
        appName: String,
        developerName: String,
        description: String,
        whatsNew: String,
        category: AppCategory,
        ageRating: AgeRating,
        iconUrl: String,
        screenshotUrls: List<String>,
        apkUrl: String,
        apkSizeBytes: Long,
        apkSha256: String,
        versionName: String,
        versionCode: Long,
        minSdk: Long,
        status: AppStatus,
        linkedUploadTask: UploadTaskEntity? = null,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = publisherRepository.updateAppInfoOrVersion(
                existingApp = existingApp,
                appName = appName,
                developerName = developerName,
                description = description,
                whatsNew = whatsNew,
                category = category,
                ageRating = ageRating,
                iconUrl = iconUrl,
                screenshotUrls = screenshotUrls,
                apkUrl = apkUrl,
                apkSizeBytes = apkSizeBytes,
                apkSha256 = apkSha256,
                versionName = versionName,
                versionCode = versionCode,
                minSdk = minSdk,
                status = status
            )
            _isBusy.value = false
            res.onSuccess {
                linkedUploadTask?.let { uploadController.dismissTask(it) }
                onSuccess()
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Failed to update app"
            }
        }
    }

    fun deleteApp(app: StoreApp, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = publisherRepository.deleteApp(app)
            _isBusy.value = false
            res.onSuccess { onSuccess() }
                .onFailure { err ->
                    _errorMessage.value = err.localizedMessage ?: "Failed to delete app"
                }
        }
    }

    override fun onCleared() {
        imageUploadJob?.cancel()
        clearPendingIcon()
        _pendingScreenshots.value.forEach { runCatching { it.file.delete() } }
        // Note: Background APK uploads run in ApkUploadService via UploadController and intentionally survive ViewModel clearing.
        super.onCleared()
    }

    private companion object {
        const val TAG = "PublisherVM"
    }
}
