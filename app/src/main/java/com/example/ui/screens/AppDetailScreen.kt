package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.auth.GoogleSignInHelper
import com.example.auth.authStateFlow
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.model.AppReview
import com.example.data.model.AppStatus
import com.example.data.model.StoreApp
import com.example.data.model.UiState
import com.example.data.repository.StoreRepository
import com.example.system.InstalledPackageState
import com.example.system.PackageInstallerHelper
import com.example.ui.components.AppIconImage
import com.example.ui.components.InstallPermissionDialog
import com.example.ui.components.InteractiveStarSelector
import com.example.ui.components.MetadataPill
import com.example.ui.components.NotificationPermissionDialog
import com.example.ui.components.StoreErrorView
import com.example.ui.theme.KyroColors
import com.example.ui.viewmodel.AppDetailViewModel
import com.example.util.FormatUtils
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailScreen(
    viewModel: AppDetailViewModel,
    onBack: () -> Unit,
    onOpenDeveloper: (publisherId: String, developerName: String, publisherUsername: String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appState by viewModel.appState.collectAsStateWithLifecycle()
    val reviewsState by viewModel.reviewsState.collectAsStateWithLifecycle()
    val downloadTask by viewModel.downloadTask.collectAsStateWithLifecycle()
    val reviewSubmitting by viewModel.reviewSubmitting.collectAsStateWithLifecycle()
    val reviewFeedback by viewModel.reviewFeedback.collectAsStateWithLifecycle()

    val currentUser by Firebase.auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

    var showInstallPermDialog by remember { mutableStateOf(false) }
    var showNotifRationale by remember { mutableStateOf(false) }
    var pendingDownloadApp by remember { mutableStateOf<StoreApp?>(null) }
    var installedState by remember { mutableStateOf(InstalledPackageState(false)) }

    val loadedApp = (appState as? UiState.Success)?.data

    fun refreshInstalled() {
        val pkg = loadedApp?.packageName ?: return
        installedState = PackageInstallerHelper.getInstalledState(context, pkg)
    }

    LaunchedEffect(loadedApp?.packageName) {
        refreshInstalled()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshInstalled()
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        pendingDownloadApp?.let { viewModel.startDownload(it) }
        pendingDownloadApp = null
    }

    fun triggerDownload(app: StoreApp) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingDownloadApp = app
                showNotifRationale = true
                return
            }
        }
        viewModel.startDownload(app)
    }

    fun triggerInstall(task: DownloadTaskEntity) {
        if (!PackageInstallerHelper.canRequestPackageInstalls(context)) {
            showInstallPermDialog = true
            return
        }
        PackageInstallerHelper.launchSystemInstaller(context, File(task.filePath))
            .onFailure { err ->
                Toast.makeText(context, err.localizedMessage ?: "Install error", Toast.LENGTH_SHORT).show()
            }
    }

    if (showInstallPermDialog) {
        InstallPermissionDialog(
            onOpenSettings = {
                showInstallPermDialog = false
                PackageInstallerHelper.openUnknownAppSourcesSettings(context)
            },
            onDismiss = { showInstallPermDialog = false }
        )
    }

    if (showNotifRationale) {
        NotificationPermissionDialog(
            onConfirm = {
                showNotifRationale = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onDismiss = {
                showNotifRationale = false
                pendingDownloadApp?.let { viewModel.startDownload(it) }
                pendingDownloadApp = null
            }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = loadedApp?.appName ?: stringResource(R.string.app_name),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("detail_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                },
                actions = {
                    val shareableApp = loadedApp?.takeIf { it.statusEnum() != AppStatus.PRIVATE }
                    if (shareableApp != null) {
                        IconButton(
                            onClick = {
                                val link = StoreRepository.shareLinkFor(shareableApp.id)
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText(shareableApp.appName, link))
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.msg_link_copied),
                                    Toast.LENGTH_SHORT
                                ).show()
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, shareableApp.appName)
                                    putExtra(Intent.EXTRA_TEXT, "${shareableApp.appName}\n$link")
                                }
                                context.startActivity(
                                    Intent.createChooser(sendIntent, context.getString(R.string.action_share_link))
                                )
                            },
                            modifier = Modifier.testTag("detail_share_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = stringResource(R.string.action_share_link)
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        when (val state = appState) {
            is UiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            is UiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center
                ) {
                    StoreErrorView(message = state.message, onRetry = {})
                }
            }
            is UiState.Success -> {
                val app = state.data
                if (app == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.detail_private_or_unavailable),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                } else {
                    val reviews = (reviewsState as? UiState.Success)?.data ?: emptyList()

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        // Header Card
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppIconImage(
                                    iconUrl = app.iconUrl,
                                    appName = app.appName,
                                    size = 84.dp,
                                    cornerRadius = 20.dp
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.appName,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Surface(
                                        onClick = {
                                            onOpenDeveloper(
                                                app.publisherId,
                                                app.developerName,
                                                app.publisherUsername
                                            )
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                        modifier = Modifier
                                            .padding(top = 4.dp)
                                            .minimumInteractiveComponentSize()
                                            .testTag("detail_developer_button")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = "${app.developerName} • @${app.publisherUsername}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                                contentDescription = stringResource(R.string.developer_view_all_hint),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        MetadataPill(text = stringResource(app.categoryEnum().labelRes))
                                        MetadataPill(
                                            text = stringResource(app.ageRatingEnum().labelRes),
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        if (app.statusEnum() != AppStatus.PUBLISHED) {
                                            MetadataPill(
                                                text = stringResource(app.statusEnum().labelRes),
                                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (installedState.isInstalled) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        val hasUpdate = installedState.versionCode < app.versionCode
                                        MetadataPill(
                                            text = if (hasUpdate) {
                                                stringResource(R.string.detail_update_badge, installedState.versionName)
                                            } else {
                                                stringResource(R.string.detail_installed_badge, installedState.versionName)
                                            },
                                            containerColor = if (hasUpdate) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.tertiaryContainer
                                            },
                                            contentColor = if (hasUpdate) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onTertiaryContainer
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        // Stats Row
                        item {
                            Card(
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 14.dp, horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    StatColumn(
                                        value = "${String.format(Locale.US, "%.1f", app.averageRating)} ★",
                                        label = stringResource(R.string.label_reviews_count, app.ratingCount.toInt())
                                    )
                                    StatColumn(
                                        value = FormatUtils.formatBytes(app.apkSizeBytes),
                                        label = stringResource(R.string.detail_size)
                                    )
                                    StatColumn(
                                        value = FormatUtils.formatCompactCount(app.downloadCount),
                                        label = stringResource(R.string.label_downloads_count, "").trim()
                                    )
                                    StatColumn(
                                        value = "v${app.versionName}",
                                        label = stringResource(R.string.detail_version)
                                    )
                                }
                            }
                        }

                        // Real Download / Pause / Resume / Cancel / Install / Open Action Block
                        item {
                            DownloadActionSection(
                                app = app,
                                task = downloadTask,
                                installedState = installedState,
                                onStartDownload = { triggerDownload(app) },
                                onPause = { viewModel.pauseDownload() },
                                onResume = { viewModel.resumeDownload() },
                                onCancel = { viewModel.cancelDownload() },
                                onInstall = { task -> triggerInstall(task) },
                                onOpenApp = {
                                    PackageInstallerHelper.launchInstalledApp(context, app.packageName)
                                }
                            )
                        }

                        // Screenshots
                        if (app.screenshotUrls.isNotEmpty()) {
                            item {
                                Column {
                                    Text(
                                        text = stringResource(R.string.detail_screenshots),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        items(app.screenshotUrls) { url ->
                                            SubcomposeAsyncImage(
                                                model = ImageRequest.Builder(context)
                                                    .data(url)
                                                    .crossfade(true)
                                                    .build(),
                                                contentDescription = app.appName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .width(190.dp)
                                                    .height(330.dp)
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                                    .border(
                                                        1.dp,
                                                        MaterialTheme.colorScheme.outline,
                                                        RoundedCornerShape(16.dp)
                                                    ),
                                                loading = {
                                                    Box(
                                                        modifier = Modifier.fillMaxSize(),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(28.dp),
                                                            strokeWidth = 2.5.dp
                                                        )
                                                    }
                                                },
                                                error = {
                                                    Box(
                                                        modifier = Modifier.fillMaxSize(),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Filled.BrokenImage,
                                                            contentDescription = stringResource(R.string.form_image_load_failed),
                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.size(32.dp)
                                                        )
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // What's New
                        if (app.whatsNew.isNotBlank()) {
                            item {
                                InfoCardSection(
                                    title = stringResource(R.string.detail_whats_new),
                                    body = app.whatsNew
                                )
                            }
                        }

                        // About This App
                        item {
                            InfoCardSection(
                                title = stringResource(R.string.detail_about),
                                body = app.description
                            )
                        }

                        // Technical Metadata Card
                        item {
                            Card(
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    MetaRow(stringResource(R.string.detail_version), "${app.versionName} (${app.versionCode})")
                                    MetaRow(stringResource(R.string.detail_updated), FormatUtils.formatDate(app.updatedAt?.toDate()))
                                    MetaRow(stringResource(R.string.detail_published), FormatUtils.formatDate(app.createdAt?.toDate()))
                                    MetaRow(stringResource(R.string.detail_min_sdk), "Android API ${app.minSdk}+")
                                    MetaRow(stringResource(R.string.detail_package), app.packageName)
                                    MetaRow(stringResource(R.string.label_age_rating), stringResource(app.ageRatingEnum().labelRes))
                                    if (app.apkSha256.isNotBlank()) {
                                        MetaRow(stringResource(R.string.detail_sha256), app.apkSha256.take(16) + "…")
                                    }
                                }
                            }
                        }

                        // Developer Showcase Card (tap to view all apps by this developer)
                        item {
                            Card(
                                onClick = {
                                    onOpenDeveloper(
                                        app.publisherId,
                                        app.developerName,
                                        app.publisherUsername
                                    )
                                },
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surface
                                ),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("detail_developer_card")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Storefront,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${app.developerName} • @${app.publisherUsername}",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = stringResource(R.string.developer_view_all_hint),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        // Ratings & Reviews Summary + Form
                        item {
                            RatingsSummaryAndFormCard(
                                app = app,
                                reviews = reviews,
                                isSignedIn = currentUser != null,
                                existingUserReview = reviews.firstOrNull { it.userId == currentUser?.uid },
                                isSubmitting = reviewSubmitting,
                                feedback = reviewFeedback,
                                onSignInClick = {
                                    val cm = CredentialManager.create(context)
                                    GoogleSignInHelper.onGoogleSignInClicked(
                                        context = context,
                                        credentialManager = cm,
                                        onAuthSuccess = {},
                                        onAuthError = { msg ->
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        },
                                        scope = scope
                                    )
                                },
                                onSubmitReview = { rating, comment ->
                                    viewModel.submitReview(rating, comment, app.versionName) {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.detail_review_saved),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            )
                        }

                        // Real User Reviews List
                        if (reviews.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.detail_no_reviews),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            items(reviews, key = { it.id.ifBlank { it.userId } }) { review ->
                                ReviewCard(review = review)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadActionSection(
    app: StoreApp,
    task: DownloadTaskEntity?,
    installedState: InstalledPackageState,
    onStartDownload: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onInstall: (DownloadTaskEntity) -> Unit,
    onOpenApp: () -> Unit
) {
    val hasNewerStoreVersion = !installedState.isInstalled || installedState.versionCode < app.versionCode
    val taskMatchesCurrentVersion = task != null && task.versionCode == app.versionCode
    val apkFileExists = taskMatchesCurrentVersion &&
        task?.statusEnum() == DownloadStatus.COMPLETED &&
        File(task.filePath).exists()

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (taskMatchesCurrentVersion && task != null &&
                (task.statusEnum() == DownloadStatus.QUEUED ||
                    task.statusEnum() == DownloadStatus.DOWNLOADING ||
                    task.statusEnum() == DownloadStatus.PAUSED)
            ) {
                val status = task.statusEnum()
                Text(
                    text = when (status) {
                        DownloadStatus.QUEUED -> stringResource(R.string.download_status_queued)
                        DownloadStatus.DOWNLOADING -> stringResource(R.string.download_status_downloading, task.progressPercent)
                        DownloadStatus.PAUSED -> stringResource(R.string.download_status_paused, task.progressPercent)
                        else -> ""
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )

                if (status == DownloadStatus.QUEUED || (status == DownloadStatus.DOWNLOADING && task.totalBytes <= 0L)) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { task.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(
                            R.string.download_bytes_progress,
                            FormatUtils.formatBytes(task.bytesDownloaded),
                            FormatUtils.formatBytes(task.totalBytes.coerceAtLeast(app.apkSizeBytes))
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (status == DownloadStatus.DOWNLOADING && task.speedBytesPerSec > 0L) {
                        Text(
                            text = stringResource(
                                R.string.download_speed_eta,
                                FormatUtils.formatBytes(task.speedBytesPerSec),
                                FormatUtils.formatEta(task.etaSeconds)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!task.supportsRange) {
                    Text(
                        text = stringResource(R.string.download_range_unsupported_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (status == DownloadStatus.PAUSED) {
                        Button(
                            onClick = onResume,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("detail_resume_button")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_resume))
                        }
                    } else if (task.supportsRange) {
                        OutlinedButton(
                            onClick = onPause,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("detail_pause_button")
                        ) {
                            Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_pause))
                        }
                    }
                    OutlinedButton(
                        onClick = onCancel,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("detail_cancel_button")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_cancel_download))
                    }
                }
            } else {
                if (taskMatchesCurrentVersion && task?.statusEnum() == DownloadStatus.FAILED) {
                    Text(
                        text = task.errorMessage.ifBlank { stringResource(R.string.download_status_failed) },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (installedState.isInstalled && !hasNewerStoreVersion) {
                        Button(
                            onClick = onOpenApp,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("detail_open_app_button")
                        ) {
                            Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.btn_open_app))
                        }
                    } else if (apkFileExists && task != null) {
                        Button(
                            onClick = { onInstall(task) },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("detail_install_button")
                        ) {
                            Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.btn_install))
                        }
                    } else {
                        Button(
                            onClick = onStartDownload,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("detail_download_button")
                        ) {
                            Icon(
                                imageVector = if (installedState.isInstalled) Icons.Filled.SystemUpdate else Icons.Filled.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (installedState.isInstalled) {
                                    stringResource(R.string.btn_update)
                                } else {
                                    stringResource(R.string.btn_download)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatColumn(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun InfoCardSection(title: String, body: String) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RatingsSummaryAndFormCard(
    app: StoreApp,
    reviews: List<AppReview>,
    isSignedIn: Boolean,
    existingUserReview: AppReview?,
    isSubmitting: Boolean,
    feedback: String?,
    onSignInClick: () -> Unit,
    onSubmitReview: (Int, String) -> Unit
) {
    var selectedRating by remember(existingUserReview?.id) {
        mutableIntStateOf(existingUserReview?.rating?.toInt()?.coerceIn(1, 5) ?: 5)
    }
    var commentText by remember(existingUserReview?.id) {
        mutableStateOf(existingUserReview?.comment ?: "")
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.detail_ratings_reviews),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(96.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "%.1f", app.averageRating),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.label_reviews_count, app.ratingCount.toInt()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val total = reviews.size.coerceAtLeast(1)
                    for (star in 5 downTo 1) {
                        val count = reviews.count { it.rating.toInt() == star }
                        val fraction = if (reviews.isEmpty()) 0f else count.toFloat() / total.toFloat()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "$star",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.width(14.dp)
                            )
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = KyroColors.AmberRating
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

            if (!isSignedIn) {
                Text(
                    text = stringResource(R.string.detail_signin_to_review),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onSignInClick,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("review_signin_button")
                ) {
                    Text(stringResource(R.string.detail_signin_google))
                }
            } else {
                Text(
                    text = if (existingUserReview != null) {
                        stringResource(R.string.detail_edit_review)
                    } else {
                        stringResource(R.string.detail_write_review)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                InteractiveStarSelector(
                    selectedStars = selectedRating,
                    onSelect = { selectedRating = it }
                )
                OutlinedTextField(
                    value = commentText,
                    onValueChange = { commentText = it },
                    placeholder = { Text(stringResource(R.string.detail_review_comment_hint)) },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("review_comment_input")
                )
                if (!feedback.isNullOrBlank()) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Button(
                    onClick = { onSubmitReview(selectedRating, commentText) },
                    enabled = !isSubmitting && commentText.trim().isNotEmpty(),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("submit_review_button")
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(stringResource(R.string.detail_submit_review))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewCard(review: AppReview) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = review.authorName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = FormatUtils.formatDate((review.updatedAt ?: review.createdAt)?.toDate()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                repeat(review.rating.toInt().coerceIn(1, 5)) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = KyroColors.AmberRating,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                MetadataPill(text = "v${review.versionName}")
            }
            Text(
                text = review.comment,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
