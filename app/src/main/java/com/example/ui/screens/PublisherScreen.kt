package com.example.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.KyroStoreApp
import com.example.R
import com.example.auth.GoogleSignInHelper
import com.example.auth.authStateFlow
import com.example.data.local.UploadStatus
import com.example.data.local.UploadTaskEntity
import com.example.data.local.UploadTaskType
import com.example.data.model.AppStatus
import com.example.data.model.PublisherProfile
import com.example.data.model.StoreApp
import com.example.data.model.UiState
import com.example.ui.components.AppIconImage
import com.example.ui.components.MetadataPill
import com.example.ui.components.StoreErrorView
import com.example.ui.viewmodel.PublisherViewModel
import com.example.util.FormatUtils
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

enum class PublishFormMode {
    PUBLISH_NEW,
    UPDATE_VERSION,
    EDIT_INFO
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PublisherPortalRoute(
    onBack: () -> Unit,
    onOpenPublishForm: (PublishFormMode, StoreApp?) -> Unit,
    onOpenAppDetail: (String) -> Unit
) {
    BackHandler(onBack = onBack)

    val currentUser by Firebase.auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

    val user = currentUser
    if (user == null) {
        PublisherSignInScreen(onBack = onBack)
    } else {
        key(user.uid) {
            val viewModel: PublisherViewModel = viewModel(
                key = user.uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) as KyroStoreApp
                        PublisherViewModel(
                            currentUserId = user.uid,
                            publisherRepository = app.container.publisherRepository,
                            uploadController = app.container.uploadController
                        )
                    }
                }
            )
            PublisherAuthenticatedContent(
                viewModel = viewModel,
                defaultDisplayName = user.displayName ?: "",
                onBack = onBack,
                onOpenPublishForm = onOpenPublishForm,
                onOpenAppDetail = onOpenAppDetail
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PublisherSignInScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pub_auth_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("pub_auth_back")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = stringResource(R.string.pub_auth_title),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(R.string.pub_auth_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    if (!errorMsg.isNullOrBlank()) {
                        Text(
                            text = errorMsg!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                    }
                    Button(
                        onClick = {
                            isLoading = true
                            errorMsg = null
                            GoogleSignInHelper.onGoogleSignInClicked(
                                context = context,
                                credentialManager = credentialManager,
                                onAuthSuccess = { isLoading = false },
                                onAuthError = { msg ->
                                    isLoading = false
                                    errorMsg = msg
                                },
                                scope = scope,
                                onAuthCancelled = { isLoading = false }
                            )
                        },
                        enabled = !isLoading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("publisher_google_signin_button")
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Text(stringResource(R.string.pub_auth_btn_google))
                        }
                    }
                    Text(
                        text = stringResource(R.string.pub_auth_security_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PublisherAuthenticatedContent(
    viewModel: PublisherViewModel,
    defaultDisplayName: String,
    onBack: () -> Unit,
    onOpenPublishForm: (PublishFormMode, StoreApp?) -> Unit,
    onOpenAppDetail: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val myAppsState by viewModel.myAppsState.collectAsStateWithLifecycle()
    val uploadTasks by viewModel.uploadTasksState.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val errorMsg by viewModel.errorMessage.collectAsStateWithLifecycle()

    var pendingDeleteApp by remember { mutableStateOf<StoreApp?>(null) }

    pendingDeleteApp?.let { targetApp ->
        AlertDialog(
            onDismissRequest = { pendingDeleteApp = null },
            title = { Text(stringResource(R.string.pub_delete_confirm_title)) },
            text = { Text(stringResource(R.string.pub_delete_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteApp = null
                        viewModel.deleteApp(targetApp) {
                            Toast.makeText(context, targetApp.appName, Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_app_button")
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteApp = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pub_dashboard_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("pub_dashboard_back")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            GoogleSignInHelper.signOut(credentialManager, scope) {
                                onBack()
                            }
                        },
                        modifier = Modifier.testTag("publisher_sign_out_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = stringResource(R.string.pub_sign_out)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        when (val pState = profileState) {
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
                    StoreErrorView(message = pState.message, onRetry = {})
                }
            }
            is UiState.Success -> {
                val profile = pState.data
                if (profile == null) {
                    CreatePublisherProfileView(
                        defaultDisplayName = defaultDisplayName,
                        isBusy = isBusy,
                        errorMsg = errorMsg,
                        onSubmit = { username, displayName, bio, onTaken ->
                            viewModel.registerPublisher(
                                username = username,
                                displayName = displayName,
                                bio = bio,
                                onUsernameTaken = onTaken,
                                onSuccess = {}
                            )
                        },
                        modifier = Modifier.padding(innerPadding)
                    )
                } else {
                    val publishedAppsList = (myAppsState as? UiState.Success)?.data.orEmpty()
                    PublisherDashboardList(
                        profile = profile,
                        myAppsState = myAppsState,
                        uploadTasks = uploadTasks,
                        onPublishNew = { onOpenPublishForm(PublishFormMode.PUBLISH_NEW, null) },
                        onUpdateVersion = { app -> onOpenPublishForm(PublishFormMode.UPDATE_VERSION, app) },
                        onEditInfo = { app -> onOpenPublishForm(PublishFormMode.EDIT_INFO, app) },
                        onDeleteRequest = { app -> pendingDeleteApp = app },
                        onOpenAppDetail = onOpenAppDetail,
                        onPauseUpload = { taskId -> viewModel.pauseUpload(taskId) },
                        onResumeUpload = { task -> viewModel.resumeUpload(task.taskId, task.displayTitle) },
                        onCancelUpload = { taskId -> viewModel.cancelUpload(taskId) },
                        onDismissUpload = { task -> viewModel.dismissUploadTask(task) },
                        onContinueUploadForm = { task ->
                            val targetMode = PublishFormMode.entries.firstOrNull { it.name == task.mode }
                                ?: PublishFormMode.PUBLISH_NEW
                            val targetExisting = if (task.existingAppId.isNotBlank()) {
                                publishedAppsList.firstOrNull { it.id == task.existingAppId }
                            } else {
                                null
                            }
                            onOpenPublishForm(targetMode, targetExisting)
                        },
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}

@Composable
private fun CreatePublisherProfileView(
    defaultDisplayName: String,
    isBusy: Boolean,
    errorMsg: String?,
    onSubmit: (String, String, String, onTaken: () -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf(defaultDisplayName) }
    var bio by remember { mutableStateOf("") }
    var localValidationError by remember { mutableStateOf<String?>(null) }

    val invalidUsernameMsg = stringResource(R.string.pub_username_invalid)
    val takenUsernameMsg = stringResource(R.string.pub_username_taken)
    val usernameRegex = remember { Regex("^[a-zA-Z0-9_.]{3,30}$") }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.pub_register_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.pub_register_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            OutlinedTextField(
                value = username,
                onValueChange = {
                    username = it
                    localValidationError = null
                },
                label = { Text(stringResource(R.string.pub_username_label)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pub_username_input")
            )
        }

        item {
            OutlinedTextField(
                value = displayName,
                onValueChange = {
                    displayName = it
                    localValidationError = null
                },
                label = { Text(stringResource(R.string.pub_display_name_label)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pub_display_name_input")
            )
        }

        item {
            OutlinedTextField(
                value = bio,
                onValueChange = { bio = it },
                label = { Text(stringResource(R.string.pub_bio_label)) },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pub_bio_input")
            )
        }

        val combinedError = localValidationError ?: errorMsg
        if (!combinedError.isNullOrBlank()) {
            item {
                Text(
                    text = combinedError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        item {
            Button(
                onClick = {
                    val trimmedUser = username.trim()
                    if (!usernameRegex.matches(trimmedUser)) {
                        localValidationError = invalidUsernameMsg
                        return@Button
                    }
                    if (displayName.trim().length < 2) {
                        localValidationError = invalidUsernameMsg
                        return@Button
                    }
                    onSubmit(trimmedUser, displayName.trim(), bio.trim()) {
                        localValidationError = takenUsernameMsg
                    }
                },
                enabled = !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("pub_register_ok_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text(stringResource(R.string.action_ok))
                }
            }
        }
    }
}

@Composable
private fun PublisherDashboardList(
    profile: PublisherProfile,
    myAppsState: UiState<List<StoreApp>>,
    uploadTasks: List<UploadTaskEntity>,
    onPublishNew: () -> Unit,
    onUpdateVersion: (StoreApp) -> Unit,
    onEditInfo: (StoreApp) -> Unit,
    onDeleteRequest: (StoreApp) -> Unit,
    onOpenAppDetail: (String) -> Unit,
    onPauseUpload: (String) -> Unit,
    onResumeUpload: (UploadTaskEntity) -> Unit,
    onCancelUpload: (String) -> Unit,
    onDismissUpload: (UploadTaskEntity) -> Unit,
    onContinueUploadForm: (UploadTaskEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = profile.displayName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "@${profile.username}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (profile.bio.isNotBlank()) {
                        Text(
                            text = profile.bio,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = onPublishNew,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("pub_publish_new_app_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.pub_btn_publish_new))
                    }
                }
            }
        }

        if (uploadTasks.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.pub_section_bg_uploads),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            items(uploadTasks, key = { "upload_${it.taskId}" }) { task ->
                BackgroundUploadTaskCard(
                    task = task,
                    onPause = { onPauseUpload(task.taskId) },
                    onResume = { onResumeUpload(task) },
                    onCancel = { onCancelUpload(task.taskId) },
                    onDismiss = { onDismissUpload(task) },
                    onContinueForm = { onContinueUploadForm(task) },
                    onOpenPublishedApp = { appId -> onOpenAppDetail(appId) }
                )
            }
        }

        item {
            Text(
                text = stringResource(R.string.pub_section_my_apps),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        }

        when (myAppsState) {
            is UiState.Loading -> {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
            is UiState.Error -> {
                item {
                    StoreErrorView(message = myAppsState.message, onRetry = {})
                }
            }
            is UiState.Success -> {
                val apps = myAppsState.data
                if (apps.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.pub_my_apps_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(apps, key = { it.id }) { app ->
                        MyPublishedAppCard(
                            app = app,
                            onOpen = { onOpenAppDetail(app.id) },
                            onUpdateVersion = { onUpdateVersion(app) },
                            onEditInfo = { onEditInfo(app) },
                            onDelete = { onDeleteRequest(app) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MyPublishedAppCard(
    app: StoreApp,
    onOpen: () -> Unit,
    onUpdateVersion: () -> Unit,
    onEditInfo: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        onClick = onOpen,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("my_app_card_${app.id}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIconImage(
                    iconUrl = app.iconUrl,
                    appName = app.appName,
                    size = 56.dp,
                    cornerRadius = 14.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.appName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "v${app.versionName} (${app.versionCode}) • ${FormatUtils.formatDate(app.updatedAt?.toDate())}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val appStatus = app.statusEnum()
                        MetadataPill(
                            text = stringResource(appStatus.labelRes),
                            containerColor = when (appStatus) {
                                AppStatus.PUBLISHED -> MaterialTheme.colorScheme.tertiaryContainer
                                AppStatus.UNLISTED -> MaterialTheme.colorScheme.secondaryContainer
                                AppStatus.PRIVATE -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            contentColor = when (appStatus) {
                                AppStatus.PUBLISHED -> MaterialTheme.colorScheme.onTertiaryContainer
                                AppStatus.UNLISTED -> MaterialTheme.colorScheme.onSecondaryContainer
                                AppStatus.PRIVATE -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        MetadataPill(
                            text = stringResource(
                                R.string.label_downloads_count,
                                FormatUtils.formatCompactCount(app.downloadCount)
                            )
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onUpdateVersion,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("my_app_update_${app.id}")
                ) {
                    Icon(Icons.Filled.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.pub_action_update_version),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onEditInfo,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("my_app_edit_${app.id}")
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.pub_action_edit_info),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (app.statusEnum() != AppStatus.PRIVATE) {
                    val cardContext = LocalContext.current
                    IconButton(
                        onClick = {
                            val link = com.example.data.repository.StoreRepository.shareLinkFor(app.id)
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, app.appName)
                                putExtra(Intent.EXTRA_TEXT, "${app.appName}\n$link")
                            }
                            cardContext.startActivity(
                                Intent.createChooser(sendIntent, cardContext.getString(R.string.action_share_link))
                            )
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("my_app_share_${app.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = stringResource(R.string.action_share_link),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("my_app_delete_${app.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.pub_action_delete_app),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun BackgroundUploadTaskCard(
    task: UploadTaskEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onContinueForm: () -> Unit,
    onOpenPublishedApp: (String) -> Unit
) {
    val status = task.statusEnum()
    val type = task.taskTypeEnum()
    val cardTitle = when (type) {
        UploadTaskType.APK -> task.displayTitle
        UploadTaskType.ICON -> "${stringResource(R.string.upload_type_icon)} • ${task.displayTitle}"
        UploadTaskType.SCREENSHOTS -> "${
            stringResource(
                R.string.upload_type_screenshots,
                task.completedItemsCount.coerceAtMost(task.totalItemsCount.coerceAtLeast(1)),
                task.totalItemsCount.coerceAtLeast(1)
            )
        }${if (task.formAppName.isNotBlank()) " • ${task.formAppName}" else ""}"
    }
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = when {
                        status == UploadStatus.COMPLETED || status == UploadStatus.PUBLISHED ->
                            Icons.Filled.CheckCircle
                        type == UploadTaskType.ICON -> Icons.Filled.Image
                        type == UploadTaskType.SCREENSHOTS -> Icons.Filled.PhotoLibrary
                        else -> Icons.Filled.CloudUpload
                    },
                    contentDescription = null,
                    tint = if (status == UploadStatus.COMPLETED || status == UploadStatus.PUBLISHED) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = cardTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when (status) {
                            UploadStatus.QUEUED -> stringResource(R.string.upload_status_queued)
                            UploadStatus.UPLOADING -> stringResource(R.string.upload_status_uploading, task.progressPercent)
                            UploadStatus.PAUSED -> stringResource(R.string.upload_status_paused, task.progressPercent)
                            UploadStatus.COMPLETED -> when (type) {
                                UploadTaskType.APK -> stringResource(R.string.form_upload_apk_done)
                                UploadTaskType.ICON -> stringResource(R.string.upload_icon_done)
                                UploadTaskType.SCREENSHOTS -> stringResource(
                                    R.string.upload_screenshots_done,
                                    task.completedItemsCount.coerceAtLeast(1)
                                )
                            }
                            UploadStatus.PUBLISHING -> stringResource(R.string.upload_status_publishing)
                            UploadStatus.PUBLISHED -> stringResource(R.string.upload_status_published)
                            UploadStatus.FAILED -> task.errorMessage.ifBlank {
                                stringResource(R.string.form_storage_error_hint, "")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = when (status) {
                            UploadStatus.COMPLETED, UploadStatus.PUBLISHED -> MaterialTheme.colorScheme.tertiary
                            UploadStatus.FAILED -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                }
                if (status == UploadStatus.COMPLETED || status == UploadStatus.PUBLISHED) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.downloads_clear_entry)
                        )
                    }
                }
            }

            if (status == UploadStatus.QUEUED ||
                status == UploadStatus.UPLOADING ||
                status == UploadStatus.PAUSED ||
                status == UploadStatus.PUBLISHING
            ) {
                if (status == UploadStatus.QUEUED || status == UploadStatus.PUBLISHING) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { task.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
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
                            FormatUtils.formatBytes(task.bytesUploaded),
                            FormatUtils.formatBytes(task.totalBytes)
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (status == UploadStatus.UPLOADING && task.speedBytesPerSec > 0L) {
                        Text(
                            text = stringResource(
                                R.string.download_speed_eta,
                                FormatUtils.formatBytes(task.speedBytesPerSec),
                                FormatUtils.formatEta(task.etaSeconds)
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (status) {
                    UploadStatus.PAUSED -> {
                        Button(
                            onClick = onResume,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_resume))
                        }
                        OutlinedButton(
                            onClick = onCancel,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_cancel_download))
                        }
                    }
                    UploadStatus.UPLOADING, UploadStatus.QUEUED -> {
                        if (task.supportsPauseResume) {
                            OutlinedButton(
                                onClick = onPause,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.btn_pause))
                            }
                        }
                        if (!task.autoPublishRequested) {
                            OutlinedButton(
                                onClick = onContinueForm,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                            ) {
                                Text(
                                    text = stringResource(R.string.pub_action_continue_publish),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onCancel,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel_download))
                        }
                    }
                    UploadStatus.FAILED -> {
                        Button(
                            onClick = onResume,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_retry))
                        }
                        OutlinedButton(
                            onClick = onCancel,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.btn_cancel_download))
                        }
                    }
                    UploadStatus.COMPLETED -> {
                        Button(
                            onClick = onContinueForm,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.pub_action_continue_publish))
                        }
                    }
                    UploadStatus.PUBLISHED -> {
                        if (task.publishedAppId.isNotBlank()) {
                            OutlinedButton(
                                onClick = { onOpenPublishedApp(task.publishedAppId) },
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                            ) {
                                Text(stringResource(R.string.btn_open_app))
                            }
                        }
                    }
                    UploadStatus.PUBLISHING -> Unit
                }
            }
        }
    }
}
