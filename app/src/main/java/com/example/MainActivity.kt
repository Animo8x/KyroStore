package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.local.DownloadStatus
import com.example.data.model.StoreApp
import com.example.data.repository.StoreRepository
import com.example.download.ApkDownloadService
import com.example.ui.components.OfflineScreen
import com.example.ui.theme.AppThemeOption
import com.example.upload.ApkUploadService
import com.example.ui.screens.AppDetailScreen
import com.example.ui.screens.DeveloperAppsScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.PublishAppFormScreen
import com.example.ui.screens.PublishFormMode
import com.example.ui.screens.PublisherPortalRoute
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.KyroStoreTheme
import com.example.ui.viewmodel.AppDetailViewModel
import com.example.ui.viewmodel.DownloadsViewModel
import com.example.ui.viewmodel.StoreViewModel

object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "settings"
    const val DETAIL = "detail/{appId}"
    const val DEVELOPER = "developer?publisherId={publisherId}&developerName={developerName}&publisherUsername={publisherUsername}"
    const val PUBLISHER = "publisher"
    const val PUBLISH_FORM = "publish_form/{mode}"

    fun detail(appId: String) = "detail/$appId"
    fun developer(publisherId: String, developerName: String, publisherUsername: String): String =
        "developer?publisherId=${Uri.encode(publisherId)}&developerName=${Uri.encode(developerName)}&publisherUsername=${Uri.encode(publisherUsername)}"
    fun publishForm(mode: PublishFormMode) = "publish_form/${mode.name}"
}

private data class TopLevelTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    private val pendingOpenAppId = mutableStateOf<String?>(null)
    private val pendingOpenPublisher = mutableStateOf(false)
    private val pendingOpenUploadFormMode = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        extractDeepLinks(intent)
        setContent {
            val app = application as KyroStoreApp
            val selectedTheme by app.container.themePreferences.themeOption.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val resolvedDark = selectedTheme.isDark(systemDark)

            LaunchedEffect(resolvedDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (resolvedDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    },
                    navigationBarStyle = if (resolvedDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    }
                )
            }

            KyroStoreTheme(themeOption = selectedTheme, darkTheme = systemDark) {
                KyroStoreRoot(
                    selectedTheme = selectedTheme,
                    onSelectTheme = { option -> app.container.themePreferences.setTheme(option) },
                    deepLinkAppId = pendingOpenAppId.value,
                    onConsumeDeepLink = { pendingOpenAppId.value = null },
                    deepLinkOpenPublisher = pendingOpenPublisher.value,
                    deepLinkUploadFormMode = pendingOpenUploadFormMode.value,
                    onConsumeUploadDeepLink = {
                        pendingOpenPublisher.value = false
                        pendingOpenUploadFormMode.value = null
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractDeepLinks(intent)
    }

    private fun extractDeepLinks(intent: Intent?) {
        val appId = intent?.getStringExtra(ApkDownloadService.EXTRA_OPEN_APP_ID)
            ?.takeIf { it.isNotBlank() }
            ?: StoreRepository.extractAppId(intent?.dataString.orEmpty())
        if (!appId.isNullOrBlank()) {
            pendingOpenAppId.value = appId
        }
        if (intent?.getBooleanExtra(ApkUploadService.EXTRA_OPEN_PUBLISHER, false) == true) {
            pendingOpenPublisher.value = true
        }
        val uploadMode = intent?.getStringExtra(ApkUploadService.EXTRA_OPEN_UPLOAD_FORM_MODE)
        if (!uploadMode.isNullOrBlank()) {
            pendingOpenUploadFormMode.value = uploadMode
        }
    }
}

@Composable
private fun KyroStoreRoot(
    selectedTheme: AppThemeOption,
    onSelectTheme: (AppThemeOption) -> Unit,
    deepLinkAppId: String?,
    onConsumeDeepLink: () -> Unit,
    deepLinkOpenPublisher: Boolean,
    deepLinkUploadFormMode: String?,
    onConsumeUploadDeepLink: () -> Unit
) {
    val storeViewModel: StoreViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as KyroStoreApp
                StoreViewModel(
                    storeRepository = app.container.storeRepository,
                    connectivityObserver = app.container.connectivityObserver,
                    downloadController = app.container.downloadController
                )
            }
        }
    )

    val isOnline by storeViewModel.isOnline.collectAsStateWithLifecycle()
    val downloadsMap by storeViewModel.downloads.collectAsStateWithLifecycle()

    val activeDownloadCount = remember(downloadsMap) {
        downloadsMap.values.count {
            it.statusEnum() == DownloadStatus.DOWNLOADING || it.statusEnum() == DownloadStatus.QUEUED
        }
    }

    if (!isOnline) {
        OfflineScreen(
            onRefreshClick = {
                storeViewModel.refreshConnectivityAndRetry()
            }
        )
        return
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // Holds the target StoreApp temporarily when navigating to Update/Edit form
    var editingStoreApp by remember { mutableStateOf<StoreApp?>(null) }

    LaunchedEffect(deepLinkAppId) {
        if (!deepLinkAppId.isNullOrBlank()) {
            navController.navigate(Routes.detail(deepLinkAppId)) {
                launchSingleTop = true
            }
            onConsumeDeepLink()
        }
    }

    LaunchedEffect(deepLinkOpenPublisher, deepLinkUploadFormMode) {
        if (!deepLinkUploadFormMode.isNullOrBlank()) {
            val mode = PublishFormMode.entries.firstOrNull { it.name == deepLinkUploadFormMode }
                ?: PublishFormMode.PUBLISH_NEW
            navController.navigate(Routes.PUBLISHER) { launchSingleTop = true }
            if (mode == PublishFormMode.PUBLISH_NEW) {
                editingStoreApp = null
                navController.navigate(Routes.publishForm(mode)) { launchSingleTop = true }
            }
            onConsumeUploadDeepLink()
        } else if (deepLinkOpenPublisher) {
            navController.navigate(Routes.PUBLISHER) { launchSingleTop = true }
            onConsumeUploadDeepLink()
        }
    }

    val tabs = remember {
        listOf(
            TopLevelTab(Routes.HOME, R.string.nav_store, Icons.Filled.Storefront, Icons.Outlined.Storefront, "tab_store"),
            TopLevelTab(Routes.SEARCH, R.string.nav_search, Icons.Filled.Search, Icons.Outlined.Search, "tab_search"),
            TopLevelTab(Routes.DOWNLOADS, R.string.nav_downloads, Icons.Filled.Download, Icons.Outlined.Download, "tab_downloads"),
            TopLevelTab(Routes.SETTINGS, R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings, "tab_settings")
        )
    }

    val showTopLevelNav = currentRoute in setOf(Routes.HOME, Routes.SEARCH, Routes.DOWNLOADS, Routes.SETTINGS)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (showTopLevelNav && !useRail) {
                    NavigationBar {
                        tabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    TabIconWithBadge(
                                        tab = tab,
                                        selected = selected,
                                        activeDownloadCount = activeDownloadCount
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showTopLevelNav && useRail) {
                    NavigationRail {
                        tabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    TabIconWithBadge(
                                        tab = tab,
                                        selected = selected,
                                        activeDownloadCount = activeDownloadCount
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = Routes.HOME,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(Routes.HOME) {
                        HomeScreen(
                            storeViewModel = storeViewModel,
                            onOpenSearch = {
                                navController.navigate(Routes.SEARCH) {
                                    popUpTo(Routes.HOME) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            onOpenAppDetail = { appId ->
                                navController.navigate(Routes.detail(appId))
                            },
                            onOpenPublish = {
                                navController.navigate(Routes.PUBLISHER)
                            }
                        )
                    }

                    composable(Routes.SEARCH) {
                        SearchScreen(
                            storeViewModel = storeViewModel,
                            onOpenAppDetail = { appId ->
                                navController.navigate(Routes.detail(appId))
                            }
                        )
                    }

                    composable(Routes.DOWNLOADS) {
                        val downloadsVm: DownloadsViewModel = viewModel(
                            factory = viewModelFactory {
                                initializer {
                                    val app = checkNotNull(this[APPLICATION_KEY]) as KyroStoreApp
                                    DownloadsViewModel(app.container.downloadController)
                                }
                            }
                        )
                        DownloadsScreen(
                            viewModel = downloadsVm,
                            onOpenAppDetail = { appId ->
                                navController.navigate(Routes.detail(appId))
                            }
                        )
                    }

                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            selectedTheme = selectedTheme,
                            onSelectTheme = onSelectTheme,
                            onOpenPublisherPortal = {
                                navController.navigate(Routes.PUBLISHER)
                            }
                        )
                    }

                    composable(
                        route = Routes.DETAIL,
                        arguments = listOf(navArgument("appId") { type = NavType.StringType })
                    ) { entry ->
                        val appId = entry.arguments?.getString("appId").orEmpty()
                        val detailVm: AppDetailViewModel = viewModel(
                            key = "detail_$appId",
                            factory = viewModelFactory {
                                initializer {
                                    val app = checkNotNull(this[APPLICATION_KEY]) as KyroStoreApp
                                    AppDetailViewModel(
                                        appId = appId,
                                        storeRepository = app.container.storeRepository,
                                        downloadController = app.container.downloadController
                                    )
                                }
                            }
                        )
                        AppDetailScreen(
                            viewModel = detailVm,
                            onBack = { navController.popBackStack() },
                            onOpenDeveloper = { pubId, devName, pubUser ->
                                navController.navigate(Routes.developer(pubId, devName, pubUser)) {
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(
                        route = Routes.DEVELOPER,
                        arguments = listOf(
                            navArgument("publisherId") {
                                type = NavType.StringType
                                defaultValue = ""
                            },
                            navArgument("developerName") {
                                type = NavType.StringType
                                defaultValue = ""
                            },
                            navArgument("publisherUsername") {
                                type = NavType.StringType
                                defaultValue = ""
                            }
                        )
                    ) { entry ->
                        val pubId = entry.arguments?.getString("publisherId").orEmpty()
                        val devName = entry.arguments?.getString("developerName").orEmpty()
                        val pubUser = entry.arguments?.getString("publisherUsername").orEmpty()
                        DeveloperAppsScreen(
                            storeViewModel = storeViewModel,
                            publisherId = pubId,
                            developerName = devName,
                            publisherUsername = pubUser,
                            onBack = { navController.popBackStack() },
                            onOpenAppDetail = { targetAppId ->
                                navController.navigate(Routes.detail(targetAppId))
                            }
                        )
                    }

                    composable(Routes.PUBLISHER) {
                        PublisherPortalRoute(
                            onBack = { navController.popBackStack() },
                            onOpenPublishForm = { mode, targetApp ->
                                editingStoreApp = targetApp
                                navController.navigate(Routes.publishForm(mode))
                            },
                            onOpenAppDetail = { appId ->
                                navController.navigate(Routes.detail(appId))
                            }
                        )
                    }

                    composable(
                        route = Routes.PUBLISH_FORM,
                        arguments = listOf(navArgument("mode") { type = NavType.StringType })
                    ) { entry ->
                        val rawMode = entry.arguments?.getString("mode") ?: PublishFormMode.PUBLISH_NEW.name
                        val mode = PublishFormMode.entries.firstOrNull { it.name == rawMode }
                            ?: PublishFormMode.PUBLISH_NEW
                        PublishAppFormScreen(
                            mode = mode,
                            existingApp = editingStoreApp,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIconWithBadge(
    tab: TopLevelTab,
    selected: Boolean,
    activeDownloadCount: Int
) {
    val icon = if (selected) tab.selectedIcon else tab.unselectedIcon
    if (tab.route == Routes.DOWNLOADS && activeDownloadCount > 0) {
        BadgedBox(badge = { Badge { Text("$activeDownloadCount") } }) {
            Icon(icon, contentDescription = stringResource(tab.labelRes))
        }
    } else {
        Icon(icon, contentDescription = stringResource(tab.labelRes))
    }
}
