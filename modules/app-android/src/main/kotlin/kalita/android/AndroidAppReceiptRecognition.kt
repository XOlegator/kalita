// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.agent.api.HttpVisionTransport
import kalita.agent.api.ReceiptImage
import kalita.agent.api.ReceiptPrompt
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptRecognizer
import kalita.agent.api.RecognitionException
import kalita.agent.api.RecognitionTarget
import kalita.agent.api.RecognizerConfig
import kalita.agent.api.SerbianFiscalReceiptClient
import kalita.agent.api.VisionProvider
import kalita.agent.api.VisionTransport
import kalita.presentation.AndroidWorkflowStrings
import kalita.presentation.AppStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

private const val RECOGNIZER_PROVIDER = "receipt-ai|provider"
private const val RECOGNIZER_URL = "receipt-ai|baseUrl"
private const val RECOGNIZER_MODEL = "receipt-ai|model"
private const val RECOGNIZER_KEY = "receipt-ai|apiKey"

/** The saved recognition settings; `null` until a key has been entered. */
fun AndroidAppController.recognizerConfig(): RecognizerConfig? {
    val provider =
        secretStore.get(RECOGNIZER_PROVIDER)?.let { name ->
            VisionProvider.entries.firstOrNull { it.name == name }
        }
    val key = secretStore.get(RECOGNIZER_KEY)?.takeIf { it.isNotBlank() }
    return if (provider == null || key == null) {
        null
    } else {
        RecognizerConfig(
            provider,
            secretStore.get(RECOGNIZER_URL)?.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl,
            secretStore.get(RECOGNIZER_MODEL)?.takeIf { it.isNotBlank() } ?: provider.defaultModel,
            key,
        )
    }
}

fun AndroidAppController.saveRecognizerConfig(config: RecognizerConfig) {
    secretStore.put(RECOGNIZER_PROVIDER, config.provider.name)
    secretStore.put(RECOGNIZER_URL, config.baseUrl.trim())
    secretStore.put(RECOGNIZER_MODEL, config.model.trim())
    secretStore.put(RECOGNIZER_KEY, config.apiKey.trim())
}

/**
 * Sends the photographed receipt [images] to the configured vision model and stores the answer as a
 * pending proposal — the review window then opens on it like on any agent's proposal. Nothing is written
 * to the database here. The failure text is meant to be shown to the person as it is.
 */
suspend fun AndroidAppController.recognizeReceipt(images: List<ReceiptImage>): Result<ReceiptProposal> =
    withContext(ioDispatcher) {
        val config = recognizerConfig()
        val dataset = (state.value as? AndroidAppState.Ready)?.dataset
        when {
            config == null ->
                Result.failure(RecognitionException(AndroidWorkflowStrings.CAPTURE_KEY_NOT_CONFIGURED))
            dataset == null -> Result.failure(RecognitionException(AppStrings.NO_DATABASE_OPEN))
            else -> {
                val context = currentCoroutineContext()
                wrapRecognitionResult {
                    val directory = receiptDirectory()
                    val transport =
                        VisionTransport { url, headers, body ->
                            context.ensureActive()
                            visionTransport.post(url, headers, body).also { context.ensureActive() }
                        }
                    runInterruptible {
                        receiptRecognizer(directory, images, context::ensureActive, transport)
                            .recognize(images, config, RecognitionTarget(dataset, directory, "android"))
                    }
                }
            }
        }
    }

/** The instruction to paste into a chat app (with the photos attached there) — the no-key path. */
fun AndroidAppController.manualReceiptPrompt(imageCount: Int): String? =
    (state.value as? AndroidAppState.Ready)?.dataset?.let { ReceiptPrompt.manual(it, imageCount) }

suspend fun AndroidAppController.importSerbianQr(
    url: String,
    images: List<ReceiptImage>,
): Result<ReceiptProposal> =
    withContext(ioDispatcher) {
        val dataset = (state.value as? AndroidAppState.Ready)?.dataset
        if (dataset == null) {
            Result.failure(RecognitionException(AppStrings.NO_DATABASE_OPEN))
        } else {
            val context = currentCoroutineContext()
            runCatching {
                val directory = receiptDirectory()
                val input = runInterruptible { SerbianFiscalReceiptClient().verify(url) }
                context.ensureActive()
                receiptRecognizer(directory, images, context::ensureActive)
                    .importInput(input, dataset, directory, "android")
            }.also { result ->
                result.exceptionOrNull()?.let { err -> if (err is CancellationException) throw err }
            }
        }
    }

/** The model's pasted answer → a pending proposal, exactly as if the service had been called. */
suspend fun AndroidAppController.importRecognizedReply(
    text: String,
    images: List<ReceiptImage> = emptyList(),
): Result<ReceiptProposal> =
    withContext(ioDispatcher) {
        val dataset = (state.value as? AndroidAppState.Ready)?.dataset
        if (dataset == null) {
            Result.failure(RecognitionException(AppStrings.NO_DATABASE_OPEN))
        } else {
            val context = currentCoroutineContext()
            wrapRecognitionResult {
                val directory = receiptDirectory()
                receiptRecognizer(directory, images, context::ensureActive)
                    .importReply(text, dataset, directory, "android")
            }
        }
    }

private inline fun wrapRecognitionResult(block: () -> ReceiptProposal): Result<ReceiptProposal> =
    runCatching(block)
        .also { result ->
            result.exceptionOrNull()?.let { err -> if (err is CancellationException) throw err }
        }.recoverCatching { err ->
            if (err is RecognitionException) {
                throw err
            } else {
                throw RecognitionException(err.message ?: err.javaClass.simpleName, err)
            }
        }

private fun AndroidAppController.receiptRecognizer(
    directory: File,
    images: List<ReceiptImage>,
    ensureActive: () -> Unit,
    transport: VisionTransport = HttpVisionTransport,
) = ReceiptRecognizer(transport) { store, proposal ->
    val frames = ReceiptFrameStore(directory)
    frames.publishing(proposal.id) {
        ensureActive()
        frames.save(proposal.id, images)
        runCatching {
            beforeReceiptPublication()
            ensureActive()
            store.addNew(proposal)
        }.onFailure {
            if (images.isNotEmpty()) frames.delete(proposal.id)
        }.getOrThrow()
    }
}
