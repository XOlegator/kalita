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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kalita.agent.api.RecognizerConfig
import kalita.agent.api.VisionProvider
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
                "Ключ сервиса не задан: можно читать чек через чат-приложение (блок «Без ключа» ниже) " +
                    "или настроить ключ.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = callbacks.onShowSettings,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text("Настроить ключ") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = callbacks.onLaunchCamera,
                enabled = !busy && frames.size < MAX_FRAMES,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            ) { Text("📷 Снять") }
            OutlinedButton(
                onClick = callbacks.onPickGallery,
                enabled = !busy && frames.size < MAX_FRAMES,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            ) { Text("🖼 Из галереи") }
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
    Text("Сербский фискальный чек", style = MaterialTheme.typography.titleSmall)
    Text(
        "Проверка по QR отправляет ссылку налоговой службе Сербии, но не отправляет снимки. " +
            "Если QR не читается или сервис недоступен, используйте распознавание ниже.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(
        onClick = callbacks.onSerbianQr,
        enabled = !busy && hasFrames,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) { Text("Проверить сербский QR") }
    HorizontalDivider()
    Text("Без ключа — через ваше чат-приложение", style = MaterialTheme.typography.titleSmall)
    Text(
        "1. Нажмите «Отправить снимки и инструкцию» и выберите приложение (Claude и т. п.). " +
            "Если приложение не приняло текст, он уже скопирован — вставьте его вручную. " +
            "2. Дождитесь ответа, скопируйте его целиком. 3. Нажмите «Вставить ответ» — " +
            "откроется обычное окно проверки.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(
        onClick = callbacks.onSendToChat,
        enabled = !busy && hasFrames,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) { Text("Отправить снимки и инструкцию") }
    OutlinedButton(
        onClick = callbacks.onPasteFromClipboard,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) { Text("Вставить ответ из буфера") }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Text(
        "Снимки отправляются выбранному вам сервису распознавания. " +
            "Записи в базу попадут только после вашей проверки.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ReceiptCaptureFramesSection(
    frames: List<String>,
    busy: Boolean,
    onRemove: (String) -> Unit,
    dispatchers: AppDispatchers,
) {
    if (frames.isEmpty()) {
        Text(
            "Сфотографируйте чек или выберите снимки из галереи. Длинный чек снимайте по частям сверху вниз, " +
                "чтобы соседние кадры немного перекрывались. Можно до $MAX_FRAMES кадров.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Text("Кадров: ${frames.size} — по порядку сверху вниз", style = MaterialTheme.typography.labelLarge)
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
                contentDescription = "Кадр чека",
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
    context.startActivity(Intent.createChooser(intent, "Отправить чек в…"))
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
    var key by remember { mutableStateOf(current?.apiKey.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Распознавание чеков") },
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
                    label = { Text("Адрес API") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Модель (с поддержкой изображений)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("Ключ API") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Ключ хранится в защищённом хранилище телефона. Подойдёт любой сервис, читающий изображения: " +
                        "Claude, OpenAI, OpenRouter и другие с OpenAI-совместимым API " +
                        "(модель без поддержки картинок, например текстовая DeepSeek, чек не прочитает).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(RecognizerConfig(provider, baseUrl.trim(), model.trim(), key.trim())) },
                enabled = key.isNotBlank() && model.isNotBlank() && baseUrl.isNotBlank(),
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
