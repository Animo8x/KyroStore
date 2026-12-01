package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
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
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.system.InspectedApk
import com.example.system.PreparedMedia
import com.example.ui.viewmodel.UploadQueueState
import com.example.util.FormatUtils

@Composable
fun PublishMediaCard(
    inspectedApk: InspectedApk?,
    pendingIcon: PreparedMedia?,
    pendingScreenshots: List<PreparedMedia>,
    isPreparingMedia: Boolean,
    isFormBusy: Boolean,
    imageUploadState: UploadQueueState,
    apkUploadState: UploadQueueState,
    apkInspectionSummary: String?,
    onPickApk: () -> Unit,
    onPickIcon: () -> Unit,
    onPickScreenshots: () -> Unit,
    onClearPendingApk: () -> Unit,
    onClearPendingIcon: () -> Unit,
    onRemovePendingScreenshot: (Int) -> Unit,
    onUploadImages: () -> Unit,
    onUploadApk: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val hasPendingApkFile = inspectedApk?.cachedFilePath?.isNotBlank() == true
    val pendingImagesCount = (if (pendingIcon != null) 1 else 0) + pendingScreenshots.size
    val pickerEnabled = !isPreparingMedia && !isFormBusy
    val removeApkEnabled = !isPreparingMedia && !apkUploadState.isUploading && !isFormBusy
    val removeImagesEnabled = !isPreparingMedia && !imageUploadState.isUploading && !isFormBusy

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onPickApk,
                enabled = pickerEnabled,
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
                    text = apkInspectionSummary,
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
                    onClick = onPickIcon,
                    enabled = pickerEnabled,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("form_pick_icon_button")
                ) {
                    Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.form_pick_icon),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onPickScreenshots,
                    enabled = pickerEnabled,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("form_pick_screenshots_button")
                ) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.form_pick_screenshots),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (isPreparingMedia) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LinearProgressIndicator(modifier = Modifier.weight(1f))
                    Text(
                        text = stringResource(R.string.form_preparing_media),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // Pending APK chip & independent APK upload lane
            if (hasPendingApkFile && inspectedApk != null) {
                PendingFileRow(
                    title = stringResource(
                        R.string.form_pending_apk_ready,
                        FormatUtils.formatBytes(inspectedApk.sizeBytes)
                    ),
                    subtitle = inspectedApk.fileName,
                    enabled = removeApkEnabled,
                    onRemove = onClearPendingApk
                )
            }

            UploadLaneStatusSection(
                state = apkUploadState,
                pendingCount = if (hasPendingApkFile) 1 else 0,
                uploadButtonLabel = stringResource(R.string.form_upload_apk_action),
                doneLabel = stringResource(R.string.form_upload_apk_done),
                uploadButtonEnabled = pickerEnabled,
                uploadButtonTag = "form_upload_apk_button",
                onRetryOrUpload = onUploadApk
            )

            // Pending Icon preview row
            if (pendingIcon != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(pendingIcon.file)
                            .size(128)
                            .build(),
                        contentDescription = pendingIcon.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(
                                R.string.form_pending_icon_ready,
                                FormatUtils.formatBytes(pendingIcon.sizeBytes)
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = pendingIcon.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onClearPendingIcon,
                        enabled = removeImagesEnabled,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.form_remove_item)
                        )
                    }
                }
            }

            // Pending Screenshots thumbnail strip
            if (pendingScreenshots.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.form_pending_screens_ready, pendingScreenshots.size),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(
                            items = pendingScreenshots,
                            key = { _, item -> item.file.absolutePath }
                        ) { index, media ->
                            Box(
                                modifier = Modifier
                                    .size(width = 76.dp, height = 108.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                            ) {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(media.file)
                                        .size(256)
                                        .build(),
                                    contentDescription = media.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                if (removeImagesEnabled) {
                                    Surface(
                                        onClick = { onRemovePendingScreenshot(index) },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(26.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = stringResource(R.string.form_remove_item),
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Independent Images upload lane (never blocked by APK upload)
            UploadLaneStatusSection(
                state = imageUploadState,
                pendingCount = pendingImagesCount,
                uploadButtonLabel = stringResource(R.string.form_upload_images_action, pendingImagesCount),
                doneLabel = stringResource(R.string.form_upload_images_done),
                uploadButtonEnabled = pickerEnabled,
                uploadButtonTag = "form_upload_storage_button",
                onRetryOrUpload = onUploadImages
            )
        }
    }
}

@Composable
private fun UploadLaneStatusSection(
    state: UploadQueueState,
    pendingCount: Int,
    uploadButtonLabel: String,
    doneLabel: String,
    uploadButtonEnabled: Boolean,
    uploadButtonTag: String,
    onRetryOrUpload: () -> Unit
) {
    if (state.isUploading) {
        val hasByteProgress = state.currentFileTotalBytes > 0L && state.bytesUploaded > 0L
        val progressPercent = (state.currentFileProgress * 100f).toInt().coerceIn(0, 100)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (hasByteProgress) {
                LinearProgressIndicator(
                    progress = { state.overallProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(
                        R.string.form_uploading_progress,
                        (state.completedCount + 1).coerceAtMost(state.totalCount.coerceAtLeast(1)),
                        state.totalCount.coerceAtLeast(1),
                        state.currentFileLabel
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (state.currentFileTotalBytes > 0L) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            R.string.form_uploading_bytes,
                            FormatUtils.formatBytes(state.bytesUploaded),
                            FormatUtils.formatBytes(state.currentFileTotalBytes),
                            progressPercent
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    if (pendingCount > 0 && !state.isUploading) {
        Button(
            onClick = onRetryOrUpload,
            enabled = uploadButtonEnabled,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag(uploadButtonTag)
        ) {
            Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(uploadButtonLabel)
        }
    }

    if (state.lastUploadSucceeded) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = doneLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
                fontWeight = FontWeight.Medium
            )
        }
    }

    if (!state.errorDetail.isNullOrBlank()) {
        val friendlyStorageMsg = when (state.errorHttpCode) {
            404 -> stringResource(R.string.form_storage_not_enabled)
            403 -> stringResource(R.string.form_storage_permission_denied)
            413 -> stringResource(R.string.form_storage_apk_too_large)
            401 -> stringResource(R.string.form_storage_auth_expired)
            else -> stringResource(R.string.form_storage_error_hint, state.errorDetail)
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = friendlyStorageMsg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

@Composable
private fun PendingFileRow(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.Android,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onRemove,
            enabled = enabled,
            modifier = Modifier.minimumInteractiveComponentSize()
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(R.string.form_remove_item)
            )
        }
    }
}
