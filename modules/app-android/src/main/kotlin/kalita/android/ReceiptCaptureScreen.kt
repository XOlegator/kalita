// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kalita.agent.api.ReceiptImage
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.RecognizerConfig
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AndroidWorkflowStrings
import kalita.presentation.AppStrings
import kalita.presentation.Strings
import kalita.sync.CloudReceiptUploadFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal const val MAX_FRAMES = 10

data class CloudCaptureHooks(
    val context: CloudCaptureContext,
    val initialMode: CloudCaptureMode,
    val onSaveToCloud: suspend (
        frames: List<CloudReceiptUploadFrame>,
        accountId: Long?,
        note: String?,
    ) -> CloudSaveOutcome,
    val onSavedClose: (CloudSaveOutcome) -> Unit,
    val onOpenCloudReceipts: () -> Unit,
)

data class ReceiptCaptureCallbacks(
    val onSaveConfig: (RecognizerConfig) -> Unit,
    val onRecognize: suspend (List<ReceiptImage>) -> Result<ReceiptProposal>,
    val onRecognized: (ReceiptProposal) -> Unit,
    val onManualPrompt: (imageCount: Int) -> String?,
    val onImportReply: suspend (String, List<ReceiptImage>) -> Result<ReceiptProposal>,
    val onSerbianQr: suspend (List<String>) -> Result<ReceiptProposal>,
    val onCancel: () -> Unit,
    val cloudHooks: CloudCaptureHooks? = null,
)

internal class CaptureScreenState(
    val frames: SnapshotStateList<String>,
    initialMode: CloudCaptureMode,
) {
    var mode by mutableStateOf(initialMode)
    var cameraTarget by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var statusBanner by mutableStateOf<String?>(null)
    var selectedAccountId by mutableStateOf<Long?>(null)
    var note by mutableStateOf("")
    var showSettings by mutableStateOf(false)
}

/**
 * «Чек по фото»: take or pick one or several photos of one receipt, confirm, and either upload to
 * Nextcloud `receipt-inbox/` (companion mode) or recognize right on the device.
 */
@Composable
fun ReceiptCaptureScreen(
    config: RecognizerConfig?,
    callbacks: ReceiptCaptureCallbacks,
) {
    val dispatchers = remember { AppDispatchers() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val frames =
        rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
            mutableListOf<String>().toMutableStateList()
        }
    val initialMode = callbacks.cloudHooks?.initialMode ?: CloudCaptureMode.RECOGNIZE
    val ui = remember(frames) { CaptureScreenState(frames, initialMode) }
    val takePicture =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val target = ui.cameraTarget
            if (ok && target != null) {
                frames += target
            } else {
                target?.let {
                    runCatching { File(it.toUri().path.orEmpty()).delete() }
                        .onFailure { /* best-effort: an abandoned photo is only clutter on disk */ }
                }
            }
            ui.cameraTarget = null
        }
    val pickPhotos =
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_FRAMES)) { uris ->
            for (u in uris) if (frames.size < MAX_FRAMES && u.toString() !in frames) frames += u.toString()
        }
    val env =
        remember(
            frames,
            scope,
            dispatchers,
            ui,
            callbacks,
        ) { CaptureBodyEnv(context, scope, dispatchers, ui, callbacks) }
    val onLaunchCamera = { launchCameraForReceipt(context, ui, takePicture::launch) }
    val onPickGallery = {
        pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    ReceiptCaptureLayout(config, callbacks, env, onLaunchCamera, onPickGallery)
    if (ui.showSettings) {
        RecognizerSettingsDialog(config, { ui.showSettings = false }) {
            callbacks.onSaveConfig(it)
            ui.showSettings = false
        }
    }
}

@Composable
private fun ReceiptCaptureLayout(
    config: RecognizerConfig?,
    callbacks: ReceiptCaptureCallbacks,
    env: CaptureBodyEnv,
    onLaunchCamera: () -> Unit,
    onPickGallery: () -> Unit,
) {
    val ui = env.ui
    val frames = ui.frames
    Column(modifier = Modifier.fillMaxSize()) {
        CaptureHeaderBar(ui.busy, onSettings = { ui.showSettings = true }, onCancel = callbacks.onCancel)
        HorizontalDivider()
        val hooks = callbacks.cloudHooks
        if (hooks != null) {
            CaptureModeToggleBar(ui.mode, ui.busy) {
                ui.mode = it
                ui.error = null
                ui.statusBanner = null
            }
        }
        if (hooks != null && ui.mode == CloudCaptureMode.CLOUD) {
            CloudCaptureSection(hooks, env, onLaunchCamera, onPickGallery, Modifier.weight(1f))
        } else {
            ReceiptCaptureBody(
                body = ReceiptCaptureBodyState(config, frames, ui.busy, ui.error),
                callbacks = buildCaptureBodyCallbacks(env, onLaunchCamera, onPickGallery),
                dispatchers = env.dispatchers,
                modifier = Modifier.weight(1f),
            )
            HorizontalDivider()
            CaptureRecognizeFooter(config, env)
        }
    }
}

@Composable
private fun CaptureHeaderBar(
    busy: Boolean,
    onSettings: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(AndroidUiStrings.CAPTURE_TITLE, style = MaterialTheme.typography.titleLarge)
        Row {
            TextButton(onClick = onSettings, enabled = !busy) { Text(AndroidWorkflowStrings.CAPTURE_SETTINGS) }
            TextButton(onClick = onCancel, enabled = !busy) { Text(Strings.CANCEL) }
        }
    }
}

@Composable
private fun CaptureRecognizeFooter(
    config: RecognizerConfig?,
    env: CaptureBodyEnv,
) {
    val ui = env.ui
    Box(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
        Button(
            onClick = {
                runWithPreparedImages(
                    env,
                    AndroidWorkflowStrings.CAPTURE_FAILED,
                ) { images -> env.callbacks.onRecognize(images) }
            },
            enabled = !ui.busy && ui.frames.isNotEmpty() && config != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
            if (ui.busy) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(AndroidWorkflowStrings.CAPTURE_RECOGNIZING)
            } else {
                Text(
                    if (ui.frames.isEmpty()) {
                        AndroidUiStrings.CAPTURE_RECOGNIZE
                    } else {
                        AndroidUiStrings.recognizeCount(ui.frames.size)
                    },
                )
            }
        }
    }
}

internal data class CaptureBodyEnv(
    val context: Context,
    val scope: CoroutineScope,
    val dispatchers: AppDispatchers,
    val ui: CaptureScreenState,
    val callbacks: ReceiptCaptureCallbacks,
)

private fun buildCaptureBodyCallbacks(
    env: CaptureBodyEnv,
    onLaunchCamera: () -> Unit,
    onPickGallery: () -> Unit,
): ReceiptCaptureBodyCallbacks =
    ReceiptCaptureBodyCallbacks(
        onLaunchCamera = onLaunchCamera,
        onPickGallery = onPickGallery,
        onShowSettings = { env.ui.showSettings = true },
        onRemoveFrame = { frame -> env.ui.frames -= frame },
        onSerbianQr = { runSerbianQrCapture(env) },
        onSendToChat = { sendReceiptToChat(env) },
        onPasteFromClipboard = { pasteReplyFromClipboard(env) },
    )

private fun runSerbianQrCapture(env: CaptureBodyEnv) {
    env.ui.error = null
    env.ui.busy = true
    val snapshot = env.ui.frames.toList()
    env.scope.launch {
        val result = env.callbacks.onSerbianQr(snapshot)
        env.ui.busy = false
        result
            .onSuccess { proposal ->
                env.ui.frames.clear()
                env.callbacks.onRecognized(proposal)
            }.onFailure { env.ui.error = it.message ?: AndroidWorkflowStrings.CAPTURE_QR_FAILED }
    }
}

private fun sendReceiptToChat(env: CaptureBodyEnv) {
    env.ui.error = null
    val prompt = env.callbacks.onManualPrompt(env.ui.frames.size)
    if (prompt == null) {
        env.ui.error = AppStrings.NO_DATABASE_OPEN
    } else {
        env.ui.busy = true
        val snapshot = env.ui.frames.toList()
        env.scope.launch {
            val sent = runCatching { sendReceiptFramesToApp(env.context, env.dispatchers, snapshot, prompt) }
            env.ui.busy = false
            sent.onFailure { env.ui.error = it.message ?: AndroidWorkflowStrings.CAPTURE_OPEN_CHOOSER_FAILED }
        }
    }
}

private fun pasteReplyFromClipboard(env: CaptureBodyEnv) {
    env.ui.error = null
    val pasted = readClipboard(env.context)
    if (pasted.isBlank()) {
        env.ui.error = AndroidWorkflowStrings.CAPTURE_CLIPBOARD_EMPTY
    } else {
        runWithPreparedImages(env, AndroidWorkflowStrings.CAPTURE_REPLY_PARSE_FAILED) { images ->
            env.callbacks.onImportReply(pasted, images)
        }
    }
}

private fun runWithPreparedImages(
    env: CaptureBodyEnv,
    fallbackError: String,
    block: suspend (List<ReceiptImage>) -> Result<ReceiptProposal>,
) {
    val ui = env.ui
    ui.error = null
    ui.busy = true
    val snapshot = ui.frames.toList()
    env.scope.launch {
        val prepared =
            runCatching {
                withContext(env.dispatchers.io) { snapshot.map { ReceiptImagePrep.prepare(env.context, it.toUri()) } }
            }
        val result = prepared.fold(onSuccess = { block(it) }, onFailure = { Result.failure(it) })
        ui.busy = false
        result
            .onSuccess { proposal ->
                ui.frames.clear()
                env.callbacks.onRecognized(proposal)
            }.onFailure { ui.error = it.message ?: fallbackError }
    }
}

private fun launchCameraForReceipt(
    context: Context,
    ui: CaptureScreenState,
    launchCamera: (Uri) -> Unit,
) {
    val dir = File(context.cacheDir, "receipt-shots").apply { mkdirs() }
    val file = File.createTempFile("receipt", ".jpg", dir)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    ui.cameraTarget = uri.toString()
    launchCamera(uri)
}
