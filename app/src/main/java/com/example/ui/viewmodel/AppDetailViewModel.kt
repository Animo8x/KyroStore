package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.DownloadTaskEntity
import com.example.data.model.AppReview
import com.example.data.model.StoreApp
import com.example.data.model.UiState
import com.example.data.repository.StoreRepository
import com.example.download.DownloadController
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

class AppDetailViewModel(
    private val appId: String,
    private val storeRepository: StoreRepository,
    private val downloadController: DownloadController
) : ViewModel() {

    val appState: StateFlow<UiState<StoreApp?>> =
        storeRepository.observeApp(appId)
            .map<StoreApp?, UiState<StoreApp?>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing app $appId", root)
                emit(UiState.Error(root.localizedMessage ?: "Failed to load app"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    val reviewsState: StateFlow<UiState<List<AppReview>>> =
        storeRepository.observeReviews(appId)
            .map<List<AppReview>, UiState<List<AppReview>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing reviews for $appId", root)
                emit(UiState.Error(root.localizedMessage ?: "Failed to load reviews"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    val downloadTask: StateFlow<DownloadTaskEntity?> =
        downloadController.observeDownload(appId)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = null
            )

    private val _reviewSubmitting = MutableStateFlow(false)
    val reviewSubmitting: StateFlow<Boolean> = _reviewSubmitting.asStateFlow()

    private val _reviewFeedback = MutableStateFlow<String?>(null)
    val reviewFeedback: StateFlow<String?> = _reviewFeedback.asStateFlow()

    fun startDownload(app: StoreApp) = downloadController.startDownload(app)
    fun pauseDownload() = downloadController.pauseDownload(appId)
    fun resumeDownload() = downloadController.resumeDownload(appId)
    fun cancelDownload() = downloadController.cancelDownload(appId)

    fun submitReview(rating: Int, comment: String, versionName: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _reviewSubmitting.value = true
            _reviewFeedback.value = null
            val res = storeRepository.submitReview(appId, rating, comment, versionName)
            _reviewSubmitting.value = false
            res.onSuccess {
                onSuccess()
            }.onFailure { err ->
                _reviewFeedback.value = err.localizedMessage ?: "Failed to submit review"
            }
        }
    }

    fun clearReviewFeedback() {
        _reviewFeedback.value = null
    }

    private companion object {
        const val TAG = "AppDetailVM"
    }
}
