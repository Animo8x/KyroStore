package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.KyroStoreApp
import com.example.R
import com.example.data.local.UploadStatus
import com.example.data.local.UploadTaskType
import com.example.data.model.AgeRating
import com.example.data.model.AppCategory
import com.example.data.model.AppStatus
import com.example.data.model.StoreApp
import com.example.data.model.UiState
import com.example.system.ApkInspector
import com.example.ui.components.NotificationPermissionDialog
import com.example.ui.components.PublishMediaCard
import com.example.ui.viewmodel.PublisherViewModel
import com.example.upload.AutoPublishPayload
import com.example.util.FormatUtils
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

private enum class PendingPickerType { APK, ICON, SCREENSHOTS }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PublishAppFormScreen(
    mode: PublishFormMode,
    existingApp: StoreApp?,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val uid = Firebase.auth.currentUser?.uid ?: ""
    val viewModel: PublisherViewModel = viewModel(
        key = "form_$uid",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as KyroStoreApp
                PublisherViewModel(
                    currentUserId = uid,
                    publisherRepository = app.container.publisherRepository,
                    uploadController = app.container.uploadController
                )
            }
        }
    )

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val isPreparingMedia by viewModel.isPreparingMedia.collectAsStateWithLifecycle()
    val apkUploadTask by viewModel.observeFormUploadTask(
        mode = mode.name,
        existingAppId = existingApp?.id.orEmpty(),
        taskType = UploadTaskType.APK
    ).collectAsStateWithLifecycle(initialValue = null)
    val iconUploadTask by viewModel.observeFormUploadTask(
        mode = mode.name,
        existingAppId = existingApp?.id.orEmpty(),
        taskType = UploadTaskType.ICON
    ).collectAsStateWithLifecycle(initialValue = null)
    val screenshotsUploadTask by viewModel.observeFormUploadTask(
        mode = mode.name,
        existingAppId = existingApp?.id.orEmpty(),
        taskType = UploadTaskType.SCREENSHOTS
    ).collectAsStateWithLifecycle(initialValue = null)
    val errorMsg by viewModel.errorMessage.collectAsStateWithLifecycle()
    val profile = (profileState as? UiState.Success)?.data

    var appName by rememberSaveable(existingApp?.id) { mutableStateOf(existingApp?.appName ?: "") }
    var developerName by rememberSaveable(existingApp?.id) {
        mutableStateOf(existingApp?.developerName ?: "")
    }
    LaunchedEffect(profile?.displayName, existingApp?.id) {
        if (developerName.isBlank() && !profile?.displayName.isNullOrBlank()) {
            developerName = profile?.displayName.orEmpty()
        }
    }

    var packageName by rememberSaveable(existingApp?.id) { mutableStateOf(existingApp?.packageName ?: "") }
    var versionName by rememberSaveable(existingApp?.id) { mutableStateOf(existingApp?.versionName ?: "1.0.0") }
    var versionCodeText by rememberSaveable(existingApp?.id) {
        mutableStateOf((existingApp?.versionCode ?: 1L).toString())
    }
    var apkSizeText by rememberSaveable(existingApp?.id) {
        mutableStateOf((existingApp?.apkSizeBytes ?: 0L).takeIf { it > 0L }?.toString() ?: "")
    }
    var apkSha256 by rememberSaveable(existingApp?.id) { mutableStateOf(existingApp?.apkSha256 ?: "") }
    var minSdkText by rememberSaveable(existingApp?.id) {
        mutableStateOf((existingApp?.minSdk ?: 24L).toString())
    }
    var description by rememberSaveable(existingApp?.id) { mutableStateOf(existingApp?.description ?: "") }
    var whatsNew by rememberSaveable(existingApp?.id) { mutableStateOf(existingApp?.whatsNew ?: "") }
    var selectedCategoryName by rememberSaveable(existingApp?.id) {
        mutableStateOf((existingApp?.categoryEnum() ?: AppCategory.TOOLS).name)
    }
    var selectedAgeRatingName by rememberSaveable(existingApp?.id) {
        mutableStateOf((existingApp?.ageRatingEnum() ?: AgeRating.EVERYONE).name)
    }
    var selectedStatusName by rememberSaveable(existingApp?.id) {
        mutableStateOf((existingApp?.statusEnum() ?: AppStatus.PUBLISHED).name)
    }
    var iconUrl by rememberSaveable(existingApp?.id) { mutableStateOf(existingApp?.iconUrl ?: "") }
    var screenshotsText by rememberSaveable(existingApp?.id) {
        mutableStateOf(existingApp?.screenshotUrls?.joinToString("\n") ?: "")
    }
    var apkUrl by rememberSaveable(existingApp?.id) { mutableStateOf(existingApp?.apkUrl ?: "") }

    var apkInspectionSummary by rememberSaveable { mutableStateOf<String?>(null) }
    var autoExtractedIconNotice by rememberSaveable { mutableStateOf(false) }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPickerType by remember { mutableStateOf<PendingPickerType?>(null) }

    // Sync background Icon upload completion into iconUrl automatically
    LaunchedEffect(
        iconUploadTask?.taskId,
        iconUploadTask?.completedUrlsSerialized,
        iconUploadTask?.status
    ) {
        val task = iconUploadTask ?: return@LaunchedEffect
        val doneUrl = task.completedUrlsSerialized.lines()
            .map { ApkInspector.normalizeHttpsUrl(it) }
            .firstOrNull { ApkInspector.isValidHttpsUrl(it) }
        if (!doneUrl.isNullOrBlank()) {
            iconUrl = doneUrl
        }
    }

    // Sync background Screenshots upload URLs incrementally (survives Pause/Resume and exiting form/store)
    LaunchedEffect(
        screenshotsUploadTask?.taskId,
        screenshotsUploadTask?.completedUrlsSerialized
    ) {
        val task = screenshotsUploadTask ?: return@LaunchedEffect
        val uploadedLines = task.completedUrlsSerialized.lines()
            .map { ApkInspector.normalizeHttpsUrl(it) }
            .filter { ApkInspector.isValidHttpsUrl(it) }
        if (uploadedLines.isNotEmpty()) {
            val current = screenshotsText.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toMutableList()
            var changed = false
            for (url in uploadedLines) {
                if (!current.contains(url) && current.size < 8) {
                    current.add(url)
                    changed = true
                }
            }
            if (changed) {
                screenshotsText = current.joinToString("\n")
            }
        }
    }

    // Restore APK metadata & completed URL if user returned after leaving app/form
    LaunchedEffect(
        apkUploadTask?.taskId,
        apkUploadTask?.uploadedApkUrl,
        apkUploadTask?.status
    ) {
        val task = apkUploadTask ?: return@LaunchedEffect
        if (task.uploadedApkUrl.isNotBlank() && ApkInspector.isValidHttpsUrl(task.uploadedApkUrl)) {
            apkUrl = task.uploadedApkUrl
        }
        if (packageName.isBlank() && task.packageName.isNotBlank()) {
            packageName = task.packageName
        }
        if (apkSizeText.isBlank() && task.totalBytes > 0L) {
            apkSizeText = task.totalBytes.toString()
        }
        if (apkSha256.isBlank() && task.sha256.isNotBlank()) {
            apkSha256 = task.sha256
        }
        if (appName.isBlank() && task.appLabel.isNotBlank()) {
            appName = task.appLabel
        }
        if (apkInspectionSummary.isNullOrBlank() && task.packageName.isNotBlank()) {
            apkInspectionSummary = context.getString(
                R.string.form_apk_inspected,
                task.packageName,
                task.versionName,
                task.versionCode,
                FormatUtils.formatBytes(task.totalBytes)
            )
        }
    }

    val selectedCategory = AppCategory.fromRaw(selectedCategoryName)
    val selectedAgeRating = AgeRating.fromRaw(selectedAgeRatingName)
    val selectedStatus = AppStatus.fromRaw(selectedStatusName)

    val invalidApkMsg = stringResource(R.string.form_apk_invalid)
    val validationPendingUploadMsg = stringResource(R.string.form_validation_pending_upload)
    val validationDescMsg = stringResource(R.string.form_validation_description)
    val validationPkgMsg = stringResource(R.string.form_validation_package)
    val validationFieldsMsg = stringResource(R.string.form_validation_fields)
    val validationIconUrlMsg = stringResource(R.string.form_validation_icon_url)
    val validationApkUrlMsg = stringResource(R.string.form_validation_apk_url)
    val validationApkSizeMsg = stringResource(R.string.form_validation_apk_size)

    val apkPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            localError = null
            viewModel.inspectApkAndStartBackgroundUpload(
                context = context,
                uri = uri,
                modeName = mode.name,
                existingAppForUpdate = if (mode == PublishFormMode.UPDATE_VERSION) existingApp else null,
                appNameHint = appName,
                onInvalid = { reason ->
                    apkInspectionSummary = null
                    localError = when {
                        reason.startsWith("PACKAGE_MISMATCH:") ->
                            context.getString(R.string.form_apk_pkg_mismatch, reason.substringAfter(":"))
                        reason.startsWith("VERSION_TOO_LOW:") -> {
                            val parts = reason.split(":")
                            context.getString(
                                R.string.form_apk_version_too_low,
                                parts.getOrNull(1)?.toLongOrNull() ?: 0L,
                                parts.getOrNull(2)?.toLongOrNull() ?: 0L
                            )
                        }
                        else -> "$invalidApkMsg ($reason)"
                    }
                },
                onInspected = { apk ->
                    packageName = apk.packageName
                    versionName = apk.versionName
                    versionCodeText = apk.versionCode.toString()
                    apkSizeText = apk.sizeBytes.toString()
                    apkSha256 = apk.sha256
                    minSdkText = apk.minSdk.toString()
                    apkUrl = ""
                    if (appName.isBlank() && apk.appLabel.isNotBlank()) {
                        appName = apk.appLabel
                    }
                    apkInspectionSummary = context.getString(
                        R.string.form_apk_inspected,
                        apk.packageName,
                        apk.versionName,
                        apk.versionCode,
                        FormatUtils.formatBytes(apk.sizeBytes)
                    )
                    val hasCustomIcon = ApkInspector.isValidHttpsUrl(ApkInspector.normalizeHttpsUrl(iconUrl)) ||
                        (iconUploadTask != null &&
                            iconUploadTask?.statusEnum() != UploadStatus.FAILED &&
                            iconUploadTask?.statusEnum() != UploadStatus.PUBLISHED)
                    if (!hasCustomIcon && apk.extractedIconPath.isNotBlank()) {
                        autoExtractedIconNotice = true
                        viewModel.startExtractedIconUpload(
                            apk = apk,
                            modeName = mode.name,
                            existingAppId = existingApp?.id.orEmpty(),
                            appNameHint = appName.ifBlank { apk.appLabel }
                        )
                    } else if (apk.extractedIconPath.isNotBlank()) {
                        runCatching { java.io.File(apk.extractedIconPath).delete() }
                    }
                }
            )
        }
    }

    val iconPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            localError = null
            autoExtractedIconNotice = false
            iconUrl = ""
            viewModel.prepareIconAndStartBackgroundUpload(
                context = context,
                uri = uri,
                modeName = mode.name,
                existingAppId = existingApp?.id.orEmpty(),
                appNameHint = appName,
                packageNameHint = packageName
            ) { err ->
                localError = err
            }
        }
    }

    val screenshotsPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            localError = null
            val currentUrlsCount = screenshotsText.lines().count { it.isNotBlank() }
            viewModel.prepareScreenshotsAndStartBackgroundUpload(
                context = context,
                uris = uris.take(8),
                modeName = mode.name,
                existingAppId = existingApp?.id.orEmpty(),
                existingUrlCount = currentUrlsCount,
                appNameHint = appName,
                packageNameHint = packageName
            ) { err ->
                localError = err
            }
        }
    }

    fun launchPicker(type: PendingPickerType) {
        runCatching {
            when (type) {
                PendingPickerType.APK -> apkPicker.launch(arrayOf("*/*"))
                PendingPickerType.ICON -> iconPicker.launch(arrayOf("image/*"))
                PendingPickerType.SCREENSHOTS -> screenshotsPicker.launch(arrayOf("image/*"))
            }
        }.onFailure { err ->
            localError = err.localizedMessage ?: invalidApkMsg
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        val target = pendingPickerType
        pendingPickerType = null
        if (target != null) launchPicker(target)
    }

    fun triggerPickerWithNotificationCheck(type: PendingPickerType) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingPickerType = type
                return
            }
        }
        launchPicker(type)
    }

    pendingPickerType?.let { targetType ->
        NotificationPermissionDialog(
            onConfirm = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    pendingPickerType = null
                    launchPicker(targetType)
                }
            },
            onDismiss = {
                pendingPickerType = null
                launchPicker(targetType)
            }
        )
    }

    val screenTitle = when (mode) {
        PublishFormMode.PUBLISH_NEW -> stringResource(R.string.form_publish_title)
        PublishFormMode.UPDATE_VERSION -> stringResource(R.string.form_update_title)
        PublishFormMode.EDIT_INFO -> stringResource(R.string.form_edit_title)
    }

    val normalizedPreviewIconUrl = ApkInspector.normalizeHttpsUrl(iconUrl)
    val validPreviewScreenshots = screenshotsText.lines()
        .map { ApkInspector.normalizeHttpsUrl(it) }
        .filter { ApkInspector.isValidHttpsUrl(it) }
        .distinct()
        .take(8)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(screenTitle) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("publish_form_back")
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
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (mode != PublishFormMode.EDIT_INFO) {
                item {
                    PublishMediaCard(
                        apkUploadTask = apkUploadTask,
                        iconUploadTask = iconUploadTask,
                        screenshotsUploadTask = screenshotsUploadTask,
                        isPreparingMedia = isPreparingMedia,
                        isFormBusy = isBusy,
                        apkInspectionSummary = apkInspectionSummary,
                        onPickApk = { triggerPickerWithNotificationCheck(PendingPickerType.APK) },
                        onPickIcon = { triggerPickerWithNotificationCheck(PendingPickerType.ICON) },
                        onPickScreenshots = { triggerPickerWithNotificationCheck(PendingPickerType.SCREENSHOTS) },
                        onPauseUpload = { taskId -> viewModel.pauseUpload(taskId) },
                        onResumeUpload = { taskId, title -> viewModel.resumeUpload(taskId, title) },
                        onCancelUpload = { taskId ->
                            val isApkTask = apkUploadTask?.taskId == taskId
                            val isIconTask = iconUploadTask?.taskId == taskId
                            viewModel.cancelUpload(taskId)
                            if (isApkTask) {
                                apkInspectionSummary = null
                                apkUrl = existingApp?.apkUrl ?: ""
                            } else if (isIconTask) {
                                iconUrl = existingApp?.iconUrl ?: ""
                            }
                        },
                        onDismissUpload = { task -> viewModel.dismissUploadTask(task) }
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = appName,
                    onValueChange = { appName = it },
                    label = { Text(stringResource(R.string.form_app_name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("form_app_name_input")
                )
            }

            item {
                OutlinedTextField(
                    value = developerName,
                    onValueChange = { developerName = it },
                    label = { Text(stringResource(R.string.form_dev_name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("form_dev_name_input")
                )
            }

            item {
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { if (mode == PublishFormMode.PUBLISH_NEW) packageName = it },
                    enabled = mode == PublishFormMode.PUBLISH_NEW,
                    label = { Text(stringResource(R.string.form_pkg_name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("form_pkg_name_input")
                )
            }

            if (mode != PublishFormMode.EDIT_INFO) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = versionName,
                            onValueChange = { versionName = it },
                            label = { Text(stringResource(R.string.form_version_name)) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("form_version_name_input")
                        )
                        OutlinedTextField(
                            value = versionCodeText,
                            onValueChange = { versionCodeText = it.filter { ch -> ch.isDigit() } },
                            label = { Text(stringResource(R.string.form_version_code)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("form_version_code_input")
                        )
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = apkSizeText,
                            onValueChange = { apkSizeText = it.filter { ch -> ch.isDigit() } },
                            label = { Text(stringResource(R.string.form_apk_size_mb)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("form_apk_size_input")
                        )
                        OutlinedTextField(
                            value = minSdkText,
                            onValueChange = { minSdkText = it.filter { ch -> ch.isDigit() } },
                            label = { Text(stringResource(R.string.form_min_sdk)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("form_min_sdk_input")
                        )
                    }
                }

                item {
                    OutlinedTextField(
                        value = apkUrl,
                        onValueChange = { apkUrl = it },
                        label = { Text(stringResource(R.string.form_apk_url_label)) },
                        supportingText = { Text(stringResource(R.string.form_apk_url_helper)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("form_apk_url_input")
                    )
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = iconUrl,
                            onValueChange = { iconUrl = it },
                            label = { Text(stringResource(R.string.form_icon_url)) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("form_icon_url_input")
                        )
                        if (ApkInspector.isValidHttpsUrl(normalizedPreviewIconUrl)) {
                            SubcomposeAsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(normalizedPreviewIconUrl)
                                    .crossfade(true)
                                    .build(),
                                contentDescription = stringResource(R.string.form_icon_preview_label),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)),
                                loading = {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    }
                                },
                                error = {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.BrokenImage,
                                            contentDescription = stringResource(R.string.form_image_load_failed),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            )
                        }
                    }
                    if (autoExtractedIconNotice) {
                        Text(
                            text = stringResource(R.string.form_icon_auto_extracted),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = screenshotsText,
                        onValueChange = { screenshotsText = it },
                        label = { Text(stringResource(R.string.form_screenshots_urls)) },
                        minLines = 2,
                        maxLines = 5,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("form_screenshots_input")
                    )

                    if (validPreviewScreenshots.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.form_screenshots_preview_label, validPreviewScreenshots.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(validPreviewScreenshots, key = { it }) { shotUrl ->
                                SubcomposeAsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(shotUrl)
                                        .crossfade(true)
                                        .build(),
                                    contentDescription = stringResource(R.string.detail_screenshots),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .width(76.dp)
                                        .height(116.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)),
                                    loading = {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                        }
                                    },
                                    error = {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Filled.BrokenImage,
                                                contentDescription = stringResource(R.string.form_image_load_failed),
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.label_category),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AppCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategoryName = cat.name },
                            label = { Text(stringResource(cat.labelRes)) }
                        )
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.label_age_rating),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AgeRating.entries.forEach { age ->
                        FilterChip(
                            selected = selectedAgeRating == age,
                            onClick = { selectedAgeRatingName = age.name },
                            label = { Text(stringResource(age.labelRes)) }
                        )
                    }
                }
            }

            // App Visibility Mode Selector (Public / Unlisted / Private)
            item {
                Text(
                    text = stringResource(R.string.form_visibility_label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppStatus.entries.forEach { vis ->
                        val isSelected = selectedStatus == vis
                        val visIcon = when (vis) {
                            AppStatus.PUBLISHED -> Icons.Filled.Public
                            AppStatus.UNLISTED -> Icons.Filled.Link
                            AppStatus.PRIVATE -> Icons.Filled.Lock
                        }
                        Card(
                            onClick = { selectedStatusName = vis.name },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                }
                            ),
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("form_visibility_${vis.name}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = visIcon,
                                    contentDescription = null,
                                    tint = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(vis.labelRes),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                    Text(
                                        text = stringResource(vis.descRes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedStatusName = vis.name }
                                )
                            }
                        }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.form_description)) },
                    minLines = 4,
                    maxLines = 8,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("form_description_input")
                )
            }

            item {
                OutlinedTextField(
                    value = whatsNew,
                    onValueChange = { whatsNew = it },
                    label = { Text(stringResource(R.string.form_whats_new)) },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("form_whats_new_input")
                )
            }

            val displayError = localError ?: errorMsg
            if (!displayError.isNullOrBlank()) {
                item {
                    Text(
                        text = displayError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            item {
                val activeApkTask = apkUploadTask
                val activeIconTask = iconUploadTask
                val activeShotsTask = screenshotsUploadTask
                val apkHasValidManualUrl = ApkInspector.isValidHttpsUrl(ApkInspector.normalizeHttpsUrl(apkUrl))
                val iconHasValidManualUrl = ApkInspector.isValidHttpsUrl(ApkInspector.normalizeHttpsUrl(iconUrl))

                val apkNeedsBg = mode != PublishFormMode.EDIT_INFO &&
                    activeApkTask != null &&
                    activeApkTask.statusEnum() != UploadStatus.COMPLETED &&
                    activeApkTask.statusEnum() != UploadStatus.PUBLISHED &&
                    !apkHasValidManualUrl
                val iconNeedsBg = mode != PublishFormMode.EDIT_INFO &&
                    activeIconTask != null &&
                    activeIconTask.statusEnum() != UploadStatus.COMPLETED &&
                    activeIconTask.statusEnum() != UploadStatus.PUBLISHED &&
                    !iconHasValidManualUrl
                val shotsNeedBg = mode != PublishFormMode.EDIT_INFO &&
                    activeShotsTask != null &&
                    activeShotsTask.statusEnum() != UploadStatus.COMPLETED &&
                    activeShotsTask.statusEnum() != UploadStatus.PUBLISHED

                val isBackgroundPublishMode = apkNeedsBg || iconNeedsBg || shotsNeedBg
                val bgTargetTask = activeApkTask?.takeIf { apkNeedsBg }
                    ?: activeIconTask?.takeIf { iconNeedsBg }
                    ?: activeShotsTask?.takeIf { shotsNeedBg }

                val submitEnabled = !isBusy && !isPreparingMedia

                Button(
                    onClick = {
                        localError = null
                        viewModel.clearError()

                        val parsedVersionCode = versionCodeText.toLongOrNull() ?: 0L
                        val parsedSize = apkSizeText.toLongOrNull() ?: 0L
                        val parsedMinSdk = minSdkText.toLongOrNull() ?: 24L
                        val normIcon = ApkInspector.normalizeHttpsUrl(iconUrl)
                        val normApk = ApkInspector.normalizeHttpsUrl(apkUrl)
                        val screens = screenshotsText.lines()
                            .map { ApkInspector.normalizeHttpsUrl(it) }
                            .filter { it.isNotBlank() }
                            .take(8)
                        val badScreenshotIndex = screens.indexOfFirst { !ApkInspector.isValidHttpsUrl(it) }

                        when {
                            !ApkInspector.isValidPackageName(packageName.trim()) -> {
                                localError = validationPkgMsg
                                return@Button
                            }
                            description.trim().length < 10 -> {
                                localError = validationDescMsg
                                return@Button
                            }
                            appName.trim().length < 2 ||
                                developerName.trim().length < 2 ||
                                versionName.isBlank() ||
                                parsedVersionCode < 1L -> {
                                localError = validationFieldsMsg
                                return@Button
                            }
                            parsedSize <= 0L -> {
                                localError = validationApkSizeMsg
                                return@Button
                            }
                            !apkNeedsBg && !ApkInspector.isValidHttpsUrl(normApk) -> {
                                localError = validationApkUrlMsg
                                return@Button
                            }
                            !ApkInspector.isValidHttpsUrl(normIcon) && !iconNeedsBg -> {
                                localError = validationIconUrlMsg
                                return@Button
                            }
                            badScreenshotIndex >= 0 -> {
                                localError = context.getString(
                                    R.string.form_validation_screenshots_url,
                                    badScreenshotIndex + 1
                                )
                                return@Button
                            }
                        }

                        if (mode == PublishFormMode.UPDATE_VERSION && existingApp != null) {
                            if (parsedVersionCode <= existingApp.versionCode) {
                                localError = context.getString(
                                    R.string.form_apk_version_too_low,
                                    parsedVersionCode,
                                    existingApp.versionCode
                                )
                                return@Button
                            }
                        }

                        if (isBackgroundPublishMode && bgTargetTask != null) {
                            val pubUsername = profile?.username ?: "publisher"
                            viewModel.queueBackgroundAutoPublish(
                                taskId = bgTargetTask.taskId,
                                payload = AutoPublishPayload(
                                    publisherUsername = pubUsername,
                                    appName = appName,
                                    developerName = developerName,
                                    packageName = packageName,
                                    description = description,
                                    whatsNew = whatsNew,
                                    categoryName = selectedCategory.name,
                                    ageRatingName = selectedAgeRating.name,
                                    iconUrl = if (ApkInspector.isValidHttpsUrl(normIcon)) normIcon else "",
                                    pendingIcon = null,
                                    screenshotUrls = screens,
                                    pendingScreenshots = emptyList(),
                                    apkUrl = if (ApkInspector.isValidHttpsUrl(normApk)) normApk else "",
                                    apkSizeBytes = parsedSize,
                                    apkSha256 = apkSha256,
                                    versionName = versionName,
                                    versionCode = parsedVersionCode,
                                    minSdk = parsedMinSdk.coerceIn(21L, 36L),
                                    statusName = selectedStatus.name
                                ),
                                onQueued = {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.form_bg_publish_queued),
                                        Toast.LENGTH_LONG
                                    ).show()
                                    onBack()
                                }
                            )
                            return@Button
                        }

                        val completedTasksToDismiss = listOfNotNull(
                            activeApkTask,
                            activeIconTask,
                            activeShotsTask
                        )

                        when (mode) {
                            PublishFormMode.PUBLISH_NEW -> {
                                val pubUsername = profile?.username ?: "publisher"
                                viewModel.publishNewApp(
                                    publisherUsername = pubUsername,
                                    appName = appName,
                                    developerName = developerName,
                                    packageName = packageName,
                                    description = description,
                                    whatsNew = whatsNew,
                                    category = selectedCategory,
                                    ageRating = selectedAgeRating,
                                    iconUrl = normIcon,
                                    screenshotUrls = screens,
                                    apkUrl = normApk,
                                    apkSizeBytes = parsedSize,
                                    apkSha256 = apkSha256,
                                    versionName = versionName,
                                    versionCode = parsedVersionCode,
                                    minSdk = parsedMinSdk.coerceIn(21L, 36L),
                                    status = selectedStatus,
                                    linkedUploadTasks = completedTasksToDismiss,
                                    onSuccess = {
                                        Toast.makeText(context, appName, Toast.LENGTH_SHORT).show()
                                        onBack()
                                    }
                                )
                            }
                            PublishFormMode.UPDATE_VERSION, PublishFormMode.EDIT_INFO -> {
                                val target = existingApp ?: return@Button
                                viewModel.updateApp(
                                    existingApp = target,
                                    appName = appName,
                                    developerName = developerName,
                                    description = description,
                                    whatsNew = whatsNew,
                                    category = selectedCategory,
                                    ageRating = selectedAgeRating,
                                    iconUrl = normIcon,
                                    screenshotUrls = screens,
                                    apkUrl = normApk,
                                    apkSizeBytes = parsedSize,
                                    apkSha256 = apkSha256,
                                    versionName = versionName,
                                    versionCode = parsedVersionCode,
                                    minSdk = parsedMinSdk.coerceIn(21L, 36L),
                                    status = selectedStatus,
                                    linkedUploadTasks = completedTasksToDismiss,
                                    onSuccess = {
                                        Toast.makeText(context, appName, Toast.LENGTH_SHORT).show()
                                        onBack()
                                    }
                                )
                            }
                        }
                    },
                    enabled = submitEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("form_submit_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(
                            text = when {
                                isBackgroundPublishMode && mode == PublishFormMode.UPDATE_VERSION ->
                                    stringResource(R.string.form_submit_update_bg)
                                isBackgroundPublishMode ->
                                    stringResource(R.string.form_submit_publish_bg)
                                mode == PublishFormMode.PUBLISH_NEW ->
                                    stringResource(R.string.form_submit_publish)
                                mode == PublishFormMode.UPDATE_VERSION ->
                                    stringResource(R.string.form_submit_update)
                                else ->
                                    stringResource(R.string.form_submit_save)
                            }
                        )
                    }
                }
            }
        }
    }
}
