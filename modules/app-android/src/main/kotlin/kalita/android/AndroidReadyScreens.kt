// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import kalita.agent.api.ReceiptProposal
import kalita.core.Dataset
import kalita.core.DuplicateCheckMode
import kalita.presentation.AndroidUiStrings
import kalita.presentation.CompanionStrings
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
    key(currentMode.editId, currentMode.inboxId, currentMode.title) {
        AddOperationScreen(
            title = currentMode.title,
            dataset = state.dataset,
            formState = formState,
            callbacks =
                AddOperationCallbacks(
                    onFieldChange = controller.operationForm::updateField,
                    onSave = {
                        ui.checkAndSave(currentMode.editId) { plan ->
                            val outcome = submitManualOperation(controller, currentMode.editId, formState.draft, plan)
                            if (outcome.saved) {
                                ui.scrollToOperationId = outcome.operationId
                                ui.formMode = null
                            }
                            outcome.saved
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
                onSave = {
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

internal data class ReadyCaptureNav(
    val initialMode: CloudCaptureMode?,
    val onCancel: () -> Unit,
    val onRecognized: (String) -> Unit,
    val onOpenCloudReceipts: () -> Unit,
)

private data class CloudCaptureBuildArgs(
    val dataset: Dataset,
    val overview: CloudReceiptsOverview?,
    val initialMode: CloudCaptureMode,
    val onSavedClose: (CloudSaveOutcome) -> Unit,
    val onOpenCloudReceipts: () -> Unit,
)

@Composable
internal fun ReadyReceiptCapture(
    controller: AndroidAppController,
    dataset: Dataset,
    nav: ReadyCaptureNav,
) {
    val context = LocalContext.current
    var recognizerConfig by remember { mutableStateOf(controller.recognizerConfig()) }
    var overview by remember { mutableStateOf<CloudReceiptsOverview?>(null) }
    val isNextcloud = controller.isNextcloudSession()
    LaunchedEffect(isNextcloud) {
        if (isNextcloud) {
            overview = runCatching { controller.loadCloudReceiptsOverview() }.getOrNull()
        }
    }
    val cloudHooks =
        if (isNextcloud) {
            buildCloudCaptureHooks(
                controller = controller,
                args =
                    CloudCaptureBuildArgs(
                        dataset = dataset,
                        overview = overview,
                        initialMode = nav.initialMode ?: CloudCaptureMode.CLOUD,
                        onSavedClose = { outcome ->
                            val msg =
                                when (outcome) {
                                    is CloudSaveOutcome.Uploaded -> CompanionStrings.CAPTURE_CLOUD_SAVED
                                    is CloudSaveOutcome.Queued -> CompanionStrings.CAPTURE_CLOUD_QUEUED
                                }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            nav.onCancel()
                        },
                        onOpenCloudReceipts = nav.onOpenCloudReceipts,
                    ),
            )
        } else {
            null
        }
    ReceiptCaptureScreen(
        config = recognizerConfig,
        callbacks =
            ReceiptCaptureCallbacks(
                onSaveConfig = { cfg ->
                    controller.saveRecognizerConfig(cfg)
                    recognizerConfig = controller.recognizerConfig()
                },
                onRecognize = { images -> controller.recognizeReceipt(images) },
                onRecognized = { proposal -> nav.onRecognized(proposal.id) },
                onManualPrompt = { n -> controller.manualReceiptPrompt(n) },
                onImportReply = { text, images -> controller.importRecognizedReply(text, images) },
                onSerbianQr = { frames -> importSerbianQrFrames(controller, context, frames) },
                onCancel = nav.onCancel,
                cloudHooks = cloudHooks,
            ),
    )
}

private suspend fun importSerbianQrFrames(
    controller: AndroidAppController,
    context: android.content.Context,
    frames: List<String>,
): Result<ReceiptProposal> {
    val prepared =
        withContext(controller.ioDispatcher) {
            runCatching {
                val uris = frames.map { it.toUri() }
                val url =
                    uris.firstNotNullOfOrNull { ReceiptQrDecoder.decode(context, it) }
                        ?: throw IllegalArgumentException(AndroidUiStrings.QR_NOT_FOUND)
                url to uris.map { ReceiptImagePrep.prepare(context, it) }
            }
        }
    return prepared.fold(
        onSuccess = { (url, images) -> controller.importSerbianQr(url, images) },
        onFailure = { Result.failure(it) },
    )
}

@Composable
private fun buildCloudCaptureHooks(
    controller: AndroidAppController,
    args: CloudCaptureBuildArgs,
): CloudCaptureHooks {
    val context = LocalContext.current
    val remoteFolder =
        args.overview?.remoteInboxFolder
            ?: controller.activeNextcloudLocation
                ?.remotePath
                ?.trim('/')
                ?.substringBeforeLast('/', "")
                ?.let { if (it.isEmpty()) "/receipt-inbox" else "/$it/receipt-inbox" }
            ?: "/receipt-inbox"
    return CloudCaptureHooks(
        context =
            CloudCaptureContext(
                remoteInboxFolder = remoteFolder,
                online = args.overview?.online ?: false,
                pendingOnServerCount = args.overview?.pending?.size ?: 0,
                processedOnServerCount = args.overview?.processed?.size ?: 0,
                processedBytes = args.overview?.processed?.sumOf { it.totalBytes } ?: 0L,
                accounts = args.dataset.accounts,
            ),
        initialMode = args.initialMode,
        onSaveToCloud = { frames, accountId, note ->
            val accountHint = accountId?.let { args.dataset.account(it)?.name }
            val outcome = controller.saveOrQueueCloudReceipt(frames, accountHint, accountId, note)
            if (outcome is CloudSaveOutcome.Queued) {
                CloudReceiptUploadJobService.schedule(context)
            }
            outcome
        },
        onSavedClose = args.onSavedClose,
        onOpenCloudReceipts = args.onOpenCloudReceipts,
    )
}

@Composable
internal fun ReadyJournalPane(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    ui: ReadyUiState,
    env: ReadyHostEnv,
    actions: JournalScreenActions,
) {
    val journalState by controller.journal.state.collectAsState()
    JournalScreen(
        state =
            JournalScreenState(
                dataset = state.dataset,
                journalState = journalState,
                chips = ui.chips,
                readOnly = state.readOnly,
                syncStatus = env.syncStatus,
                syncing = env.syncing,
                pendingInboxCount = ui.pendingInboxCount,
                scrollToOperationId = ui.scrollToOperationId,
                localDatabaseCount = controller.listLocalDatabases().size,
                isNextcloud = controller.isNextcloudSession(),
            ),
        actions = actions,
    )
}

internal fun launchReceiptCapture(
    controller: AndroidAppController,
    ui: ReadyUiState,
    startCapturing: () -> Unit,
) {
    if (!controller.isNextcloudSession()) {
        ui.captureInitialMode = CloudCaptureMode.RECOGNIZE
        startCapturing()
    } else {
        val remembered = controller.rememberedCloudCaptureMode()
        if (remembered != null) {
            ui.captureInitialMode = remembered
            startCapturing()
        } else {
            ui.showCloudModeSheet = true
        }
    }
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
