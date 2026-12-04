package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.UploadTaskEntity
import com.example.data.local.UploadTaskType
import com.example.data.model.AgeRating
import com.example.data.model.AppCategory
import com.example.data.model.AppStatus
import com.example.data.model.PublisherProfile
import com.example.data.model.StoreApp
import com.example.data.model.UiState
import com.example.data.repository.PublisherRepository
import com.example.system.ApkInspector
import com.example.system.InspectedApk
import com.example.system.MediaPrepHelper
import com.example.upload.AutoPublishPayload
import com.example.upload.UploadController
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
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

    fun observeFormUploadTask(
        mode: String,
        existingAppId: String,
        taskType: UploadTaskType = UploadTaskType.APK
    ): Flow<UploadTaskEntity?> =
        uploadController.observeLatestForForm(currentUserId, mode, existingAppId, taskType)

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

    fun clearError() {
        _errorMessage.value = null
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

    fun prepareIconAndStartBackgroundUpload(
        context: Context,
        uri: Uri,
        modeName: String,
        existingAppId: String = "",
        appNameHint: String = "",
        packageNameHint: String = "",
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isPreparingImages.value = true
            val res = MediaPrepHelper.prepareIcon(context, uri)
            res.onSuccess { prepared ->
                uploadController.startIconUpload(
                    publisherId = currentUserId,
                    mode = modeName,
                    existingAppId = existingAppId,
                    prepared = prepared,
                    appNameHint = appNameHint,
                    packageNameHint = packageNameHint
                )
                _isPreparingImages.value = false
            }.onFailure { err ->
                _isPreparingImages.value = false
                onError(err.localizedMessage ?: "Unable to read icon image")
            }
        }
    }

    fun startExtractedIconUpload(
        apk: InspectedApk,
        modeName: String,
        existingAppId: String = "",
        appNameHint: String = ""
    ) {
        if (apk.extractedIconPath.isBlank()) return
        val file = java.io.File(apk.extractedIconPath)
        if (!file.exists() || file.length() <= 0L) return
        viewModelScope.launch {
            val prepared = com.example.system.PreparedMedia(
                file = file,
                displayName = file.name,
                sizeBytes = file.length(),
                mimeType = apk.extractedIconMime.ifBlank { "image/webp" }
            )
            uploadController.startIconUpload(
                publisherId = currentUserId,
                mode = modeName,
                existingAppId = existingAppId,
                prepared = prepared,
                appNameHint = appNameHint.ifBlank { apk.appLabel },
                packageNameHint = apk.packageName
            )
        }
    }

    fun prepareScreenshotsAndStartBackgroundUpload(
        context: Context,
        uris: List<Uri>,
        modeName: String,
        existingAppId: String = "",
        existingUrlCount: Int = 0,
        appNameHint: String = "",
        packageNameHint: String = "",
        onError: (String) -> Unit
    ) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isPreparingImages.value = true
            val remainingSlots = (8 - existingUrlCount.coerceAtLeast(0)).coerceAtLeast(0)
            val targets = if (remainingSlots > 0) uris.take(remainingSlots) else uris.take(8)
            val res = MediaPrepHelper.prepareScreenshots(context, targets, maxCount = 8)
            res.onSuccess { preparedList ->
                uploadController.startScreenshotsUpload(
                    publisherId = currentUserId,
                    mode = modeName,
                    existingAppId = existingAppId,
                    preparedList = preparedList,
                    existingUrlCount = existingUrlCount,
                    appNameHint = appNameHint,
                    packageNameHint = packageNameHint
                )
                _isPreparingImages.value = false
            }.onFailure { err ->
                _isPreparingImages.value = false
                onError(err.localizedMessage ?: "Unable to read screenshot images")
            }
        }
    }

    fun pauseUpload(taskId: String) {
        uploadController.pauseUpload(taskId)
    }

    fun resumeUpload(taskId: String, titleHint: String = "") {
        uploadController.resumeUpload(taskId, titleHint)
    }

    fun cancelUpload(taskId: String) {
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
                _isBusy.value = false
                onQueued()
            }.onFailure { err ->
                _isBusy.value = false
                _errorMessage.value = err.localizedMessage ?: "Failed to queue background publish"
            }
        }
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
        status: AppStatus = AppStatus.PUBLISHED,
        linkedUploadTasks: List<UploadTaskEntity> = emptyList(),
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
                minSdk = minSdk,
                status = status
            )
            _isBusy.value = false
            res.onSuccess {
                linkedUploadTasks.forEach { uploadController.dismissTask(it) }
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
        linkedUploadTasks: List<UploadTaskEntity> = emptyList(),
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
                linkedUploadTasks.forEach { uploadController.dismissTask(it) }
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

    // All uploads (APK, Icon, Screenshots) run in ApkUploadService via UploadController
    // and intentionally survive ViewModel clearing.

    private companion object {
        const val TAG = "PublisherVM"
    }
}
