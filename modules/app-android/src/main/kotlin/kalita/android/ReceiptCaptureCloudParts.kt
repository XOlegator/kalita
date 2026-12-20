// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kalita.core.Account
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AndroidWorkflowStrings
import kalita.presentation.CompanionFormatStrings
import kalita.presentation.CompanionStrings
import kalita.sync.CloudReceiptUploadFrame
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private const val TEAL_ACCENT_DARK = 0xFF4EA8A6L
private const val TEAL_ACCENT_LIGHT = 0xFF006A68L
private const val ONLINE_BADGE_DARK_BG = 0xFF1E3A2AL
private const val ONLINE_BADGE_DARK_FG = 0xFF81C784L
private const val ONLINE_BADGE_LIGHT_BG = 0xFFE3F4E7L
private const val ONLINE_BADGE_LIGHT_FG = 0xFF1B5E20L

data class CloudCaptureContext(
    val remoteInboxFolder: String,
    val online: Boolean,
    val pendingOnServerCount: Int,
    val processedOnServerCount: Int,
    val processedBytes: Long,
    val accounts: List<Account>,
)

internal data class CloudCaptureFormState(
    val frames: List<String>,
    val totalCompressedBytes: Long,
    val selectedAccountId: Long?,
    val note: String,
    val busy: Boolean,
    val error: String?,
    val statusBanner: String?,
)

internal data class CloudCaptureCallbacks(
    val onLaunchCamera: () -> Unit,
    val onPickGallery: () -> Unit,
    val onRemoveFrame: (String) -> Unit,
    val onSelectAccount: (Long?) -> Unit,
    val onNoteChange: (String) -> Unit,
    val onOpenCloudQueue: () -> Unit,
)

@Composable
internal fun CaptureModeToggleBar(
    mode: CloudCaptureMode,
    busy: Boolean,
    onModeChange: (CloudCaptureMode) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        SegmentedButton(
            selected = mode == CloudCaptureMode.CLOUD,
            onClick = { onModeChange(CloudCaptureMode.CLOUD) },
            enabled = !busy,
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
        ) {
            Text("☁️ ${CompanionStrings.TAB_TO_CLOUD}", maxLines = 1)
        }
        SegmentedButton(
            selected = mode == CloudCaptureMode.RECOGNIZE,
            onClick = { onModeChange(CloudCaptureMode.RECOGNIZE) },
            enabled = !busy,
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
        ) {
            Text("✨ ${CompanionStrings.TAB_RECOGNIZE}", maxLines = 1)
        }
    }
}

@Composable
internal fun CloudReceiptCaptureBody(
    ctx: CloudCaptureContext,
    form: CloudCaptureFormState,
    callbacks: CloudCaptureCallbacks,
    dispatchers: AppDispatchers,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CloudPathStatusCard(ctx.remoteInboxFolder, ctx.online)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = callbacks.onLaunchCamera,
                enabled = !form.busy && form.frames.size < MAX_FRAMES,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
            ) { Text("📷 ${AndroidUiStrings.CAPTURE_TAKE_PHOTO}") }
            OutlinedButton(
                onClick = callbacks.onPickGallery,
                enabled = !form.busy && form.frames.size < MAX_FRAMES,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
            ) { Text("🖼 ${AndroidUiStrings.CAPTURE_FROM_GALLERY}") }
        }
        CloudFramesHeaderRow(form.frames.size, form.totalCompressedBytes)
        ReceiptCaptureFramesSection(form.frames, form.busy, callbacks.onRemoveFrame, dispatchers)
        if (form.frames.size < MAX_FRAMES) {
            OutlinedButton(
                onClick = callbacks.onLaunchCamera,
                enabled = !form.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("+ ${CompanionStrings.CAPTURE_LONG_RECEIPT_ADD.replace('\n', ' ')}") }
        }
        CloudAgentHintCard(ctx.accounts, form, callbacks)
        CloudQueueLinkCard(ctx, callbacks.onOpenCloudQueue)
        form.statusBanner?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        }
        form.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun CloudPathStatusCard(
    remoteInboxFolder: String,
    online: Boolean,
) {
    val dark = isSystemInDarkTheme()
    val accent = Color(if (dark) TEAL_ACCENT_DARK else TEAL_ACCENT_LIGHT)
    val badgeBg =
        if (online) {
            Color(if (dark) ONLINE_BADGE_DARK_BG else ONLINE_BADGE_LIGHT_BG)
        } else {
            MaterialTheme.colorScheme.errorContainer
        }
    val badgeFg =
        if (online) {
            Color(if (dark) ONLINE_BADGE_DARK_FG else ONLINE_BADGE_LIGHT_FG)
        } else {
            MaterialTheme.colorScheme.onErrorContainer
        }
    val todayPath = "$remoteInboxFolder/${LocalDate.now()}/"
    Surface(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("📁 $todayPath", style = MaterialTheme.typography.labelLarge, color = accent)
                Text(
                    CompanionStrings.groupLabel("HH-MM-SS_rNN"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(color = badgeBg, shape = RoundedCornerShape(12.dp)) {
                val dot = if (online) "● ${CompanionStrings.STATUS_ONLINE}" else "● ${CompanionStrings.STATUS_OFFLINE}"
                Text(
                    dot,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeFg,
                )
            }
        }
    }
}

@Composable
private fun CloudFramesHeaderRow(
    frameCount: Int,
    totalBytes: Long,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            CompanionStrings.framesHeader(frameCount, MAX_FRAMES),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (totalBytes > 0L) {
            Text(
                CompanionFormatStrings.compressedSize(CompanionStrings.formatByteSize(totalBytes)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CloudAgentHintCard(
    accounts: List<Account>,
    form: CloudCaptureFormState,
    callbacks: CloudCaptureCallbacks,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                CompanionStrings.CAPTURE_HINT_TITLE,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                CompanionStrings.CAPTURE_HINT_ACCOUNT,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = form.selectedAccountId == null,
                    onClick = { callbacks.onSelectAccount(null) },
                    enabled = !form.busy,
                    label = { Text(CompanionStrings.CAPTURE_HINT_NO_ACCOUNT) },
                )
                for (account in accounts.filter { !it.deleted && it.closedOn == null }) {
                    FilterChip(
                        selected = form.selectedAccountId == account.id,
                        onClick = { callbacks.onSelectAccount(account.id) },
                        enabled = !form.busy,
                        label = { Text(account.name ?: "id:${account.id}") },
                    )
                }
            }
            Text(
                CompanionStrings.CAPTURE_HINT_NOTE,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // The hint is a prompt for what to type: hide it as soon as the field is focused,
            // not only once typing starts.
            var noteFocused by remember { mutableStateOf(false) }
            OutlinedTextField(
                value = form.note,
                onValueChange = callbacks.onNoteChange,
                enabled = !form.busy,
                singleLine = true,
                placeholder = { if (!noteFocused) Text(CompanionStrings.CAPTURE_HINT_NOTE_PLACEHOLDER) },
                modifier = Modifier.fillMaxWidth().onFocusChanged { noteFocused = it.isFocused },
            )
        }
    }
}

@Composable
private fun CloudQueueLinkCard(
    ctx: CloudCaptureContext,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "☁️ ${CompanionFormatStrings.pendingSummary(ctx.pendingOnServerCount)}",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    CompanionFormatStrings.processedLink(
                        ctx.processedOnServerCount,
                        CompanionStrings.formatByteSize(ctx.processedBytes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun CloudCaptureFooter(
    frameCount: Int,
    online: Boolean,
    busy: Boolean,
    onSaveAndClose: () -> Unit,
    onSaveAndNext: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val label =
            if (online) {
                CompanionFormatStrings.saveToCloud(frameCount)
            } else {
                CompanionFormatStrings.queueOffline(frameCount)
            }
        Button(
            onClick = onSaveAndClose,
            enabled = !busy && frameCount > 0,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Text("☁️ $label")
            }
        }
        OutlinedButton(
            onClick = onSaveAndNext,
            enabled = !busy && frameCount > 0,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(CompanionStrings.CAPTURE_SAVE_AND_NEXT)
        }
    }
}

@Composable
internal fun CloudCaptureSection(
    hooks: CloudCaptureHooks,
    env: CaptureBodyEnv,
    onLaunchCamera: () -> Unit,
    onPickGallery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = env.ui
    val frames = ui.frames
    val approxBytes = remember(frames.toList()) { estimateFramesBytes(env.context, frames) }
    Column(modifier = modifier) {
        CloudReceiptCaptureBody(
            ctx = hooks.context,
            form =
                CloudCaptureFormState(
                    frames = frames,
                    totalCompressedBytes = approxBytes,
                    selectedAccountId = ui.selectedAccountId,
                    note = ui.note,
                    busy = ui.busy,
                    error = ui.error,
                    statusBanner = ui.statusBanner,
                ),
            callbacks =
                CloudCaptureCallbacks(
                    onLaunchCamera = onLaunchCamera,
                    onPickGallery = onPickGallery,
                    onRemoveFrame = { frames -= it },
                    onSelectAccount = { ui.selectedAccountId = it },
                    onNoteChange = { ui.note = it },
                    onOpenCloudQueue = hooks.onOpenCloudReceipts,
                ),
            dispatchers = env.dispatchers,
            modifier = Modifier.weight(1f),
        )
        HorizontalDivider()
        CloudCaptureFooter(
            frameCount = frames.size,
            online = hooks.context.online,
            busy = ui.busy,
            onSaveAndClose = { saveToCloud(env, hooks, closeAfter = true) },
            onSaveAndNext = { saveToCloud(env, hooks, closeAfter = false) },
        )
    }
}

private fun saveToCloud(
    env: CaptureBodyEnv,
    hooks: CloudCaptureHooks,
    closeAfter: Boolean,
) {
    val ui = env.ui
    ui.error = null
    ui.statusBanner = null
    ui.busy = true
    val snapshot = ui.frames.toList()
    val accountId = ui.selectedAccountId
    val note = ui.note.trim().ifEmpty { null }
    env.scope.launch {
        val result =
            runCatching {
                val prepared =
                    withContext(env.dispatchers.io) {
                        snapshot.map {
                            val img = ReceiptImagePrep.prepare(env.context, it.toUri())
                            CloudReceiptUploadFrame(img.bytes, "jpg")
                        }
                    }
                hooks.onSaveToCloud(prepared, accountId, note)
            }
        ui.busy = false
        result
            .onSuccess { outcome ->
                ui.frames.clear()
                ui.note = ""
                if (closeAfter) {
                    hooks.onSavedClose(outcome)
                } else {
                    ui.statusBanner =
                        when (outcome) {
                            is CloudSaveOutcome.Uploaded -> CompanionStrings.CAPTURE_CLOUD_SAVED
                            is CloudSaveOutcome.Queued -> CompanionStrings.CAPTURE_CLOUD_QUEUED
                        }
                }
            }.onFailure { err -> ui.error = err.message ?: AndroidWorkflowStrings.CAPTURE_FAILED }
    }
}

private fun estimateFramesBytes(
    context: Context,
    frames: List<String>,
): Long =
    frames.sumOf { uriStr ->
        runCatching {
            context.contentResolver.openAssetFileDescriptor(uriStr.toUri(), "r")?.use { it.length } ?: 0L
        }.getOrDefault(0L).coerceAtLeast(0L)
    }
