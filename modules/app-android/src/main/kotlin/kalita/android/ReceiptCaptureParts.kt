// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kalita.agent.api.RecognizerConfig
import kalita.agent.api.VisionProvider
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AndroidWorkflowStrings
import kalita.presentation.Strings
import kotlinx.coroutines.withContext
import java.io.File

private const val GRID_COLUMNS = 3
private const val THUMBNAIL_ROW_HEIGHT_DP = 136

internal data class ReceiptCaptureBodyCallbacks(
    val onLaunchCamera: () -> Unit,
    val onPickGallery: () -> Unit,
    val onShowSettings: () -> Unit,
    val onRemoveFrame: (String) -> Unit,
    val onSerbianQr: () -> Unit,
    val onSendToChat: () -> Unit,
    val onPasteFromClipboard: () -> Unit,
)

internal data class ReceiptCaptureBodyState(
    val config: RecognizerConfig?,
    val frames: List<String>,
    val busy: Boolean,
    val error: String?,
)

@Composable
internal fun ReceiptCaptureBody(
    body: ReceiptCaptureBodyState,
    callbacks: ReceiptCaptureBodyCallbacks,
    dispatchers: AppDispatchers,
    modifier: Modifier = Modifier,
) {
    val (config, frames, busy, error) = body
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (config == null) {
            Text(
                AndroidUiStrings.CAPTURE_NO_KEY_HINT,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = callbacks.onShowSettings,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(AndroidUiStrings.CAPTURE_CONFIGURE_KEY) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = callbacks.onLaunchCamera,
                enabled = !busy && frames.size < MAX_FRAMES,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            ) { Text("📷 ${AndroidUiStrings.CAPTURE_TAKE_PHOTO}") }
            OutlinedButton(
                onClick = callbacks.onPickGallery,
                enabled = !busy && frames.size < MAX_FRAMES,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            ) { Text("🖼 ${AndroidUiStrings.CAPTURE_FROM_GALLERY}") }
        }
        ReceiptCaptureFramesSection(frames, busy, callbacks.onRemoveFrame, dispatchers)
        ReceiptCaptureGuidanceSection(frames.isNotEmpty(), busy, error, callbacks)
    }
}

@Composable
private fun ReceiptCaptureGuidanceSection(
    hasFrames: Boolean,
    busy: Boolean,
    error: String?,
    callbacks: ReceiptCaptureBodyCallbacks,
) {
    HorizontalDivider()
    Text(AndroidWorkflowStrings.CAPTURE_QR_TITLE, style = MaterialTheme.typography.titleSmall)
    Text(
        AndroidWorkflowStrings.CAPTURE_QR_DESC,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(
        onClick = callbacks.onSerbianQr,
        enabled = !busy && hasFrames,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) { Text(AndroidWorkflowStrings.CAPTURE_QR_BUTTON) }
    HorizontalDivider()
    Text(AndroidUiStrings.CAPTURE_MANUAL_SECTION, style = MaterialTheme.typography.titleSmall)
    Text(
        AndroidWorkflowStrings.CAPTURE_MANUAL_STEPS,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(
        onClick = callbacks.onSendToChat,
        enabled = !busy && hasFrames,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) { Text(AndroidUiStrings.CAPTURE_SHARE_PROMPT) }
    OutlinedButton(
        onClick = callbacks.onPasteFromClipboard,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) { Text(AndroidUiStrings.CAPTURE_PASTE_REPLY) }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Text(
        AndroidWorkflowStrings.CAPTURE_PRIVACY_NOTE,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun ReceiptCaptureFramesSection(
    frames: List<String>,
    busy: Boolean,
    onRemove: (String) -> Unit,
    dispatchers: AppDispatchers,
) {
    if (frames.isEmpty()) {
        Text(
            AndroidWorkflowStrings.captureInstructions(MAX_FRAMES),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Text(AndroidWorkflowStrings.captureFramesHeader(frames.size), style = MaterialTheme.typography.labelLarge)
        val rows = (frames.size + 2) / GRID_COLUMNS
        LazyVerticalGrid(
            columns = GridCells.Fixed(GRID_COLUMNS),
            modifier = Modifier.fillMaxWidth().height((rows * THUMBNAIL_ROW_HEIGHT_DP).dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            userScrollEnabled = false,
        ) {
            items(frames.toList(), key = { it }) { frame ->
                FrameThumbnail(frame, enabled = !busy, dispatchers = dispatchers, onRemove = { onRemove(frame) })
            }
        }
    }
}

@Composable
private fun FrameThumbnail(
    frame: String,
    enabled: Boolean,
    dispatchers: AppDispatchers,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, frame) {
        value = withContext(dispatchers.io) { ReceiptImagePrep.thumbnail(context, frame.toUri())?.asImageBitmap() }
    }
    Box(modifier = Modifier.size(128.dp)) {
        bitmap?.let {
            Image(
                it,
                contentDescription = AndroidWorkflowStrings.CAPTURE_FRAME_DESC,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } ?: CircularProgressIndicator(modifier = Modifier.align(Alignment.Center).size(24.dp))
        TextButton(onClick = onRemove, enabled = enabled, modifier = Modifier.align(Alignment.TopEnd)) { Text("✕") }
    }
}

internal suspend fun sendReceiptFramesToApp(
    context: Context,
    dispatchers: AppDispatchers,
    snapshot: List<String>,
    prompt: String,
) {
    val uris = withContext(dispatchers.io) { shareableUris(context, snapshot) }
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Kalita receipt prompt", prompt))
    val intent =
        Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = if (uris.isEmpty()) "text/plain" else "image/*"
            putExtra(Intent.EXTRA_TEXT, prompt)
            if (uris.size == 1) {
                putExtra(Intent.EXTRA_STREAM, uris[0])
            } else if (uris.size > 1) {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    context.startActivity(Intent.createChooser(intent, AndroidWorkflowStrings.CAPTURE_CHOOSER_TITLE))
}

private fun shareableUris(
    context: Context,
    frames: List<String>,
): List<Uri> {
    val dir = File(context.cacheDir, "receipt-shots").apply { mkdirs() }
    dir.listFiles { f -> f.name.startsWith("share-") }?.forEach { it.delete() }
    return frames.mapIndexed { i, frame ->
        val file = File(dir, "share-${i + 1}.jpg")
        file.writeBytes(ReceiptImagePrep.prepare(context, frame.toUri()).bytes)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }
}

internal fun readClipboard(context: Context): String {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    return cm.primaryClip
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.coerceToText(context)
        ?.toString()
        .orEmpty()
}

@Composable
internal fun RecognizerSettingsDialog(
    current: RecognizerConfig?,
    onDismiss: () -> Unit,
    onSave: (RecognizerConfig) -> Unit,
) {
    var provider by remember { mutableStateOf(current?.provider ?: VisionProvider.Anthropic) }
    var baseUrl by remember { mutableStateOf(current?.baseUrl ?: provider.defaultBaseUrl) }
    var model by remember { mutableStateOf(current?.model ?: provider.defaultModel) }

    // The secure text field API is state-based; masking and the password keyboard come built in.
    val key = rememberTextFieldState(initialText = current?.apiKey.orEmpty())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AndroidWorkflowStrings.CAPTURE_DIALOG_TITLE) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RecognizerProviderSelector(provider) { p ->
                    provider = p
                    baseUrl = p.defaultBaseUrl
                    model = p.defaultModel
                }
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text(AndroidWorkflowStrings.CAPTURE_API_URL) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text(AndroidWorkflowStrings.CAPTURE_MODEL) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedSecureTextField(
                    state = key,
                    label = { Text(AndroidWorkflowStrings.CAPTURE_API_KEY) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    AndroidWorkflowStrings.CAPTURE_API_KEY_HINT,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(RecognizerConfig(provider, baseUrl.trim(), model.trim(), key.text.toString().trim()))
                },
                enabled = key.text.isNotBlank() && model.isNotBlank() && baseUrl.isNotBlank(),
            ) { Text(Strings.SAVE) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    )
}

@Composable
private fun RecognizerProviderSelector(
    selected: VisionProvider,
    onSelect: (VisionProvider) -> Unit,
) {
    for (p in VisionProvider.entries) {
        FilterChip(selected = selected == p, onClick = { if (selected != p) onSelect(p) }, label = { Text(p.label) })
    }
}
