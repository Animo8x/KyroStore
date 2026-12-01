package com.example.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.KyroStoreApp
import com.example.R
import com.example.data.model.AgeRating
import com.example.data.model.AppCategory
import com.example.data.model.AppStatus
import com.example.data.model.StoreApp
import com.example.data.model.UiState
import com.example.system.ApkInspector
import com.example.ui.viewmodel.PublisherViewModel
import com.example.util.FormatUtils
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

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
                PublisherViewModel(uid, app.container.publisherRepository)
            }
        }
    )

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val errorMsg by viewModel.errorMessage.collectAsStateWithLifecycle()
    val profile = (profileState as? UiState.Success)?.data

    var appName by remember(existingApp?.id) { mutableStateOf(existingApp?.appName ?: "") }
    var developerName by remember(existingApp?.id, profile?.displayName) {
        mutableStateOf(existingApp?.developerName ?: profile?.displayName ?: "")
    }
    var packageName by remember(existingApp?.id) { mutableStateOf(existingApp?.packageName ?: "") }
    var versionName by remember(existingApp?.id) { mutableStateOf(existingApp?.versionName ?: "1.0.0") }
    var versionCodeText by remember(existingApp?.id) {
        mutableStateOf((existingApp?.versionCode ?: 1L).toString())
    }
    var apkSizeText by remember(existingApp?.id) {
        mutableStateOf((existingApp?.apkSizeBytes ?: 0L).takeIf { it > 0L }?.toString() ?: "")
    }
    var apkSha256 by remember(existingApp?.id) { mutableStateOf(existingApp?.apkSha256 ?: "") }
    var minSdkText by remember(existingApp?.id) {
        mutableStateOf((existingApp?.minSdk ?: 24L).toString())
    }
    var description by remember(existingApp?.id) { mutableStateOf(existingApp?.description ?: "") }
    var whatsNew by remember(existingApp?.id) { mutableStateOf(existingApp?.whatsNew ?: "") }
    var selectedCategory by remember(existingApp?.id) {
        mutableStateOf(existingApp?.categoryEnum() ?: AppCategory.TOOLS)
    }
    var selectedAgeRating by remember(existingApp?.id) {
        mutableStateOf(existingApp?.ageRatingEnum() ?: AgeRating.EVERYONE)
    }
    var iconUrl by remember(existingApp?.id) { mutableStateOf(existingApp?.iconUrl ?: "") }
    var screenshotsText by remember(existingApp?.id) {
        mutableStateOf(existingApp?.screenshotUrls?.joinToString("\n") ?: "")
    }
    var apkUrl by remember(existingApp?.id) { mutableStateOf(existingApp?.apkUrl ?: "") }

    var selectedApkUri by remember { mutableStateOf<Uri?>(null) }
    var selectedIconUri by remember { mutableStateOf<Uri?>(null) }
    val selectedScreenshotUris = remember { mutableStateListOf<Uri>() }
    var apkInspectionSummary by remember { mutableStateOf<String?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }
    var storageUploadError by remember { mutableStateOf<String?>(null) }

    val invalidApkMsg = stringResource(R.string.form_apk_invalid)
    val validationHttpsMsg = stringResource(R.string.form_validation_https)
    val validationFieldsMsg = stringResource(R.string.form_validation_fields)

    val apkPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            selectedApkUri = uri
            localError = null
            val displayName = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
            viewModel.inspectApkUri(
                context = context,
                uri = uri,
                displayName = displayName,
                existingAppForUpdate = if (mode == PublishFormMode.UPDATE_VERSION) existingApp else null,
                onInvalid = { reason ->
                    selectedApkUri = null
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
                }
            )
        }
    }

    val iconPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) selectedIconUri = uri
    }

    val screenshotsPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(8)
    ) { uris ->
        selectedScreenshotUris.clear()
        selectedScreenshotUris.addAll(uris.take(8))
    }

    val screenTitle = when (mode) {
        PublishFormMode.PUBLISH_NEW -> stringResource(R.string.form_publish_title)
        PublishFormMode.UPDATE_VERSION -> stringResource(R.string.form_update_title)
        PublishFormMode.EDIT_INFO -> stringResource(R.string.form_edit_title)
    }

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
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    apkPicker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("form_pick_apk_button")
                            ) {
                                Icon(Icons.Filled.Android, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.form_pick_apk))
                            }
                            if (!apkInspectionSummary.isNullOrBlank()) {
                                Text(
                                    text = apkInspectionSummary!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    fontWeight = FontWeight.Medium
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        iconPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("form_pick_icon_button")
                                ) {
                                    Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.form_pick_icon))
                                }
                                OutlinedButton(
                                    onClick = {
                                        screenshotsPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("form_pick_screenshots_button")
                                ) {
                                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.form_pick_screenshots))
                                }
                            }

                            if (selectedApkUri != null || selectedIconUri != null || selectedScreenshotUris.isNotEmpty()) {
                                Button(
                                    onClick = {
                                        storageUploadError = null
                                        val stamp = System.currentTimeMillis()
                                        val safePkg = packageName.ifBlank { "app_$stamp" }

                                        selectedApkUri?.let { uri ->
                                            viewModel.uploadFileToStorage(
                                                uri = uri,
                                                objectPath = "publishers/$uid/$safePkg/${versionCodeText}_$stamp.apk",
                                                mimeType = "application/vnd.android.package-archive",
                                                onSuccess = { url -> apkUrl = url },
                                                onFailure = { err ->
                                                    storageUploadError = context.getString(R.string.form_storage_error_hint, err)
                                                }
                                            )
                                        }
                                        selectedIconUri?.let { uri ->
                                            viewModel.uploadFileToStorage(
                                                uri = uri,
                                                objectPath = "publishers/$uid/$safePkg/icon_$stamp.png",
                                                mimeType = "image/png",
                                                onSuccess = { url -> iconUrl = url },
                                                onFailure = { err ->
                                                    storageUploadError = context.getString(R.string.form_storage_error_hint, err)
                                                }
                                            )
                                        }
                                        selectedScreenshotUris.forEachIndexed { idx, uri ->
                                            viewModel.uploadFileToStorage(
                                                uri = uri,
                                                objectPath = "publishers/$uid/$safePkg/screen_${idx}_$stamp.png",
                                                mimeType = "image/png",
                                                onSuccess = { url ->
                                                    val current = screenshotsText.lines().filter { it.isNotBlank() }.toMutableList()
                                                    if (!current.contains(url) && current.size < 8) {
                                                        current.add(url)
                                                        screenshotsText = current.joinToString("\n")
                                                    }
                                                },
                                                onFailure = { err ->
                                                    storageUploadError = context.getString(R.string.form_storage_error_hint, err)
                                                }
                                            )
                                        }
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("form_upload_storage_button")
                                ) {
                                    Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.form_upload_to_storage))
                                }
                            }

                            if (!storageUploadError.isNullOrBlank()) {
                                Text(
                                    text = storageUploadError!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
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
                OutlinedTextField(
                    value = iconUrl,
                    onValueChange = { iconUrl = it },
                    label = { Text(stringResource(R.string.form_icon_url)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("form_icon_url_input")
                )
            }

            item {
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
                            onClick = { selectedCategory = cat },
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
                            onClick = { selectedAgeRating = age },
                            label = { Text(stringResource(age.labelRes)) }
                        )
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
                Button(
                    onClick = {
                        localError = null
                        val parsedVersionCode = versionCodeText.toLongOrNull() ?: 0L
                        val parsedSize = apkSizeText.toLongOrNull() ?: 0L
                        val parsedMinSdk = minSdkText.toLongOrNull() ?: 24L
                        val screens = screenshotsText.lines().map { it.trim() }.filter { it.isNotBlank() }.take(8)

                        if (appName.trim().length < 2 ||
                            developerName.trim().length < 2 ||
                            !ApkInspector.isValidPackageName(packageName.trim()) ||
                            description.trim().length < 10 ||
                            versionName.isBlank() ||
                            parsedVersionCode < 1L ||
                            parsedSize <= 0L
                        ) {
                            localError = validationFieldsMsg
                            return@Button
                        }
                        if (!ApkInspector.isValidHttpsUrl(iconUrl.trim()) ||
                            !ApkInspector.isValidHttpsUrl(apkUrl.trim()) ||
                            screens.any { !ApkInspector.isValidHttpsUrl(it) }
                        ) {
                            localError = validationHttpsMsg
                            return@Button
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
                                    iconUrl = iconUrl,
                                    screenshotUrls = screens,
                                    apkUrl = apkUrl,
                                    apkSizeBytes = parsedSize,
                                    apkSha256 = apkSha256,
                                    versionName = versionName,
                                    versionCode = parsedVersionCode,
                                    minSdk = parsedMinSdk.coerceIn(21L, 36L),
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
                                    iconUrl = iconUrl,
                                    screenshotUrls = screens,
                                    apkUrl = apkUrl,
                                    apkSizeBytes = parsedSize,
                                    apkSha256 = apkSha256,
                                    versionName = versionName,
                                    versionCode = parsedVersionCode,
                                    minSdk = parsedMinSdk.coerceIn(21L, 36L),
                                    status = target.statusEnum(),
                                    onSuccess = {
                                        Toast.makeText(context, appName, Toast.LENGTH_SHORT).show()
                                        onBack()
                                    }
                                )
                            }
                        }
                    },
                    enabled = !isBusy,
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
                            text = when (mode) {
                                PublishFormMode.PUBLISH_NEW -> stringResource(R.string.form_submit_publish)
                                PublishFormMode.UPDATE_VERSION -> stringResource(R.string.form_submit_update)
                                PublishFormMode.EDIT_INFO -> stringResource(R.string.form_submit_save)
                            }
                        )
                    }
                }
            }
        }
    }
}
