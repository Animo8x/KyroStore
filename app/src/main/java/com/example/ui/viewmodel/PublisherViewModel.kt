package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.AgeRating
import com.example.data.model.AppCategory
import com.example.data.model.AppStatus
import com.example.data.model.PublisherProfile
import com.example.data.model.StoreApp
import com.example.data.model.UiState
import com.example.data.repository.PublisherRepository
import com.example.system.ApkInspector
import com.example.system.InspectedApk
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PublisherViewModel(
    private val currentUserId: String,
    private val publisherRepository: PublisherRepository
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

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _inspectedApk = MutableStateFlow<InspectedApk?>(null)
    val inspectedApk: StateFlow<InspectedApk?> = _inspectedApk.asStateFlow()

    fun clearError() {
        _errorMessage.value = null
    }

    fun clearInspectedApk() {
        _inspectedApk.value = null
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

    fun inspectApkUri(
        context: Context,
        uri: Uri,
        displayName: String?,
        existingAppForUpdate: StoreApp? = null,
        onInvalid: (String) -> Unit,
        onInspected: (InspectedApk) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = ApkInspector.inspectUri(context, uri, displayName)
            _isBusy.value = false
            res.onSuccess { apk ->
                if (existingAppForUpdate != null) {
                    if (apk.packageName != existingAppForUpdate.packageName) {
                        onInvalid("PACKAGE_MISMATCH:${existingAppForUpdate.packageName}")
                        return@onSuccess
                    }
                    if (apk.versionCode <= existingAppForUpdate.versionCode) {
                        onInvalid("VERSION_TOO_LOW:${apk.versionCode}:${existingAppForUpdate.versionCode}")
                        return@onSuccess
                    }
                }
                _inspectedApk.value = apk
                onInspected(apk)
            }.onFailure { err ->
                onInvalid(err.localizedMessage ?: "Invalid APK")
            }
        }
    }

    fun uploadFileToStorage(
        uri: Uri,
        objectPath: String,
        mimeType: String,
        onSuccess: (String) -> Unit,
        onFailure: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = publisherRepository.uploadUriToFirebaseStorage(uri, objectPath, mimeType)
            _isBusy.value = false
            res.onSuccess { url -> onSuccess(url) }
                .onFailure { err -> onFailure(err.localizedMessage ?: "Upload failed") }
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
            res.onSuccess { onSuccess() }
                .onFailure { err ->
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
            res.onSuccess { onSuccess() }
                .onFailure { err ->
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

    private companion object {
        const val TAG = "PublisherVM"
    }
}
