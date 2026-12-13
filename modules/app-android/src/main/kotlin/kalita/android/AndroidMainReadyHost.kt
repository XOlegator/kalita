// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kalita.agent.api.ReceiptProposal
import kalita.core.JournalColumn
import kalita.core.SortKey
import kalita.presentation.AndroidScreenStrings
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AppStrings
import kalita.presentation.Strings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val DOUBLE_BACK_EXIT_DELAY_MS = 2000L

private data class CaptureHostState(
    val capturing: Boolean,
    val visibleReceipts: List<ReceiptProposal>,
    val onStopCapturing: () -> Unit,
    val onCapturingDone: (String) -> Unit,
)

private data class ReadyScreenParams(
    val controller: AndroidAppController,
    val state: AndroidAppState.Ready,
    val ui: ReadyUiState,
    val nav: ReadyNavigationState,
    val capture: CaptureHostState,
    val snoozedReceipts: MutableSet<String>,
)

@Composable
internal fun KalitaReadyHost(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    env: ReadyHostEnv,
) {
    check(LocalTranslationRevision.current >= 0L)
    val journalState by controller.journal.state.collectAsState()
    val ui =
        remember(state) {
            ReadyUiState(
                controller,
                state.dataset,
                controller.pendingReceipts(),
                controller.pendingInboxCount(),
            )
        }
    val nav = remember { ReadyNavigationState() }
    var capturing by rememberSaveable { mutableStateOf(false) }
    val visibleReceipts = ui.pendingReceipts.filter { it.id !in env.snoozedReceipts }
    val capture =
        CaptureHostState(
            capturing = capturing,
            visibleReceipts = visibleReceipts,
            onStopCapturing = { capturing = false },
            onCapturingDone = { proposalId ->
                capturing = false
                ui.recognizedId = proposalId
                env.snoozedReceipts -= proposalId
                ui.pendingReceipts = controller.pendingReceipts()
                ui.pendingInboxCount = controller.pendingInboxCount()
                ui.showingReceipts = true
            },
        )

    ReadyLaunchedEffects(controller, state, ui, capture, env)
    ReadyBackHandlers(ui, nav, env.snoozedReceipts, capture)

    val journalContent: @Composable () -> Unit = {
        val actions = rememberJournalActions(controller, ui, nav, env) { capturing = true }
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
                ),
            actions = actions,
        )
    }

    ReadyContentBody(ReadyScreenParams(controller, state, ui, nav, capture, env.snoozedReceipts), journalContent)
    ReadyOverlayDialogs(controller, state, ui, onNextReceipt = { capturing = true })
}

@Composable
private fun ReadyLaunchedEffects(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    ui: ReadyUiState,
    capture: CaptureHostState,
    env: ReadyHostEnv,
) {
    LaunchedEffect(ui.showingReceipts) {
        val id = ui.recognizedId
        if (!ui.showingReceipts && id != null) {
            ui.recognizedId = null
            if (controller.pendingReceipts().none { it.id == id }) ui.askNextReceipt = true
        }
    }
    LaunchedEffect(state) {
        if (capture.visibleReceipts.isNotEmpty()) ui.showingReceipts = true
        controller.journal.setSort(listOf(SortKey(JournalColumn.Date, descending = true)))
    }
    LaunchedEffect(env.receiptImportTick) {
        if (env.receiptImportTick > 0) {
            ui.pendingReceipts = controller.pendingReceipts()
            ui.pendingInboxCount = controller.pendingInboxCount()
            ui.showingReceipts = ui.pendingReceipts.any { it.id !in env.snoozedReceipts }
        }
    }
    // Once per open database, not per write: a sync re-publishes the state, which would loop.
    LaunchedEffect(Unit) { env.onSync() }
    LaunchedEffect(ui.chips) { controller.journal.applyFilter(ui.chips.toFilter()) }
}

@Composable
private fun rememberJournalActions(
    controller: AndroidAppController,
    ui: ReadyUiState,
    nav: ReadyNavigationState,
    env: ReadyHostEnv,
    onCaptureReceipt: () -> Unit,
): JournalScreenActions =
    JournalScreenActions(
        onChipsChange = { ui.chips = it },
        onSearchChange = controller.journal::setTextFilter,
        onShowDeletedChange = controller.journal::setShowDeleted,
        onExport = env.launchers.exportDatabase,
        onAddOperation = {
            controller.operationForm.newOperation()
            ui.formMode = OperationFormMode()
        },
        onOpenDetails = { row -> ui.detailRow = row },
        onEditOperation = { row ->
            ui.detailRow = null
            controller.operationForm.editOperation(draftFromOperation(row.operation))
            ui.formMode = OperationFormMode(editId = row.operation.id, title = Strings.EDIT_OPERATION)
        },
        onCopyOperation = { row ->
            controller.operationForm.editOperation(draftFromOperation(row.operation))
            ui.formMode = OperationFormMode(title = Strings.COPY_OPERATION)
        },
        onDeleteOperation = { id -> controller.softDeleteOperations(listOf(id)) },
        onRestoreOperation = { id -> controller.restoreOperations(listOf(id)) },
        onOpenSaldo = { ui.showingSaldo = true },
        onSync = env.onSync,
        onImportReceipt = env.launchers.importReceipt,
        onCaptureReceipt = onCaptureReceipt,
        onOpenDictionaries = { nav.showingDictionary = true },
        onOpenStatement = {
            nav.statementPendingOnly = false
            nav.showingStatement = true
        },
        onOpenInbox = { nav.showingInbox = true },
        onOpenRules = { nav.showingRules = true },
        onOpenMappings = { nav.showingMappings = true },
        onOpenReceiptRules = { nav.showingReceiptRules = true },
        onOpenDuplicateCheck = { ui.showingDuplicateCheck = true },
        onMoveToNextcloud = { ui.nextcloudSetup = NextcloudSetupMode.MoveToNextcloud },
        onOpenFromNextcloud = { ui.nextcloudSetup = NextcloudSetupMode.OpenFromNextcloud },
        onOpenLanguage = env.onOpenLanguage,
    )

@Composable
private fun ReadyBackHandlers(
    ui: ReadyUiState,
    nav: ReadyNavigationState,
    snoozedReceipts: MutableSet<String>,
    capture: CaptureHostState,
) {
    val noModalScreen = !ui.showingReceipts && !nav.showingDictionary && !ui.showingSaldo
    val atRootJournal = noModalScreen && ui.formMode == null && ui.detailRow == null

    BackHandler(enabled = ui.showingReceipts) {
        capture.visibleReceipts.firstOrNull()?.let { snoozedReceipts += it.id }
        ui.showingReceipts = false
    }
    BackHandler(enabled = !ui.showingReceipts && nav.showingDictionary) { nav.showingDictionary = false }
    BackHandler(enabled = !ui.showingReceipts && !nav.showingDictionary && ui.showingSaldo) { ui.showingSaldo = false }
    BackHandler(enabled = noModalScreen && ui.formMode != null) { ui.formMode = null }
    BackHandler(enabled = noModalScreen && ui.detailRow != null && ui.formMode == null) { ui.detailRow = null }
    BackHandler(enabled = !ui.showingReceipts && capture.capturing) { capture.onStopCapturing() }
    ReadySubScreenBackHandlers(ui, nav, atRootJournal)
}

@Composable
private fun ReadySubScreenBackHandlers(
    ui: ReadyUiState,
    nav: ReadyNavigationState,
    atRootJournal: Boolean,
) {
    val context = LocalContext.current
    var exitArmed by remember(ui) { mutableStateOf(false) }
    LaunchedEffect(exitArmed) {
        if (exitArmed) {
            delay(DOUBLE_BACK_EXIT_DELAY_MS)
            exitArmed = false
        }
    }
    BackHandler(enabled = atRootJournal) {
        if (exitArmed) {
            (context as ComponentActivity).finish()
        } else {
            exitArmed = true
            Toast.makeText(context, AndroidScreenStrings.BACK_AGAIN_TO_EXIT, Toast.LENGTH_SHORT).show()
        }
    }
    BackHandler(enabled = nav.showingStatement) { nav.showingStatement = false }
    BackHandler(enabled = nav.showingInbox && !nav.showingStatement) { nav.showingInbox = false }
    BackHandler(enabled = nav.showingRules) { nav.showingRules = false }
    BackHandler(enabled = nav.showingMappings) { nav.showingMappings = false }
    BackHandler(enabled = nav.showingReceiptRules) { nav.showingReceiptRules = false }
    BackHandler(enabled = ui.showingDuplicateCheck) { ui.showingDuplicateCheck = false }
}

@Composable
private fun ReadyContentBody(
    params: ReadyScreenParams,
    journalContent: @Composable () -> Unit,
) {
    val controller = params.controller
    val state = params.state
    val ui = params.ui
    val nav = params.nav
    val capture = params.capture
    if (renderReadyToolScreen(controller, state, ui, nav)) return
    val wide = isWideScreen()
    val mode = ui.formMode
    val activeDetail = ui.detailRow
    when {
        ui.showingReceipts && capture.visibleReceipts.isNotEmpty() ->
            ReadyReceiptReview(controller, state, ui, capture.visibleReceipts.first(), params.snoozedReceipts)
        capture.capturing -> ReadyReceiptCapture(controller, capture.onStopCapturing, capture.onCapturingDone)
        nav.showingDictionary -> ReadyDictionaryAndRates(controller, state, nav)
        ui.showingSaldo -> {
            val saldoState by controller.saldo.state.collectAsState()
            SaldoScreen(dataset = state.dataset, saldoState = saldoState) { ui.showingSaldo = false }
        }
        mode == null && activeDetail != null ->
            OperationDetailsScreen(
                dataset = state.dataset,
                row = activeDetail,
                readOnly = state.readOnly,
                onBack = { ui.detailRow = null },
                onEdit = {
                    ui.detailRow = null
                    controller.operationForm.editOperation(draftFromOperation(activeDetail.operation))
                    ui.formMode = OperationFormMode(editId = activeDetail.operation.id, title = Strings.EDIT_OPERATION)
                },
            )
        wide && mode != null ->
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) { journalContent() }
                VerticalDivider()
                Box(Modifier.weight(1f)) { ReadyOperationForm(controller, state, ui, mode) }
            }
        mode != null -> ReadyOperationForm(controller, state, ui, mode)
        else -> journalContent()
    }
}

@Composable
private fun renderReadyToolScreen(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    ui: ReadyUiState,
    nav: ReadyNavigationState,
): Boolean {
    when {
        nav.showingStatement ->
            StatementImportScreen(state.dataset, controller, nav.statementPendingOnly) { nav.showingStatement = false }
        nav.showingInbox ->
            InboxScreen(
                controller = controller,
                state = state,
                onBack = {
                    ui.pendingInboxCount = controller.pendingInboxCount()
                    nav.showingInbox = false
                },
                onReconcile = {
                    nav.statementPendingOnly = true
                    nav.showingStatement = true
                },
                onInboxChanged = {
                    ui.pendingInboxCount = controller.pendingInboxCount()
                    ui.pendingReceipts = controller.pendingReceipts()
                },
            )
        nav.showingRules -> CategoryRulesScreen(state.dataset, controller) { nav.showingRules = false }
        nav.showingMappings -> BankMappingsScreen(state.dataset, controller) { nav.showingMappings = false }
        nav.showingReceiptRules ->
            ReceiptCategorizationScreen(state.dataset, controller, state.readOnly) { nav.showingReceiptRules = false }
        ui.showingDuplicateCheck ->
            DuplicateCheckScreen(controller, state.dataset) { ui.showingDuplicateCheck = false }
        else -> return false
    }
    return true
}

@Composable
private fun ReadyOverlayDialogs(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    ui: ReadyUiState,
    onNextReceipt: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    if (ui.askNextReceipt) {
        AlertDialog(
            onDismissRequest = { ui.askNextReceipt = false },
            title = { Text(AndroidUiStrings.CAPTURE_NEXT_QUESTION) },
            confirmButton = {
                TextButton(onClick = {
                    ui.askNextReceipt = false
                    onNextReceipt()
                }) { Text("📷 ${AndroidUiStrings.CAPTURE_NEXT_RECEIPT}") }
            },
            dismissButton = { TextButton(onClick = { ui.askNextReceipt = false }) { Text(AppStrings.NO) } },
        )
    }
    ui.manualDuplicates?.let { pending ->
        DuplicateResolveDialog(pending.session, state.dataset, onFinished = { result ->
            ui.manualDuplicates = null
            if (result == DuplicateSessionResult.APPLIED) {
                // The save's own success flag isn't awaited here: the dialog closes either way,
                // and the journal state shows whether the operation actually landed.
                pending.after(pending.session.plan()).let { }
            }
        })
    }
    ui.duplicatePreview?.let { text ->
        AlertDialog(
            onDismissRequest = { ui.duplicatePreview = null },
            title = { Text(Strings.DUPLICATES_TITLE) },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { ui.duplicatePreview = null }) { Text("OK") } },
        )
    }
    ui.nextcloudSetup?.let { setupMode ->
        NextcloudSetupDialog(
            onDismiss = { ui.nextcloudSetup = null },
            onReady = { credentials, remotePath ->
                ui.nextcloudSetup = null
                scope.launch {
                    when (setupMode) {
                        NextcloudSetupMode.MoveToNextcloud -> controller.moveToNextcloud(credentials, remotePath)
                        NextcloudSetupMode.OpenFromNextcloud -> controller.openFromNextcloud(credentials, remotePath)
                    }
                }
            },
        )
    }
}
