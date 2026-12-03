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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.remember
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
import com.example.data.local.UploadStatus
import com.example.data.local.UploadTaskEntity
import com.example.data.local.UploadTaskType
import com.example.upload.StagedMediaEntry
import com.example.util.FormatUtils
import java.io.File

@Composable
fun PublishMediaCard(
    apkUploadTask: UploadTaskEntity?,
    iconUploadTask: UploadTaskEntity?,
    screenshotsUploadTask: UploadTaskEntity?,
    isPreparingMedia: Boolean,
    isFormBusy: Boolean,
    apkInspectionSummary: String?,
    onPickApk: () -> Unit,
    onPickIcon: () -> Unit,
    onPickScreenshots: () -> Unit,
    onPauseUpload: (String) -> Unit,
    onResumeUpload: (String, String) -> Unit,
    onCancelUpload: (String) -> Unit,
    onDismissUpload: (UploadTaskEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val pickerEnabled = !isPreparingMedia && !isFormBusy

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

            // Durable background APK upload card (backed by Room + ApkUploadService)
            if (apkUploadTask != null) {
                BackgroundUploadLaneSection(
                    task = apkUploadTask,
                    tagPrefix = "form",
                    onPause = { onPauseUpload(apkUploadTask.taskId) },
                    onResume = { onResumeUpload(apkUploadTask.taskId, apkUploadTask.displayTitle) },
                    onCancel = { onCancelUpload(apkUploadTask.taskId) },
                    onDismiss = { onDismissUpload(apkUploadTask) }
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

            // Durable background Icon upload card (supports Pause/Resume/Cancel/Retry + background service)
            if (iconUploadTask != null) {
                BackgroundUploadLaneSection(
                    task = iconUploadTask,
                    tagPrefix = "form_icon",
                    onPause = { onPauseUpload(iconUploadTask.taskId) },
                    onResume = { onResumeUpload(iconUploadTask.taskId, iconUploadTask.fileName) },
                    onCancel = { onCancelUpload(iconUploadTask.taskId) },
                    onDismiss = { onDismissUpload(iconUploadTask) }
                )
            }

            // Durable background Screenshots upload card (supports per-screenshot Pause/Resume/Cancel/Retry + background service)
            if (screenshotsUploadTask != null) {
                BackgroundUploadLaneSection(
                    task = screenshotsUploadTask,
                    tagPrefix = "form_shots",
                    onPause = { onPauseUpload(screenshotsUploadTask.taskId) },
                    onResume = { onResumeUpload(screenshotsUploadTask.taskId, screenshotsUploadTask.displayTitle) },
                    onCancel = { onCancelUpload(screenshotsUploadTask.taskId) },
                    onDismiss = { onDismissUpload(screenshotsUploadTask) }
                )
            }
        }
    }
}

@Composable
private fun BackgroundUploadLaneSection(
    task: UploadTaskEntity,
    tagPrefix: String,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val status = task.statusEnum()
    val type = task.taskTypeEnum()

    val typeTitle = when (type) {
        UploadTaskType.APK -> task.fileName
        UploadTaskType.ICON -> "${stringResource(R.string.upload_type_icon)} • ${task.fileName}"
        UploadTaskType.SCREENSHOTS -> stringResource(
            R.string.upload_type_screenshots,
            task.completedItemsCount.coerceAtMost(task.totalItemsCount.coerceAtLeast(1)),
            task.totalItemsCount.coerceAtLeast(1)
        )
    }

    val pendingLocalThumbnails = remember(task.mediaItemsSerialized, task.completedItemsCount) {
        if (type == UploadTaskType.APK) {
            emptyList()
        } else {
            StagedMediaEntry.parseAll(task.mediaItemsSerialized)
                .drop(task.completedItemsCount.coerceAtLeast(0))
                .mapNotNull { entry ->
                    if (entry.filePath.startsWith("__done__")) null
                    else File(entry.filePath).takeIf { it.exists() }
                }
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (type == UploadTaskType.ICON && pendingLocalThumbnails.isNotEmpty()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(pendingLocalThumbnails.first())
                            .size(128)
                            .build(),
                        contentDescription = task.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                    )
                } else {
                    Icon(
                        imageVector = when {
                            status == UploadStatus.COMPLETED || status == UploadStatus.PUBLISHED ->
                                Icons.Filled.CheckCircle
                            type == UploadTaskType.ICON -> Icons.Filled.Image
                            type == UploadTaskType.SCREENSHOTS -> Icons.Filled.PhotoLibrary
                            else -> Icons.Filled.Android
                        },
                        contentDescription = null,
                        tint = if (status == UploadStatus.COMPLETED || status == UploadStatus.PUBLISHED) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = typeTitle,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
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
                        },
                        fontWeight = FontWeight.Medium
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

            if (type == UploadTaskType.SCREENSHOTS &&
                pendingLocalThumbnails.isNotEmpty() &&
                status != UploadStatus.COMPLETED &&
                status != UploadStatus.PUBLISHED
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(pendingLocalThumbnails, key = { it.absolutePath }) { file ->
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(file)
                                .size(192)
                                .build(),
                            contentDescription = file.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 52.dp, height = 74.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                        )
                    }
                }
            }

            if (status == UploadStatus.QUEUED ||
                status == UploadStatus.UPLOADING ||
                status == UploadStatus.PAUSED ||
                status == UploadStatus.PUBLISHING
            ) {
                if (status == UploadStatus.QUEUED ||
                    status == UploadStatus.PUBLISHING ||
                    (status == UploadStatus.UPLOADING && task.totalBytes <= 0L)
                ) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { task.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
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

                Text(
                    text = stringResource(R.string.upload_bg_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (status == UploadStatus.PAUSED) {
                        Button(
                            onClick = onResume,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("${tagPrefix}_resume_upload_button")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_resume))
                        }
                    } else if ((status == UploadStatus.UPLOADING || status == UploadStatus.QUEUED) &&
                        task.supportsPauseResume
                    ) {
                        OutlinedButton(
                            onClick = onPause,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("${tagPrefix}_pause_upload_button")
                        ) {
                            Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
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
                            .testTag("${tagPrefix}_cancel_upload_button")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_cancel_download))
                    }
                }
            } else if (status == UploadStatus.FAILED) {
                val friendlyStorageMsg = when (task.errorHttpCode) {
                    404 -> stringResource(R.string.form_storage_not_enabled)
                    403 -> stringResource(R.string.form_storage_permission_denied)
                    413 -> stringResource(R.string.form_storage_apk_too_large)
                    401 -> stringResource(R.string.form_storage_auth_expired)
                    else -> stringResource(R.string.form_storage_error_hint, task.errorMessage)
                }
                Text(
                    text = friendlyStorageMsg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onResume,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("${tagPrefix}_retry_upload_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_retry))
                    }
                    OutlinedButton(
                        onClick = onCancel,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_cancel_download))
                    }
                }
            }
        }
    }
}
