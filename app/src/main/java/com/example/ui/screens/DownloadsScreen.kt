package com.example.ui.screens

import android.widget.Toast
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Pause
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
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.system.PackageInstallerHelper
import com.example.ui.components.AppIconImage
import com.example.ui.components.InstallPermissionDialog
import com.example.ui.viewmodel.DownloadsViewModel
import com.example.util.FormatUtils
import java.io.File

@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onOpenAppDetail: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    var showInstallPermDialog by remember { mutableStateOf(false) }

    if (showInstallPermDialog) {
        InstallPermissionDialog(
            onOpenSettings = {
                showInstallPermDialog = false
                PackageInstallerHelper.openUnknownAppSourcesSettings(context)
            },
            onDismiss = { showInstallPermDialog = false }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = stringResource(R.string.downloads_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(12.dp))

        if (downloads.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.downloads_empty_title),
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.downloads_empty_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            val active = downloads.filter {
                it.statusEnum() == DownloadStatus.QUEUED || it.statusEnum() == DownloadStatus.DOWNLOADING
            }
            val paused = downloads.filter { it.statusEnum() == DownloadStatus.PAUSED }
            val completed = downloads.filter { it.statusEnum() == DownloadStatus.COMPLETED }
            val failed = downloads.filter { it.statusEnum() == DownloadStatus.FAILED }

            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (active.isNotEmpty()) {
                    item { GroupTitle(stringResource(R.string.downloads_section_active)) }
                    items(active, key = { "act_${it.appId}" }) { task ->
                        DownloadItemCard(
                            task = task,
                            onOpenApp = { onOpenAppDetail(task.appId) },
                            onPause = { viewModel.pause(task.appId) },
                            onResume = { viewModel.resume(task.appId) },
                            onCancel = { viewModel.cancel(task.appId) },
                            onInstall = {},
                            onRemove = { viewModel.remove(task) }
                        )
                    }
                }
                if (paused.isNotEmpty()) {
                    item { GroupTitle(stringResource(R.string.downloads_section_paused)) }
                    items(paused, key = { "paused_${it.appId}" }) { task ->
                        DownloadItemCard(
                            task = task,
                            onOpenApp = { onOpenAppDetail(task.appId) },
                            onPause = { viewModel.pause(task.appId) },
                            onResume = { viewModel.resume(task.appId) },
                            onCancel = { viewModel.cancel(task.appId) },
                            onInstall = {},
                            onRemove = { viewModel.remove(task) }
                        )
                    }
                }
                if (completed.isNotEmpty()) {
                    item { GroupTitle(stringResource(R.string.downloads_section_completed)) }
                    items(completed, key = { "done_${it.appId}" }) { task ->
                        DownloadItemCard(
                            task = task,
                            onOpenApp = { onOpenAppDetail(task.appId) },
                            onPause = {},
                            onResume = {},
                            onCancel = {},
                            onInstall = {
                                if (!PackageInstallerHelper.canRequestPackageInstalls(context)) {
                                    showInstallPermDialog = true
                                } else {
                                    PackageInstallerHelper.launchSystemInstaller(context, File(task.filePath))
                                        .onFailure { err ->
                                            Toast.makeText(
                                                context,
                                                err.localizedMessage ?: "APK missing",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                }
                            },
                            onRemove = { viewModel.remove(task) }
                        )
                    }
                }
                if (failed.isNotEmpty()) {
                    item { GroupTitle(stringResource(R.string.downloads_section_failed)) }
                    items(failed, key = { "fail_${it.appId}" }) { task ->
                        DownloadItemCard(
                            task = task,
                            onOpenApp = { onOpenAppDetail(task.appId) },
                            onPause = {},
                            onResume = { viewModel.resume(task.appId) },
                            onCancel = { viewModel.cancel(task.appId) },
                            onInstall = {},
                            onRemove = { viewModel.remove(task) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun DownloadItemCard(
    task: DownloadTaskEntity,
    onOpenApp: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onRemove: () -> Unit
) {
    val status = task.statusEnum()
    Card(
        onClick = onOpenApp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("download_card_${task.appId}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIconImage(
                    iconUrl = task.iconUrl,
                    appName = task.appName,
                    size = 48.dp,
                    cornerRadius = 12.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.appName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when (status) {
                            DownloadStatus.QUEUED -> stringResource(R.string.download_status_queued)
                            DownloadStatus.DOWNLOADING -> stringResource(R.string.download_status_downloading, task.progressPercent)
                            DownloadStatus.PAUSED -> stringResource(R.string.download_status_paused, task.progressPercent)
                            DownloadStatus.COMPLETED -> stringResource(R.string.download_status_completed)
                            DownloadStatus.FAILED -> task.errorMessage.ifBlank { stringResource(R.string.download_status_failed) }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status == DownloadStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (status == DownloadStatus.COMPLETED || status == DownloadStatus.FAILED) {
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier.testTag("remove_download_${task.appId}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = stringResource(R.string.downloads_clear_entry)
                        )
                    }
                }
            }

            if (status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PAUSED) {
                if (status == DownloadStatus.QUEUED || (status == DownloadStatus.DOWNLOADING && task.totalBytes <= 0L)) {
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
                            FormatUtils.formatBytes(task.bytesDownloaded),
                            FormatUtils.formatBytes(task.totalBytes)
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (status == DownloadStatus.DOWNLOADING && task.speedBytesPerSec > 0L) {
                        Text(
                            text = stringResource(
                                R.string.download_speed_eta,
                                FormatUtils.formatBytes(task.speedBytesPerSec),
                                FormatUtils.formatEta(task.etaSeconds)
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                        if (task.supportsRange) {
                            OutlinedButton(
                                onClick = onPause,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("pause_download_${task.appId}")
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
                                .testTag("cancel_download_${task.appId}")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_cancel_download))
                        }
                    }
                    DownloadStatus.PAUSED -> {
                        Button(
                            onClick = onResume,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("resume_download_${task.appId}")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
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
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_cancel_download))
                        }
                    }
                    DownloadStatus.COMPLETED -> {
                        Button(
                            onClick = onInstall,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("install_download_${task.appId}")
                        ) {
                            Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("${stringResource(R.string.btn_install)} (v${task.versionName})")
                        }
                    }
                    DownloadStatus.FAILED -> {
                        Button(
                            onClick = onResume,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("retry_download_${task.appId}")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.btn_retry_download))
                        }
                    }
                }
            }
        }
    }
}
