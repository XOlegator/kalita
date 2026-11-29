// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kalita.agent.api.RECEIPT_STATUS_PENDING
import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateCheckMode
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.JournalColumn
import kalita.core.JournalRow
import kalita.core.Operation
import kalita.core.OperationDraft
import kalita.core.SaldoLine
import kalita.core.SortKey
import kalita.presentation.DuplicateTexts
import kalita.presentation.Formatter
import kalita.presentation.JournalRowFormatter
import kalita.presentation.JournalState
import kalita.presentation.SaldoState
import kalita.presentation.Strings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.math.BigDecimal
import kalita.storage.api.SubmitResult

/**
 * dev_plan.md Этап 10, FR-A1 (full) + FR-A2 (full, this срез — the day grouping/chips/search/show-
 * deleted that срез 1–2 left as a "minimal" plain list): pick a `.mdb` via the system file picker,
 * open it through [AndroidAppController], browse its journal grouped by day with daily totals,
 * filter by period/type/account/budget item/counterparty chips and free text, export a copy back
 * out. Sorting is fixed to date-descending (newest day on top) rather than the desktop grid's
 * interactive multi-sort — a deliberate scope cut for the phone screen, not an oversight.
 */
class MainActivity : ComponentActivity() {
    private lateinit var controller: AndroidAppController

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must come before super.onCreate() (the library's own documented order) — reads
        // Theme.Kalita.Starting's windowSplashScreenAnimatedIcon/postSplashScreenTheme attributes
        // from the manifest-set Activity theme and swaps back to Theme.Kalita once this hands off.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Android 15+ (targetSdk 36) draws content edge-to-edge unconditionally regardless of this
        // call — explicit here so system bar icon contrast tracks the app's own light/dark choice
        // on every API level back to minSdk, not just where the OS enforces it. The actual fix for
        // content/buttons landing under the status/navigation bars is KalitaApp's safeDrawingPadding.
        enableEdgeToEdge()
        controller = AndroidAppController(filesDir, AndroidSecretStore(applicationContext))
        // FR-A1/FR-S2: "the last database opens at launch" — reopens the previous run's Nextcloud
        // location if its password is still in the SecretStore, else Data.mdb if one is in app
        // storage, instead of always starting at the picker. openIfExists() is now suspend (it can
        // hit the network) — lifecycleScope.launch, not a blocking call, so onCreate()/setContent
        // don't wait on it; the UI just starts at NoDatabase until the StateFlow updates.
        lifecycleScope.launch { controller.openIfExists() }
        setContent {
            KalitaApp(controller)
        }
    }

    // Found while verifying the back-navigation fix above on a real device: finishing the
    // Activity (double-back exit, or the system killing it) left the OS file lock held, because
    // nothing ever released `controller`'s session — the process can outlive the Activity (Android
    // keeps it cached), so the lock stayed held in memory and the *next* launch in that same
    // process reopened the same database as ReadOnly, exactly as if another app had it open.
    // Rotation hit the same bug already (no config-change handling, so the Activity — and
    // `controller` with it — is destroyed and recreated from scratch on every rotation).
    override fun onDestroy() {
        controller.closeDatabase()
        super.onDestroy()
    }
}

/** Which form the Compose tree should show in place of the journal, and how saving it behaves
 * (FR-A3/A4): `editId == null` is a fresh insert — a plain "Добавить", or "Копировать" pre-filled
 * from an existing row — while non-null overwrites that same row instead. */
private data class OperationFormMode(val editId: Long? = null, val title: String = Strings.NEW_OPERATION)

/** The duplicate control's unresolved questions about the operation form's draft ([editId] for an
 * edit); [after] performs the save the person's answers (the session's plan) belong to. */
private class ManualDuplicates(val session: DuplicateSession, val editId: Long?, val after: (DuplicatePlan) -> Boolean)

private fun draftFromOperation(op: Operation): OperationDraft = OperationDraft(
    date = op.date, amount = op.amount, currencyId = op.currencyId,
    budgetItemId = op.budgetItemId, typeId = op.typeId, comment = op.comment,
    counterpartyId = op.counterpartyId, accountFrom = op.accountFrom, accountTo = op.accountTo,
)

/** FR-A8's breakpoint ("телефон — экраны, планшет — список и карточка рядом"): 600dp is Material's
 * own compact/medium width boundary — the smallest width a large phone can't reach in portrait,
 * but any 7"+ tablet does. No `material3-window-size-class` dependency for just one boolean.
 * [LocalWindowInfo]'s pixel [androidx.compose.ui.unit.IntSize], not `LocalConfiguration.screenWidthDp`
 * — Android Lint's `ConfigurationScreenWidthHeight` flags the latter as stale on multi-window/
 * foldable resizes that don't recreate the `Configuration`. */
@Composable
internal fun isWideScreen(): Boolean {
    val widthPx = LocalWindowInfo.current.containerSize.width
    val widthDp = with(LocalDensity.current) { widthPx.toDp() }
    return widthDp >= 600.dp
}

/** FR-A8's "light/dark theme, Material You": follows the system's light/dark setting (unlike the
 * plain `MaterialTheme { }` before this срез, which ignored it and always rendered light), and
 * samples the system wallpaper's dynamic color on Android 12+ ([Build.VERSION_CODES.S]) — the
 * only API level dynamic color exists on, below the app's own `minSdk` 26. */
@Composable
private fun kalitaColorScheme(darkTheme: Boolean): ColorScheme {
    val context = LocalContext.current
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> darkColorScheme()
        else -> lightColorScheme()
    }
}

@Composable
private fun KalitaApp(controller: AndroidAppController) {
    val appState by controller.state.collectAsState()
    val journalState by controller.journal.state.collectAsState()
    val syncStatus by controller.syncStatus.collectAsState()
    var syncing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // FR-A7: one round trip (push the queue, pull what is newer). A no-op for databases that never sync.
    val syncNow: () -> Unit = {
        if (!syncing) {
            scope.launch {
                syncing = true
                try { controller.syncNow() } finally { syncing = false }
            }
        }
    }

    val pickDatabase = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { picked ->
            context.contentResolver.openInputStream(picked)?.use { controller.importAndOpen(it) }
        }
    }
    val openPicker = { pickDatabase.launch(arrayOf("*/*")) }

    // FR-A1's other half: export the local copy back out through SAF. A plain byte copy — see
    // AndroidAppController.exportTo's kdoc for why that's safe while the session stays open.
    val exportDatabase = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-msaccess")) { uri ->
        uri?.let { target ->
            context.contentResolver.openOutputStream(target)?.use { controller.exportTo(it) }
        }
    }
    val exportPicker = { exportDatabase.launch("Data.mdb") }

    // Receipts an agent on another machine proposed arrive as `receipt-proposals/<id>.json` files
    // (the phone runs no agent). The picked file is stored as pending and opened right away.
    val snoozedReceipts = remember { mutableSetOf<String>() }
    var receiptImportTick by remember { mutableIntStateOf(0) }
    val importReceipt = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val imported = uri?.let { picked ->
            runCatching { context.contentResolver.openInputStream(picked)?.use { controller.importReceipt(it) } }.getOrNull()
        }
        if (uri != null) {
            if (imported == null) {
                Toast.makeText(context, "Это не файл чека для проверки", Toast.LENGTH_LONG).show()
            } else if (imported.status != RECEIPT_STATUS_PENDING) {
                Toast.makeText(context, "Этот чек уже обработан", Toast.LENGTH_LONG).show()
            } else {
                snoozedReceipts -= imported.id
                receiptImportTick++
            }
        }
    }
    val importReceiptPicker = { importReceipt.launch(arrayOf("*/*")) }

    // FR-A8: light/dark follows the system, Material You on API 31+ — see kalitaColorScheme's kdoc.
    MaterialTheme(colorScheme = kalitaColorScheme(isSystemInDarkTheme())) {
        // Surface itself stays edge-to-edge (its background paints under the status/navigation
        // bars, same as any edge-to-edge app) — only the inner content box is inset, via
        // safeDrawingPadding (status bar + navigation bar + display cutouts combined). Without
        // this, targetSdk 36's mandatory edge-to-edge drawing put real content (and taps) under
        // the system bars — the journal's bottom "Добавить"/save buttons were unreachable, and
        // the top header row was partly drawn under the status bar.
        Surface(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
            when (val state = appState) {
                is AndroidAppState.NoDatabase -> OpenPrompt(onOpen = openPicker)
                is AndroidAppState.Error -> OpenPrompt(onOpen = openPicker, error = state.message)
                is AndroidAppState.Ready -> {
                    // Keyed on `state` (a fresh Ready instance only at open/import time, never on
                    // a mere filter recompute — see AndroidAppController.openPrivateFile), so a
                    // newly opened database starts from the default chips, not the previous one's.
                    var chips by remember(state) { mutableStateOf(JournalChipSelection()) }
                    var formMode by remember(state) { mutableStateOf<OperationFormMode?>(null) }
                    var detailRow by remember(state) { mutableStateOf<JournalRow?>(null) }
                    var showingSaldo by remember(state) { mutableStateOf(false) }
                    // Not keyed on `state`: every write publishes a fresh Ready, and adding a currency,
                    // choosing the base currency or loading rates must leave the user where they are.
                    var showingDictionary by remember { mutableStateOf(false) }
                    var showingRates by remember { mutableStateOf(false) }
                    var showingStatement by remember { mutableStateOf(false) }
                    var showingInbox by remember { mutableStateOf(false) }
                    var statementPendingOnly by remember { mutableStateOf(false) }
                    var showingRules by remember { mutableStateOf(false) }
                    var showingMappings by remember { mutableStateOf(false) }
                    var showingReceiptRules by remember { mutableStateOf(false) }
                    var showingDuplicateCheck by remember(state) { mutableStateOf(false) }
                    var nextcloudSetup by remember(state) { mutableStateOf<NextcloudSetupMode?>(null) }
                    // Контроль дублей: the operation form's unresolved questions and the on-demand
                    // «Проверить дубли» preview (report text, nothing to decide).
                    var manualDuplicates by remember(state) { mutableStateOf<ManualDuplicates?>(null) }
                    var duplicatePreview by remember(state) { mutableStateOf<String?>(null) }
                    /** Runs the duplicate control (in the mode's setting) and then [after]'s save;
                     * true when accepted right away or when the resolution dialog took over. */
                    fun checkAndSave(editId: Long?, after: (DuplicatePlan) -> Boolean): Boolean {
                        val draft = controller.operationForm.state.value.draft
                        if (controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE) {
                            val report = controller.manualDuplicateReport(draft, editId)
                            if (!report.clean) {
                                manualDuplicates = ManualDuplicates(
                                    DuplicateSession(
                                        listOf(DuplicateCandidate(Strings.OPERATION_TITLE, draft)),
                                        report,
                                        if (editId != null) DuplicateSource.EDIT else DuplicateSource.MANUAL,
                                    ),
                                    editId,
                                    after,
                                )
                                return true
                            }
                        }
                        return after(if (editId != null) DuplicatePlan() else DuplicatePlan(inserts = setOf(0)))
                    }
                    // Receipts agents sent for review (dev_plan.md §12.19). Re-read after every change of
                    // `state` (a saved receipt makes a fresh Ready) and by hand after import/reject/«Позже».
                    // [snoozedReceipts] outlives `state`: «Позже» must not reopen the receipt on the next save.
                    var pendingReceipts by remember(state) { mutableStateOf(controller.pendingReceipts()) }
                    var showingReceipts by remember(state) { mutableStateOf(false) }
                    val visibleReceipts = pendingReceipts.filter { it.id !in snoozedReceipts }
                    // «Чек по фото»: the capture screen, the proposal it produced (to ask «следующий?» once the
                    // person has decided), and that question. Plain `remember`: a save makes a fresh Ready.
                    var capturing by rememberSaveable { mutableStateOf(false) }
                    var recognizedId by remember { mutableStateOf<String?>(null) }
                    var askNextReceipt by remember { mutableStateOf(false) }
                    LaunchedEffect(showingReceipts) {
                        val id = recognizedId
                        if (!showingReceipts && id != null) {
                            recognizedId = null
                            if (controller.pendingReceipts().none { it.id == id }) askNextReceipt = true
                        }
                    }
                    LaunchedEffect(state) {
                        if (visibleReceipts.isNotEmpty()) showingReceipts = true
                    }
                    LaunchedEffect(receiptImportTick) {
                        if (receiptImportTick > 0) {
                            pendingReceipts = controller.pendingReceipts()
                            showingReceipts = pendingReceipts.any { it.id !in snoozedReceipts }
                        }
                    }
                    // Once per open database, not per write: a sync re-publishes the state, which would loop.
                    LaunchedEffect(Unit) { syncNow() }
                    LaunchedEffect(state) {
                        controller.journal.setSort(listOf(SortKey(JournalColumn.Date, descending = true)))
                    }
                    LaunchedEffect(chips) {
                        controller.journal.applyFilter(chips.toFilter())
                    }
                    val mode = formMode

                    // System "назад" used to always finish the Activity (no back stack of its own
                    // existed) — closing the whole app from any sub-screen. These mirror the same
                    // priority the `when` below renders in: a sub-screen's own back handler closes
                    // just that sub-screen, revealing whatever is behind it, exactly like the
                    // in-app Cancel/Back buttons those screens already have. Only when nothing is
                    // open (plain journal) does "назад" reach the exit confirmation below.
                    BackHandler(enabled = showingReceipts) {
                        visibleReceipts.firstOrNull()?.let { snoozedReceipts += it.id }
                        showingReceipts = false
                    }
                    BackHandler(enabled = !showingReceipts && showingDictionary) { showingDictionary = false }
                    BackHandler(enabled = !showingReceipts && !showingDictionary && showingSaldo) { showingSaldo = false }
                    BackHandler(enabled = !showingReceipts && !showingDictionary && !showingSaldo && mode != null) { formMode = null }

                    BackHandler(enabled = !showingReceipts && !showingDictionary && !showingSaldo && detailRow != null && mode == null) { detailRow = null }

                    // Double-press-to-exit at the true root screen: the first "назад" arms a
                    // 2-second window (and warns via Toast) instead of exiting immediately; a
                    // second press inside that window actually closes the app.
                    var exitArmed by remember(state) { mutableStateOf(false) }
                    LaunchedEffect(exitArmed) {
                        if (exitArmed) {
                            delay(2000)
                            exitArmed = false
                        }
                    }
                    BackHandler(enabled = !showingReceipts && !showingDictionary && !showingSaldo && mode == null && detailRow == null) {
                        if (exitArmed) {
                            (context as ComponentActivity).finish()
                        } else {
                            exitArmed = true
                            Toast.makeText(context, "Нажмите «Назад» ещё раз для выхода", Toast.LENGTH_SHORT).show()
                        }
                    }
                    BackHandler(enabled = !showingReceipts && capturing) { capturing = false }
                    BackHandler(enabled = showingStatement) { showingStatement = false }
                    BackHandler(enabled = showingInbox && !showingStatement) { showingInbox = false }
                    BackHandler(enabled = showingRules) { showingRules = false }
                    BackHandler(enabled = showingMappings) { showingMappings = false }
                    BackHandler(enabled = showingReceiptRules) { showingReceiptRules = false }
                    BackHandler(enabled = showingDuplicateCheck) { showingDuplicateCheck = false }
                    val journalContent: @Composable () -> Unit = {
                        JournalScreen(
                            dataset = state.dataset,
                            journalState = journalState,
                            chips = chips,
                            onChipsChange = { chips = it },
                            onSearchChange = controller.journal::setTextFilter,
                            onShowDeletedChange = controller.journal::setShowDeleted,
                            readOnly = state.readOnly,
                            onExport = exportPicker,
                            onOpenDictionaries = { showingDictionary = true },
                            onOpenStatement = { statementPendingOnly = false; showingStatement = true },
                            onOpenInbox = { showingInbox = true },
                            onOpenRules = { showingRules = true },
                            onOpenMappings = { showingMappings = true },
                            onOpenReceiptRules = { showingReceiptRules = true },
                            onOpenDuplicateCheck = { showingDuplicateCheck = true },
                            onAddOperation = {
                                controller.operationForm.newOperation()
                                formMode = OperationFormMode()
                            },
                            onOpenDetails = { row -> detailRow = row },
                            onEditOperation = { row ->
                                detailRow = null
                                controller.operationForm.editOperation(draftFromOperation(row.operation))
                                formMode = OperationFormMode(editId = row.operation.id, title = Strings.EDIT_OPERATION)
                            },
                            onCopyOperation = { row ->
                                controller.operationForm.editOperation(draftFromOperation(row.operation))
                                formMode = OperationFormMode(title = Strings.COPY_OPERATION)
                            },
                            onDeleteOperation = { id -> controller.softDeleteOperations(listOf(id)) },
                            onRestoreOperation = { id -> controller.restoreOperations(listOf(id)) },
                            onOpenSaldo = { showingSaldo = true },
                            syncText = syncStatusText(syncStatus),
                            syncing = syncing,
                            onSync = syncNow,
                            pendingReceiptCount = pendingReceipts.size,
                            onOpenReceipts = {
                                snoozedReceipts.clear()
                                pendingReceipts = controller.pendingReceipts()
                                if (pendingReceipts.isEmpty()) {
                                    Toast.makeText(context, Strings.RECEIPT_NO_PENDING, Toast.LENGTH_SHORT).show()
                                } else {
                                    showingReceipts = true
                                }
                            },
                            onImportReceipt = importReceiptPicker,
                            onCaptureReceipt = { capturing = true },
                            onMoveToNextcloud = { nextcloudSetup = NextcloudSetupMode.MoveToNextcloud },
                            onOpenFromNextcloud = { nextcloudSetup = NextcloudSetupMode.OpenFromNextcloud },
                        )
                    }
                    // Non-null only while `mode != null` — the two are read together below, split
                    // out just so the wide-layout branch can place it beside journalContent instead
                    // of replacing it (FR-A8's "tablet: list and card side by side").
                    val formContent: @Composable () -> Unit = {
                        val currentMode = mode!!
                        val formState by controller.operationForm.state.collectAsState()
                        AddOperationScreen(
                            title = currentMode.title,
                            dataset = state.dataset,
                            formState = formState,
                            onFieldChange = controller.operationForm::updateField,
                            onSaveAndContinue = if (currentMode.editId != null) {
                                null // FR-A4: editing a specific row has no "and continue" series.
                            } else {
                                {
                                    // FR-A3's "Сохранить и ещё" — a series: stays open, keeps the
                                    // same kind so repeated entries of the same sort don't need
                                    // re-picking it, exactly like the desktop dialog's "Сохранить".
                                    val kind = formState.draft.typeId?.let { state.dataset.operationType(it)?.kind }
                                    checkAndSave(currentMode.editId) { plan ->
                                        (controller.addOperation(formState.draft, plan) as? SubmitResult.Applied)?.also {
                                            controller.operationForm.newOperation(kind)
                                        } != null
                                    }
                                }
                            },
                            onSaveAndClose = {
                                checkAndSave(currentMode.editId) { plan ->
                                    val result = if (currentMode.editId != null) {
                                        controller.updateOperation(currentMode.editId, formState.draft, plan)
                                    } else {
                                        controller.addOperation(formState.draft, plan)
                                    }
                                    (result as? SubmitResult.Applied)?.also { formMode = null } != null
                                }
                            },
                            onCancel = { formMode = null },
                            onCheckDuplicates = {
                                val draft = controller.operationForm.state.value.draft
                                val report = controller.manualDuplicateReport(draft, currentMode.editId)
                                duplicatePreview = if (report.clean) {
                                    Strings.DUPLICATES_NONE + if (report.truncated) "\n" + Strings.DUPLICATES_TRUNCATED else ""
                                } else {
                                    DuplicateTexts.report(state.dataset, listOf(DuplicateCandidate(Strings.OPERATION_TITLE, draft)), report)
                                }
                            },
                        )
                    }
                    if (askNextReceipt) {
                        AlertDialog(
                            onDismissRequest = { askNextReceipt = false },
                            title = { Text("Внести следующий чек?") },
                            confirmButton = { TextButton(onClick = { askNextReceipt = false; capturing = true }) { Text("📷 Следующий чек") } },
                            dismissButton = { TextButton(onClick = { askNextReceipt = false }) { Text("Нет") } },
                        )
                    }
                    manualDuplicates?.let { pending ->
                        DuplicateResolveDialog(pending.session, state.dataset, onFinished = { result ->
                            when (result) {
                                DuplicateSessionResult.APPLIED -> {
                                    manualDuplicates = null
                                    pending.after(pending.session.plan())
                                }
                                DuplicateSessionResult.LATER, DuplicateSessionResult.CANCELLED -> manualDuplicates = null
                            }
                        })
                    }
                    duplicatePreview?.let { text ->
                        AlertDialog(
                            onDismissRequest = { duplicatePreview = null },
                            title = { Text(Strings.DUPLICATES_TITLE) },
                            text = { Text(text) },
                            confirmButton = { TextButton(onClick = { duplicatePreview = null }) { Text("OK") } },
                        )
                    }
                    val wide = isWideScreen()
                    when {
                        showingStatement -> StatementImportScreen(state.dataset, controller, statementPendingOnly) { showingStatement = false }
                        showingInbox -> InboxScreen(controller, state.dataset, state.readOnly, onBack = { showingInbox = false }, onReconcile = { statementPendingOnly = true; showingStatement = true })
                        showingRules -> CategoryRulesScreen(state.dataset, controller) { showingRules = false }
                        showingMappings -> BankMappingsScreen(state.dataset, controller) { showingMappings = false }
                        showingReceiptRules -> ReceiptCategorizationScreen(state.dataset, controller, state.readOnly) { showingReceiptRules = false }
                        showingDuplicateCheck -> DuplicateCheckScreen(controller, state.dataset) { showingDuplicateCheck = false }
                        showingReceipts && visibleReceipts.isNotEmpty() -> {
                            val receipt = visibleReceipts.first()
                            ReceiptReviewScreen(
                                dataset = state.dataset,
                                proposal = receipt,
                                frames = controller.receiptFrames(receipt),
                                onDeleteFrames = { controller.deleteReceiptFrames(receipt) },
                                readOnly = state.readOnly,
                                checkOnSave = controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE,
                                onCheck = { controller.receiptDuplicateReport(it) },
                                onSave = { model, plan -> controller.saveReceipt(model, plan) },
                                onReject = { model, reason ->
                                    controller.deferReceipt(model).mapCatching {
                                        val updated = controller.pendingReceipts().first { it.id == receipt.id }
                                        controller.rejectReceipt(updated, reason)
                                        pendingReceipts = controller.pendingReceipts()
                                        showingReceipts = pendingReceipts.any { it.id !in snoozedReceipts }
                                    }
                                },
                                onLater = { model ->
                                    controller.deferReceipt(model).map {
                                        pendingReceipts = controller.pendingReceipts()
                                        snoozedReceipts += receipt.id
                                        showingReceipts = false
                                    }
                                },
                            )
                        }
                        capturing -> {
                            var recognizerConfig by remember { mutableStateOf(controller.recognizerConfig()) }
                            ReceiptCaptureScreen(
                                config = recognizerConfig,
                                onSaveConfig = { controller.saveRecognizerConfig(it); recognizerConfig = controller.recognizerConfig() },
                                onRecognize = { images -> controller.recognizeReceipt(images) },
                                onManualPrompt = { n -> controller.manualReceiptPrompt(n) },
                                onImportReply = { text, images -> controller.importRecognizedReply(text, images) },
                                onSerbianQr = { frames ->
                                    val prepared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        runCatching {
                                            val uris = frames.map { android.net.Uri.parse(it) }
                                            val url = uris.firstNotNullOfOrNull { ReceiptQrDecoder.decode(context, it) }
                                                ?: throw IllegalArgumentException("QR не найден. Попробуйте более чёткий снимок или распознавание по фото.")
                                            url to uris.map { ReceiptImagePrep.prepare(context, it) }
                                        }
                                    }
                                    prepared.fold(
                                        onSuccess = { (url, images) -> controller.importSerbianQr(url, images) },
                                        onFailure = { Result.failure(it) },
                                    )
                                },
                                onRecognized = { proposal ->
                                    capturing = false
                                    recognizedId = proposal.id
                                    snoozedReceipts -= proposal.id
                                    pendingReceipts = controller.pendingReceipts()
                                    showingReceipts = true
                                },
                                onCancel = { capturing = false },
                            )
                        }
                        showingDictionary && showingRates -> {
                            RatesScreen(
                                currencies = state.dataset.currencies,
                                rates = state.dataset.rates,
                                baseCurrencyId = state.dataset.detectBaseCurrency(),
                                readOnly = state.readOnly,
                                sourceName = controller.rateSourceName,
                                onBack = { showingRates = false },
                                onLoad = { from, to -> controller.loadRates(from, to) },
                            )
                        }
                        showingDictionary -> {
                            val dictionaryState by controller.dictionary.state.collectAsState()
                            DictionaryScreen(
                                state = dictionaryState,
                                readOnly = state.readOnly,
                                referenceCount = { kind, id ->
                                    controller.dictionary.operationReferenceCount(kind.toDictKind(), id)
                                },
                                onBack = { showingDictionary = false },
                                onSearchChange = controller.dictionary::setSearchQuery,
                                onShowDeletedChange = controller.dictionary::setShowDeleted,
                                onAdd = { kind, parentId, name, cbId, rate -> addDictionaryItem(controller, kind, parentId, name, cbId, rate) },
                                onEdit = { kind, id, name, cbId -> editDictionaryItem(controller, kind, id, name, cbId) },
                                onDelete = { kind, id -> deleteDictionaryItem(controller, kind, id) },
                                onRestore = { kind, id -> restoreDictionaryItem(controller, kind, id) },
                                onLookupRate = { name, cbId -> controller.lookupNewCurrencyRate(name, cbId) },
                                onOpenRates = { showingRates = true },
                                baseCurrencyId = state.dataset.detectBaseCurrency(),
                                baseCurrencyExplicit = state.dataset.explicitBaseCurrency() != null,
                                onSetBaseCurrency = controller::setBaseCurrency,
                            )
                        }
                        showingSaldo -> {
                            val saldoState by controller.saldo.state.collectAsState()
                            SaldoScreen(dataset = state.dataset, saldoState = saldoState, onBack = { showingSaldo = false })
                        }
                        mode == null && detailRow != null -> OperationDetailsScreen(
                            dataset = state.dataset, row = detailRow!!, readOnly = state.readOnly,
                            onBack = { detailRow = null },
                            onEdit = {
                                val row = detailRow!!
                                detailRow = null
                                controller.operationForm.editOperation(draftFromOperation(row.operation))
                                formMode = OperationFormMode(editId = row.operation.id, title = Strings.EDIT_OPERATION)
                            },
                        )
                        wide && mode != null -> Row(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) { journalContent() }
                            VerticalDivider()
                            Box(Modifier.weight(1f)) { formContent() }
                        }
                        mode != null -> formContent()
                        else -> journalContent()
                    }

                    nextcloudSetup?.let { setupMode ->
                        NextcloudSetupDialog(
                            onDismiss = { nextcloudSetup = null },
                            onReady = { credentials, remotePath ->
                                nextcloudSetup = null
                                // moveToNextcloud/openFromNextcloud are suspend (blocking network
                                // calls) — this lambda itself runs on the main thread (a Compose
                                // click handler), so calling either directly here would throw
                                // android.os.NetworkOnMainThreadException; found live, on a real
                                // device, not caught by any test (none of them call through the UI).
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
            }
            }
        }
    }
}

private fun DictionaryKind.toDictKind(): kalita.presentation.DictKind = when (this) {
    DictionaryKind.Accounts -> kalita.presentation.DictKind.Account
    DictionaryKind.Counterparties -> kalita.presentation.DictKind.Counterparty
    DictionaryKind.Currencies -> kalita.presentation.DictKind.CurrencyRef
    DictionaryKind.BudgetItems -> kalita.presentation.DictKind.BudgetItem
}

private fun addDictionaryItem(
    controller: AndroidAppController,
    kind: DictionaryKind,
    parentId: Long?,
    name: String,
    cbId: String?,
    rate: Double?,
): SubmitResult =
    when (kind) {
        DictionaryKind.Accounts -> controller.addAccount(name)
        DictionaryKind.Counterparties -> controller.addCounterparty(name)
        DictionaryKind.Currencies -> controller.addCurrency(name, cbId, rate)
        DictionaryKind.BudgetItems -> controller.addBudgetItem(parentId, name)
    }

private fun editDictionaryItem(controller: AndroidAppController, kind: DictionaryKind, id: Long, name: String, cbId: String?): SubmitResult =
    when (kind) {
        DictionaryKind.Accounts -> controller.updateAccount(id, name)
        DictionaryKind.Counterparties -> controller.updateCounterparty(id, name)
        DictionaryKind.Currencies -> controller.updateCurrency(id, name, cbId)
        DictionaryKind.BudgetItems -> controller.updateBudgetItem(id, name)
    }

private fun deleteDictionaryItem(controller: AndroidAppController, kind: DictionaryKind, id: Long): SubmitResult =
    when (kind) {
        DictionaryKind.Accounts -> controller.softDeleteAccount(id)
        DictionaryKind.Counterparties -> controller.softDeleteCounterparty(id)
        DictionaryKind.Currencies -> controller.softDeleteCurrency(id)
        DictionaryKind.BudgetItems -> controller.softDeleteBudgetItem(id)
    }

private fun restoreDictionaryItem(controller: AndroidAppController, kind: DictionaryKind, id: Long): SubmitResult =
    when (kind) {
        DictionaryKind.Accounts -> controller.restoreAccount(id)
        DictionaryKind.Counterparties -> controller.restoreCounterparty(id)
        DictionaryKind.Currencies -> controller.restoreCurrency(id)
        DictionaryKind.BudgetItems -> controller.restoreBudgetItem(id)
    }

@Composable
private fun OpenPrompt(onOpen: () -> Unit, error: String? = null) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Kalita", style = MaterialTheme.typography.headlineLarge)
        if (error != null) {
            Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Button(onClick = onOpen) { Text("Открыть базу (Data.mdb)") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JournalScreen(
    dataset: Dataset,
    journalState: JournalState,
    chips: JournalChipSelection,
    onChipsChange: (JournalChipSelection) -> Unit,
    onSearchChange: (String) -> Unit,
    onShowDeletedChange: (Boolean) -> Unit,
    readOnly: Boolean,
    onExport: () -> Unit,
    onAddOperation: () -> Unit,
    onOpenDetails: (JournalRow) -> Unit,
    onEditOperation: (JournalRow) -> Unit,
    onCopyOperation: (JournalRow) -> Unit,
    onDeleteOperation: (Long) -> Unit,
    onRestoreOperation: (Long) -> Unit,
    onOpenSaldo: () -> Unit,
    syncText: String?,
    syncing: Boolean,
    onSync: () -> Unit,
    pendingReceiptCount: Int,
    onOpenReceipts: () -> Unit,
    onImportReceipt: () -> Unit,
    onCaptureReceipt: () -> Unit,
    onOpenDictionaries: () -> Unit,
    onOpenStatement: () -> Unit,
    onOpenInbox: () -> Unit,
    onOpenRules: () -> Unit,
    onOpenMappings: () -> Unit,
    onOpenReceiptRules: () -> Unit,
    onOpenDuplicateCheck: () -> Unit,
    onMoveToNextcloud: () -> Unit,
    onOpenFromNextcloud: () -> Unit,
) {
    // Confirms before a destructive soft-delete (FR-A4), same as the desktop grid's own
    // QMessageBox — restore has no equivalent confirmation there either, so none here.
    var confirmDelete by remember { mutableStateOf<JournalRow?>(null) }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var showSummary by rememberSaveable { mutableStateOf(false) }
    val olderRows = remember(dataset, journalState.filter, journalState.textFilter, journalState.showDeleted, journalState.reductionCurrencyId) { olderJournalRows(dataset, journalState) }
    var olderCount by remember(journalState.filter, journalState.textFilter, journalState.showDeleted, dataset) { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    LaunchedEffect(journalState.filter, journalState.textFilter) { listState.scrollToItem(0) }
    LaunchedEffect(listState, olderRows.size) {
        snapshotFlow { Triple(listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1, olderCount, listState.isScrollInProgress) }
            .collect { (last, count, scrolling) ->
                if (scrolling && last >= 0 && last >= listState.layoutInfo.totalItemsCount - 3 && count < olderRows.size) {
                    olderCount = (count + 50).coerceAtMost(olderRows.size)
                }
            }
    }
    val darkJournal = isSystemInDarkTheme()
    val journalBackground = if (darkJournal) Color(0xFF24272C) else MaterialTheme.colorScheme.background
    Column(modifier = Modifier.fillMaxSize().background(journalBackground).drawBehind {
        if (darkJournal) {
            val step = 16.dp.toPx()
            var y = step / 2
            while (y < size.height) {
                var x = step / 2
                while (x < size.width) {
                    drawCircle(Color.White.copy(alpha = 0.06f), radius = 0.4.dp.toPx(), center = Offset(x, y))
                    x += step
                }
                y += step
            }
        }
    }) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Kalita", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                // FR-A3's quick entry — disabled read-only, same as every other write path
                // (AndroidAppController.submitChange already refuses it, this just avoids the
                // round trip through a form the user couldn't save anyway).
                if (!readOnly) {
                    FilledTonalButton(onClick = onCaptureReceipt) { Icon(painterResource(R.drawable.material_photo_camera), contentDescription = null); Text(" Чек") }
                    IconButton(onClick = onAddOperation) { Icon(painterResource(R.drawable.material_add_circle), contentDescription = Strings.ADD) }
                }
                // Остатки/Справочники/Экспорт — FR-A5/FR-A6/FR-A1's read-only screens, so unlike
                // Добавить they stay available in read-only mode too. Collapsed into an overflow
                // menu rather than their own TextButtons: "Kalita" + four buttons in one row
                // overflowed on a phone-width screen — the excess was pushed off-screen and clipped
                // by the parent's fillMaxWidth, leaving just a sliver of the last button's filled
                // background visible at the right edge (reported as "a vertical blue stripe").
                IconButton(onClick = { filtersOpen = !filtersOpen }) { Icon(painterResource(R.drawable.material_filter_list), contentDescription = "Фильтры") }
                var menuExpanded by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menuExpanded = true }) { Icon(painterResource(R.drawable.material_menu_open), contentDescription = "Меню") }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }, shape = RoundedCornerShape(16.dp), containerColor = if (darkJournal) Color(0xFF353A41) else MaterialTheme.colorScheme.surfaceContainerHigh) {
                        DropdownMenuItem(
                            text = { Text("Итоги за период") },
                            trailingIcon = { Switch(checked = showSummary, onCheckedChange = null) },
                            modifier = Modifier.semantics { stateDescription = if (showSummary) "Включено" else "Выключено" },
                            onClick = { showSummary = !showSummary; menuExpanded = false },
                        )
                        DropdownMenuItem(
                            text = { Text("Входящие") },
                            onClick = { menuExpanded = false; onOpenInbox() },
                        )
                        DropdownMenuItem(
                            text = { Text(Strings.SALDO_TITLE) },
                            onClick = { menuExpanded = false; onOpenSaldo() },
                        )
                        DropdownMenuItem(
                            text = { Text(if (pendingReceiptCount > 0) "${Strings.RECEIPTS_MENU_ITEM} ($pendingReceiptCount)" else Strings.RECEIPTS_MENU_ITEM) },
                            onClick = { menuExpanded = false; onOpenReceipts() },
                        )
                        if (!readOnly) {
                            DropdownMenuItem(
                                text = { Text("Импорт выписки…") },
                                onClick = { menuExpanded = false; onOpenStatement() },
                            )
                            DropdownMenuItem(
                                text = { Text("Соответствие счетов и валют…") },
                                onClick = { menuExpanded = false; onOpenMappings() },
                            )
                            DropdownMenuItem(
                                text = { Text("Правила категоризации…") },
                                onClick = { menuExpanded = false; onOpenRules() },
                            )
                            DropdownMenuItem(
                                text = { Text("Загрузить чек из файла…") },
                                onClick = { menuExpanded = false; onImportReceipt() },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(Strings.DUPLICATES_SETTINGS_MENU) },
                            onClick = { menuExpanded = false; onOpenDuplicateCheck() },
                        )
                        DropdownMenuItem(
                            text = { Text("Справочники") },
                            onClick = { menuExpanded = false; onOpenDictionaries() },
                        )
                        DropdownMenuItem(
                            text = { Text("Правила и словарь чеков") },
                            onClick = { menuExpanded = false; onOpenReceiptRules() },
                        )
                        DropdownMenuItem(
                            text = { Text("Экспорт") },
                            onClick = { menuExpanded = false; onExport() },
                        )
                        if (!readOnly) {
                            DropdownMenuItem(
                                text = { Text("Переместить в Nextcloud…") },
                                onClick = { menuExpanded = false; onMoveToNextcloud() },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Открыть из Nextcloud…") },
                            onClick = { menuExpanded = false; onOpenFromNextcloud() },
                        )
                    }
                }
            }
        }
        if (syncText != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (syncing) "Синхронизация…" else syncText,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onSync, enabled = !syncing) { Text("Синхронизировать") }
            }
        }
        AnimatedVisibility(visible = filtersOpen) {
            Column {
                OutlinedTextField(
                    value = journalState.textFilter,
                    onValueChange = onSearchChange,
                    placeholder = { Text(Strings.SEARCH) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                FilterChipsRow(dataset = dataset, chips = chips, onChipsChange = onChipsChange)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = journalState.showDeleted,
                        onClick = { onShowDeletedChange(!journalState.showDeleted) },
                        label = { Text(Strings.SHOW_DELETED) },
                    )
                }
            }
        }
        Text("Доходы и расходы", modifier = Modifier.padding(start = 16.dp, top = 8.dp), style = MaterialTheme.typography.titleLarge)
        Text(periodLabel(chips.period), modifier = Modifier.padding(start = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.labelMedium)
        if (showSummary) PeriodSummaryPanel(dataset, journalState)
        HorizontalDivider()
        if (readOnly) {
            Text(
                "Только просмотр — база открыта в другом месте",
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                style = MaterialTheme.typography.labelMedium,
            )
            HorizontalDivider()
        }
        val visibleRows = remember(journalState.rows, olderRows, olderCount) { journalState.rows + olderRows.take(olderCount) }
        val groups = remember(visibleRows) { groupByDay(visibleRows) }
        LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
            groups.forEach { group ->
                stickyHeader(key = "header-${group.date}") { DayHeader(group, journalBackground) }
                items(group.rows, key = { it.operation.id }) { row ->
                    JournalRowItem(
                        dataset = dataset,
                        row = row,
                        readOnly = readOnly,
                        onOpen = { onOpenDetails(row) },
                        onEdit = { onEditOperation(row) },
                        onCopy = { onCopyOperation(row) },
                        onDelete = { confirmDelete = row },
                        onRestore = { onRestoreOperation(row.operation.id) },
                    )
                    HorizontalDivider()
                }
            }
            if (olderCount < olderRows.size) {
                item(key = "older-operations") {
                    TextButton(onClick = { olderCount = (olderCount + 50).coerceAtMost(olderRows.size) }) {
                        Text("Показать более ранние операции")
                    }
                }
            }
        }
    }
    confirmDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(Strings.CONFIRM_DELETE_TITLE) },
            text = { Text(Strings.confirmDeleteOperations(1)) },
            confirmButton = {
                TextButton(onClick = { onDeleteOperation(row.operation.id); confirmDelete = null }) {
                    Text(Strings.DELETE)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(Strings.CANCEL) } },
        )
    }
}

@Composable
private fun FilterChipsRow(dataset: Dataset, chips: JournalChipSelection, onChipsChange: (JournalChipSelection) -> Unit) {
    val scroll = rememberScrollState()
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (period in PeriodChip.entries) {
            FilterChip(
                selected = chips.period == period,
                onClick = { onChipsChange(chips.copy(period = period)) },
                label = { Text(periodLabel(period)) },
            )
        }
        MultiSelectFilterChip(
            label = Strings.OPERATION_TYPE,
            items = dataset.operationTypes.filter { !it.deleted },
            idOf = { it.id },
            nameOf = { it.name ?: "—" },
            selectedIds = chips.typeIds,
            onChange = { onChipsChange(chips.copy(typeIds = it)) },
        )
        MultiSelectFilterChip(
            label = Strings.ACCOUNT,
            items = dataset.accounts.filter { !it.deleted },
            idOf = { it.id },
            nameOf = { it.name ?: "—" },
            selectedIds = chips.accountIds,
            onChange = { onChipsChange(chips.copy(accountIds = it)) },
        )
        var pickingBudgetItems by remember { mutableStateOf(false) }
        FilterChip(
            selected = chips.budgetItemIds.isNotEmpty(),
            onClick = { pickingBudgetItems = true },
            label = { Text(if (chips.budgetItemIds.isEmpty()) Strings.BUDGET_ITEM else "${Strings.BUDGET_ITEM} (${chips.budgetItemIds.size})") },
        )
        if (pickingBudgetItems) {
            BudgetItemMultiPickerDialog(
                items = dataset.budgetItems,
                selectedIds = chips.budgetItemIds,
                onChange = { onChipsChange(chips.copy(budgetItemIds = it)) },
                onDismiss = { pickingBudgetItems = false },
            )
        }
        MultiSelectFilterChip(
            label = Strings.COUNTERPARTY,
            items = dataset.counterparties.filter { !it.deleted },
            idOf = { it.id },
            nameOf = { it.name ?: "—" },
            selectedIds = chips.counterpartyIds,
            onChange = { onChipsChange(chips.copy(counterpartyIds = it)) },
        )
    }
}

private fun periodLabel(period: PeriodChip): String = when (period) {
    PeriodChip.Today -> Strings.DATE_MODE_TODAY
    PeriodChip.Week -> Strings.DATE_MODE_WEEK
    PeriodChip.Month -> Strings.DATE_MODE_MONTH
    PeriodChip.Quarter -> Strings.DATE_MODE_QUARTER
    PeriodChip.Year -> Strings.DATE_MODE_YEAR
    PeriodChip.All -> Strings.DATE_MODE_ALL
}

/** A chip that opens a checklist dropdown — the mobile stand-in for the desktop panel's checked
 * reference list (dev_plan.md §6.3), scaled down to one tap-target regardless of how many items
 * [items] holds. */
@Composable
private fun <T> MultiSelectFilterChip(
    label: String,
    items: List<T>,
    idOf: (T) -> Long,
    nameOf: (T) -> String,
    selectedIds: Set<Long>,
    onChange: (Set<Long>) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selectedIds.isNotEmpty(),
            onClick = { expanded = true },
            label = { Text(if (selectedIds.isEmpty()) label else "$label (${selectedIds.size})") },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { item ->
                val id = idOf(item)
                DropdownMenuItem(
                    text = { Text(nameOf(item)) },
                    leadingIcon = { Checkbox(checked = id in selectedIds, onCheckedChange = null) },
                    onClick = { onChange(if (id in selectedIds) selectedIds - id else selectedIds + id) },
                )
            }
        }
    }
}

@Composable
private fun DayHeader(group: JournalDayGroup, background: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().background(background).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            group.date?.let(Formatter::date) ?: "Без даты",
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            group.total?.let(::journalAmount) ?: "—",
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** FR-A4: tapping a (non-deleted, writable) row edits it directly — the overflow menu covers the
 * actions a tap can't express: copy, soft-delete, or (for an already-deleted row, shown only when
 * "Показать удалённые" is on) restore. */
@Composable
private fun JournalRowItem(
    dataset: Dataset,
    row: JournalRow,
    readOnly: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
) {
    val deleted = row.operation.deleted
    val kind = dataset.operationType(row.operation.typeId)?.kind
    val dark = isSystemInDarkTheme()
    val tint = when (kind) {
        kalita.core.OperationKind.Income -> if (isSystemInDarkTheme()) Color(0xFF264526) else Color(0xFFD6F5D6)
        kalita.core.OperationKind.Transfer -> if (isSystemInDarkTheme()) Color(0xFF3E3052) else Color(0xFFE6DCFA)
        kalita.core.OperationKind.Expense -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.32f)
        null -> Color.Transparent
    }
    val marker = when (kind) {
        kalita.core.OperationKind.Income -> if (dark) Color(0xFF9ADB9A) else Color(0xFF246B29)
        kalita.core.OperationKind.Expense -> if (dark) Color(0xFFFFB4AB) else Color(0xFFB3261E)
        kalita.core.OperationKind.Transfer -> if (dark) Color(0xFFD4B8FF) else Color(0xFF69459B)
        null -> MaterialTheme.colorScheme.outline
    }
    val rowModifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp).clip(RoundedCornerShape(12.dp)).background(tint)
        .drawBehind { drawRect(marker, size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height)) }.clickable(onClick = onOpen)
    Row(modifier = rowModifier, verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp)) {
            dataset.operationType(row.operation.typeId)?.name?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    JournalRowFormatter.cellText(dataset, row, JournalColumn.BudgetItem),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
                Column(modifier = Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.End) {
                    Text(row.values.signedAmount?.let(::journalAmount) ?: "—", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
                    Text(dataset.currency(row.operation.currencyId)?.name ?: "—", style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
                }
            }
            val comment = if (dataset.operationType(row.operation.typeId)?.kind == kalita.core.OperationKind.Transfer) {
                listOf(dataset.account(row.operation.accountFrom)?.name ?: "—", dataset.account(row.operation.accountTo)?.name ?: "—").joinToString(" — ")
            } else JournalRowFormatter.cellText(dataset, row, JournalColumn.Comment)
            if (comment.isNotEmpty()) {
                Text(comment, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (!readOnly) {
            var menuExpanded by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.padding(4.dp).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))) { Icon(painterResource(R.drawable.material_more_vert), contentDescription = "Действия с операцией") }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }, shape = RoundedCornerShape(16.dp), containerColor = if (isSystemInDarkTheme()) Color(0xFF3A4048) else MaterialTheme.colorScheme.surfaceContainerHigh) {
                    if (deleted) {
                        DropdownMenuItem(
                            text = { Text(Strings.RESTORE) },
                            onClick = { menuExpanded = false; onRestore() },
                        )
                    } else {
                        Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                            IconButton(onClick = { menuExpanded = false; onEdit() }) { Icon(painterResource(R.drawable.material_edit_document), contentDescription = Strings.EDIT) }
                            IconButton(onClick = { menuExpanded = false; onCopy() }) { Icon(painterResource(R.drawable.material_stack), contentDescription = Strings.COPY) }
                            IconButton(onClick = { menuExpanded = false; onDelete() }) { Icon(painterResource(R.drawable.material_delete_forever), contentDescription = Strings.DELETE, tint = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
}

/** FR-A5 (dev_plan.md Этап 10): per-account balances with a «ИТОГО» footer in the reduction
 * currency — [kalita.presentation.SaldoPresenter] already computes everything via the shared
 * [kalita.core.SaldoService], the same one the desktop `SaldoPanel` reads; this just lists it
 * instead of a table, line per (account, currency), FR-A8's "phone — screens" layout cut. */
@Composable
private fun SaldoScreen(dataset: Dataset, saldoState: SaldoState, onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(Strings.SALDO_TITLE, style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onBack) { Text(Strings.CANCEL) }
        }
        HorizontalDivider()
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(saldoState.saldo.lines) { line -> SaldoLineRow(dataset, line) }
            item { HorizontalDivider() }
            item { SaldoTotalRow(saldoState) }
        }
    }
}

@Composable
private fun SaldoLineRow(dataset: Dataset, line: SaldoLine) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(dataset.account(line.accountId)?.name ?: "id:${line.accountId}", style = MaterialTheme.typography.bodyLarge)
            val currency = line.currencyId?.let { dataset.currency(it)?.name }
            Text(
                "${Strings.RECEIVED}: ${Formatter.amount(line.received)}  ${Strings.SPENT}: ${Formatter.amount(line.spent)}" +
                    (currency?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            Formatter.amount(line.balance),
            style = MaterialTheme.typography.titleMedium,
            color = if (line.balance < BigDecimal.ZERO) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun SaldoTotalRow(saldoState: SaldoState) {
    val total = saldoState.saldo.total
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(Strings.TOTAL, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            Text(
                "${Strings.RECEIVED}: ${Formatter.amount(total.received)}  ${Strings.SPENT}: ${Formatter.amount(total.spent)}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            Formatter.amount(total.balance),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = if (total.balance < BigDecimal.ZERO) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}
