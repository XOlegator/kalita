// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import kalita.agent.api.ReceiptProposal
import kalita.core.DuplicateCheckMode
import kalita.presentation.AndroidUiStrings
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

@Composable
internal fun ReadyOperationForm(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    ui: ReadyUiState,
    currentMode: OperationFormMode,
) {
    val inboxId = currentMode.inboxId
    if (inboxId != null) {
        InboxOperationFormPane(controller, state, inboxId) {
            ui.pendingInboxCount = controller.pendingInboxCount()
            ui.formMode = null
        }
        return
    }
    val formState by controller.operationForm.state.collectAsState()
    val onContinue: (() -> Boolean)? =
        if (currentMode.editId != null) {
            null
        } else {
            {
                val kind = formState.draft.typeId?.let { state.dataset.operationType(it)?.kind }
                ui.checkAndSave(null) { plan ->
                    val saved = submitManualOperation(controller, null, formState.draft, plan)
                    if (saved) controller.operationForm.newOperation(kind)
                    saved
                }
            }
        }
    key(currentMode.editId, currentMode.inboxId, currentMode.title) {
        AddOperationScreen(
            title = currentMode.title,
            dataset = state.dataset,
            formState = formState,
            callbacks =
                AddOperationCallbacks(
                    onFieldChange = controller.operationForm::updateField,
                    onSaveAndContinue = onContinue,
                    onSaveAndClose = {
                        ui.checkAndSave(currentMode.editId) { plan ->
                            val saved = submitManualOperation(controller, currentMode.editId, formState.draft, plan)
                            if (saved) ui.formMode = null
                            saved
                        }
                    },
                    onCancel = { ui.formMode = null },
                    onCheckDuplicates = { ui.showDuplicatePreview(currentMode.editId) },
                ),
        )
    }
}

@Composable
internal fun InboxOperationFormPane(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    inboxId: String,
    onDone: () -> Unit,
) {
    val formState by controller.operationForm.state.collectAsState()
    AddOperationScreen(
        title = Strings.EDIT_INBOX_DRAFT,
        dataset = state.dataset,
        formState = formState,
        callbacks =
            AddOperationCallbacks(
                onFieldChange = controller.operationForm::updateField,
                onSaveAndContinue = null,
                onSaveAndClose = {
                    val result = runCatching { controller.updateAgentInboxDraft(inboxId, formState.draft) }.getOrNull()
                    val saved = result?.get("ok")?.jsonPrimitive?.booleanOrNull == true
                    if (saved) onDone()
                    saved
                },
                onCancel = onDone,
                onCheckDuplicates = null,
            ),
    )
}

@Composable
internal fun UnifiedReceiptReviewPane(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    receipt: ReceiptProposal,
    onFinished: () -> Unit,
    onLater: () -> Unit,
) {
    ReceiptReviewScreen(
        dataset = state.dataset,
        proposal = receipt,
        options =
            ReceiptReviewOptions(
                frames = controller.receiptFrames(receipt),
                readOnly = state.readOnly,
                checkOnSave = controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE,
                hasBankTx = controller.inboxHasBankTx(receipt.id),
            ),
        callbacks =
            ReceiptReviewCallbacks(
                onDeleteFrames = { controller.deleteReceiptFrames(receipt) },
                onCheck = { model -> controller.receiptDuplicateReport(model) },
                onPreview = { model -> controller.receiptDuplicateReport(model, includeIncompleteTotal = true) },
                onSave = { model, plan, matchedRowIds ->
                    controller.saveReceipt(model, plan, matchedRowIds).also { res ->
                        if (res is SubmitResult.Applied) onFinished()
                    }
                },
                onReject = { model, reason, ignoreBankTx ->
                    runCatching {
                        controller.rejectReceipt(receipt.copy(reviewDraft = model.reviewDraft()), reason, ignoreBankTx)
                        onFinished()
                    }
                },
                onLater = { model ->
                    controller.deferReceipt(model).also { res ->
                        if (res.isSuccess) onLater()
                    }
                },
            ),
    )
}

@Composable
internal fun ReadyReceiptReview(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    ui: ReadyUiState,
    receipt: ReceiptProposal,
    snoozedReceipts: MutableSet<String>,
) {
    UnifiedReceiptReviewPane(
        controller = controller,
        state = state,
        receipt = receipt,
        onFinished = {
            ui.pendingReceipts = controller.pendingReceipts()
            ui.pendingInboxCount = controller.pendingInboxCount()
            ui.showingReceipts = ui.pendingReceipts.any { it.id !in snoozedReceipts }
        },
        onLater = {
            ui.pendingReceipts = controller.pendingReceipts()
            ui.pendingInboxCount = controller.pendingInboxCount()
            snoozedReceipts += receipt.id
            ui.showingReceipts = false
        },
    )
}

@Composable
internal fun ReadyReceiptCapture(
    controller: AndroidAppController,
    onCancel: () -> Unit,
    onRecognized: (String) -> Unit,
) {
    val context = LocalContext.current
    var recognizerConfig by remember { mutableStateOf(controller.recognizerConfig()) }
    ReceiptCaptureScreen(
        config = recognizerConfig,
        callbacks =
            ReceiptCaptureCallbacks(
                onSaveConfig = { cfg ->
                    controller.saveRecognizerConfig(cfg)
                    recognizerConfig = controller.recognizerConfig()
                },
                onRecognize = { images -> controller.recognizeReceipt(images) },
                onRecognized = { proposal -> onRecognized(proposal.id) },
                onManualPrompt = { n -> controller.manualReceiptPrompt(n) },
                onImportReply = { text, images -> controller.importRecognizedReply(text, images) },
                onSerbianQr = { frames ->
                    val prepared =
                        withContext(controller.ioDispatcher) {
                            runCatching {
                                val uris = frames.map { it.toUri() }
                                val url =
                                    uris.firstNotNullOfOrNull { ReceiptQrDecoder.decode(context, it) }
                                        ?: throw IllegalArgumentException(
                                            AndroidUiStrings.QR_NOT_FOUND,
                                        )
                                url to uris.map { ReceiptImagePrep.prepare(context, it) }
                            }
                        }
                    prepared.fold(
                        onSuccess = { (url, images) -> controller.importSerbianQr(url, images) },
                        onFailure = { Result.failure(it) },
                    )
                },
                onCancel = onCancel,
            ),
    )
}

@Composable
internal fun ReadyDictionaryAndRates(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    nav: ReadyNavigationState,
) {
    if (nav.showingRates) {
        RatesScreen(
            data =
                RatesScreenData(
                    currencies = state.dataset.currencies,
                    rates = state.dataset.rates,
                    baseCurrencyId = state.dataset.detectBaseCurrency(),
                    readOnly = state.readOnly,
                    sourceName = controller.rateSourceName,
                ),
            onBack = { nav.showingRates = false },
            onLoad = { from, to -> controller.loadRates(from, to) },
        )
    } else {
        val dictionaryState by controller.dictionary.state.collectAsState()
        DictionaryScreen(
            state = dictionaryState,
            readOnly = state.readOnly,
            referenceCount = { kind, id ->
                controller.dictionary.operationReferenceCount(kind.toDictKind(), id)
            },
            baseCurrency = state.dataset.detectBaseCurrency() to (state.dataset.explicitBaseCurrency() != null),
            callbacks =
                buildDictionaryCallbacks(
                    controller = controller,
                    onBack = { nav.showingDictionary = false },
                    onOpenRates = { nav.showingRates = true },
                ),
        )
    }
}
