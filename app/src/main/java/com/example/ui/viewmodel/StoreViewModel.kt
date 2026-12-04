package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.DownloadTaskEntity
import com.example.data.model.AppCategory
import com.example.data.model.StoreApp
import com.example.data.model.UiState
import com.example.data.repository.StoreRepository
import com.example.download.DownloadController
import com.example.system.ConnectivityObserver
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class StoreViewModel(
    private val storeRepository: StoreRepository,
    private val connectivityObserver: ConnectivityObserver,
    downloadController: DownloadController
) : ViewModel() {

    private val _isOnline = MutableStateFlow(connectivityObserver.isOnlineNow())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val retryTrigger = MutableStateFlow(0)

    private val _selectedCategory = MutableStateFlow<AppCategory?>(null)
    val selectedCategory: StateFlow<AppCategory?> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _directLookupApp = MutableStateFlow<StoreApp?>(null)
    val directLookupApp: StateFlow<StoreApp?> = _directLookupApp.asStateFlow()
    private var directLookupJob: Job? = null

    private val _visibleLimit = MutableStateFlow(PAGE_SIZE)
    val visibleLimit: StateFlow<Int> = _visibleLimit.asStateFlow()

    val downloads: StateFlow<Map<String, DownloadTaskEntity>> =
        downloadController.observeAllDownloads()
            .map { list -> list.associateBy { it.appId } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = emptyMap()
            )

    init {
        viewModelScope.launch {
            connectivityObserver.observeOnlineStatus()
                .catch { /* keep last known state */ }
                .collect { online ->
                    _isOnline.value = online
                }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val appsState: StateFlow<UiState<List<StoreApp>>> =
        retryTrigger.flatMapLatest { _ ->
            if (!_isOnline.value) {
                flowOf(UiState.Loading)
            } else {
                storeRepository.observePublishedApps()
                    .map<List<StoreApp>, UiState<List<StoreApp>>> { apps ->
                        UiState.Success(apps)
                    }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        Log.w(TAG, "Error observing published apps", rootError)
                        emit(UiState.Error(rootError.localizedMessage ?: "Failed to load store apps"))
                    }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    fun refreshConnectivityAndRetry(): Boolean {
        val online = connectivityObserver.isOnlineNow()
        _isOnline.value = online
        if (online) {
            retryTrigger.value += 1
        }
        return online
    }

    fun retryLoad() {
        _isOnline.value = connectivityObserver.isOnlineNow()
        retryTrigger.value += 1
    }

    fun selectCategory(category: AppCategory?) {
        _selectedCategory.value = category
        _visibleLimit.value = PAGE_SIZE
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        directLookupJob?.cancel()
        val candidateId = StoreRepository.extractAppId(query)
        if (candidateId == null) {
            _directLookupApp.value = null
            return
        }
        directLookupJob = viewModelScope.launch {
            delay(250L)
            _directLookupApp.value = storeRepository.findAppByIdOrLink(query)
        }
    }

    fun loadMoreApps() {
        _visibleLimit.value += PAGE_SIZE
    }

    fun filterForSearch(apps: List<StoreApp>, query: String): List<StoreApp> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val terms = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        return apps.filter { app ->
            val haystack = buildString {
                append(app.appName.lowercase()).append(' ')
                append(app.developerName.lowercase()).append(' ')
                append(app.publisherUsername.lowercase()).append(' ')
                append(app.packageName.lowercase()).append(' ')
                append(app.description.lowercase())
            }
            terms.all { term -> haystack.contains(term) }
        }
    }

    fun filterByDeveloper(
        apps: List<StoreApp>,
        publisherId: String,
        developerName: String,
        publisherUsername: String
    ): List<StoreApp> = Companion.filterByDeveloper(
        apps = apps,
        publisherId = publisherId,
        developerName = developerName,
        publisherUsername = publisherUsername
    )

    companion object {
        private const val TAG = "StoreVM"
        const val PAGE_SIZE = 20

        fun filterByDeveloper(
            apps: List<StoreApp>,
            publisherId: String,
            developerName: String,
            publisherUsername: String
        ): List<StoreApp> =
            apps.filter { item ->
                when {
                    publisherId.isNotBlank() && item.publisherId.isNotBlank() ->
                        item.publisherId == publisherId
                    publisherUsername.isNotBlank() ->
                        item.publisherUsername.equals(publisherUsername, ignoreCase = true)
                    else ->
                        item.developerName.equals(developerName, ignoreCase = true)
                }
            }.sortedByDescending { it.updatedAt ?: it.createdAt }
    }
}
