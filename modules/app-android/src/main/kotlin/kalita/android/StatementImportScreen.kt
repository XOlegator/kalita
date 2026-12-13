// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.plugin.api.BankTransaction
import kalita.plugin.apibank.ApiBankStatementPlugin
import kalita.plugin.reconcile.CategoryRule
import kalita.plugin.reconcile.Decision
import kalita.plugin.reconcile.LinkKind
import kalita.plugin.reconcile.ReconcileConfig
import kalita.plugin.reconcile.ReconciliationReport
import kalita.plugin.statement.CsvPreview
import kalita.plugin.statement.StatementFilePlugin
import kalita.presentation.AndroidStatementStrings
import kalita.presentation.AppStrings
import kalita.presentation.DesktopStrings
import kalita.presentation.StatementUiStrings
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kotlinx.coroutines.launch
import java.math.BigDecimal

/** The duplicate control's unresolved questions about an import's [Decision.Create] rows; [rules]
 * ride along so the apply can remember them once the person's answers are in. */
private class ImportDuplicates(
    val session: DuplicateSession,
    val decisions: List<Decision>,
    val rules: List<CategoryRule>,
)

private data class ReconcileSelection(
    val accountId: Long,
    val currencyId: Long,
    val rateTolerance: Double,
    val amountTolerance: BigDecimal,
)

private fun readPickedDocument(
    resolver: ContentResolver,
    uri: Uri,
): Pair<String, ByteArray> {
    val pickedName =
        resolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: "statement.csv"
    val data = requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
    return pickedName to data
}

private fun mergeImportDuplicates(
    dataset: Dataset,
    pending: ImportDuplicates,
): List<Decision> {
    val creates = pending.decisions.filterIsInstance<Decision.Create>()
    val opsById = dataset.operations.associateBy { it.id }
    return pending.decisions.flatMap { decision ->
        if (decision !is Decision.Create) {
            listOf(decision)
        } else {
            val index = creates.indexOfFirst { it === decision }
            when (val outcome = pending.session.outcome(index)) {
                null, is DuplicateSession.Outcome.Write -> listOf(decision)
                is DuplicateSession.Outcome.Merge ->
                    listOf(Decision.Link(decision.proposal, outcome.rows.mapNotNull(opsById::get), LinkKind.MANUAL))
            }
        }
    }
}

private class StatementImportState {
    var bytes by mutableStateOf<ByteArray?>(null)
    var name by mutableStateOf("")
    var preview by mutableStateOf<CsvPreview?>(null)
    var transactions by mutableStateOf<List<BankTransaction>?>(null)
    var report by mutableStateOf<ReconciliationReport?>(null)
    var groupIndex by mutableIntStateOf(0)
    var error by mutableStateOf<String?>(null)
}

@Composable
internal fun StatementImportScreen(
    dataset: Dataset,
    controller: AndroidAppController,
    pendingOnly: Boolean = false,
    onBack: () -> Unit,
) {
    val importer = remember { StatementFilePlugin() }
    val ui = remember { StatementImportState() }
    val loadPending: () -> Unit = {
        // fold (not onSuccess/onFailure chaining) so the consumed result leaves the lambda
        // Unit-typed — a leftover Result<Unit> would trip the unused-return-value checker.
        runCatching { controller.pendingStatements() }.fold(
            onSuccess = { loaded ->
                ui.transactions = loaded
                ui.preview = null
                ui.report = null
                ui.groupIndex = 0
                ui.error = null
            },
            onFailure = { ui.error = it.message ?: it.toString() },
        )
    }

    LaunchedEffect(pendingOnly) { if (pendingOnly) loadPending() }
    val picker = rememberStatementDocumentPicker(importer, controller, ui)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text(Strings.IMPORT_TITLE)
        TextButton(onClick = onBack) { Text(AppStrings.BACK) }
        Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text(AndroidStatementStrings.STATEMENT_PICK_FILE) }
        Button(onClick = { loadPending() }) { Text(StatementUiStrings.STATEMENT_PENDING_MENU) }
        ui.error?.let { Text(it) }
        val csv = ui.preview
        val rawBytes = ui.bytes
        if (csv != null && rawBytes != null) {
            CsvMappingScreen(csv) { start, columns ->
                runCatching { controller.queueStatement(importer.importCsv(rawBytes, ui.name, start, columns)) }
                    .onSuccess { loaded ->
                        ui.transactions = loaded
                        ui.preview = null
                        ui.error = null
                    }.onFailure { ui.error = it.message ?: it.toString() }
            }
        }
        ui.transactions?.let { txs ->
            StatementGroupStep(
                dataset = dataset,
                controller = controller,
                transactions = txs,
                groupState = ui.groupIndex to ui.report,
                callbacks =
                    GroupStepCallbacks(
                        onReportChange = { ui.report = it },
                        onNextGroup = {
                            ui.report = null
                            ui.groupIndex++
                        },
                        onErrorChange = { ui.error = it },
                    ),
            )
        }
    }
}

@Composable
private fun rememberStatementDocumentPicker(
    importer: StatementFilePlugin,
    controller: AndroidAppController,
    ui: StatementImportState,
) = LocalContext.current.let { context ->
    val scope = rememberCoroutineScope()
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val (pickedName, data) = readPickedDocument(context.contentResolver, uri)
                val csvPreview = if (pickedName.endsWith(".csv", true)) importer.previewCsv(data) else null
                val loadedTxs =
                    if (csvPreview != null) {
                        null
                    } else if (pickedName.endsWith(".xls", true)) {
                        controller.queueStatement(ApiBankStatementPlugin().import(data, pickedName))
                    } else {
                        controller.queueStatement(importer.import(data, pickedName))
                    }
                ui.name = pickedName
                ui.bytes = data
                ui.preview = csvPreview
                ui.transactions = loadedTxs
                ui.report = null
                ui.groupIndex = 0
                ui.error = null
            }.onFailure { ui.error = it.message ?: it.toString() }
        }
    }
}

private data class GroupStepCallbacks(
    val onReportChange: (ReconciliationReport?) -> Unit,
    val onNextGroup: () -> Unit,
    val onErrorChange: (String?) -> Unit,
)

private data class ReconcileFormBinding(
    val account: Long?,
    val currency: Long?,
    val savedMappingsReady: Boolean,
    val onAccountChange: (Long) -> Unit,
    val onCurrencyChange: (Long) -> Unit,
)

@Composable
private fun StatementGroupStep(
    dataset: Dataset,
    controller: AndroidAppController,
    transactions: List<BankTransaction>,
    groupState: Pair<Int, ReconciliationReport?>,
    callbacks: GroupStepCallbacks,
) {
    val (groupIndex, report) = groupState
    val groups =
        remember(transactions) {
            transactions.groupBy { it.bankAccount to it.currency.uppercase() }.entries.toList()
        }
    if (groupIndex >= groups.size) {
        Text(
            if (groups.isEmpty()) AndroidStatementStrings.STATEMENT_EMPTY else AndroidStatementStrings.STATEMENT_DONE,
        )
        return
    }
    val group = groups[groupIndex]
    val mappings = controller.bankMappings() ?: return Text(AndroidStatementStrings.STATEMENT_MAPPINGS_UNAVAILABLE)
    val savedMappings = readSavedGroupMappings(groupIndex, transactions, mappings)
    val (defaultAccount, defaultCurrency) =
        remember(groupIndex, transactions, savedMappings) {
            initialGroupSelection(dataset, savedMappings, group.key)
        }
    var account by remember(groupIndex, transactions) { mutableStateOf(defaultAccount) }
    var currency by remember(groupIndex, transactions) { mutableStateOf(defaultCurrency) }
    Text("${group.key.first} · ${group.key.second}")
    val activeAccount = account
    if (report == null || activeAccount == null) {
        StatementReconcileForm(
            dataset = dataset,
            binding =
                ReconcileFormBinding(
                    account = account,
                    currency = currency,
                    savedMappingsReady = savedMappings != null,
                    onAccountChange = { account = it },
                    onCurrencyChange = { currency = it },
                ),
            onReconcile = { selection ->
                runCatching {
                    mappings.setAccount(group.key.first, selection.accountId)
                    mappings.setCurrency(group.key.second, selection.currencyId)
                    val config =
                        ReconcileConfig(
                            rateTolerance = selection.rateTolerance,
                            amountTolerance = selection.amountTolerance,
                        )
                    callbacks.onReportChange(
                        controller.reconcile(group.value, selection.accountId, selection.currencyId, config),
                    )
                    callbacks.onErrorChange(null)
                }.onFailure { callbacks.onErrorChange(it.message ?: it.toString()) }
            },
        )
    } else {
        StatementReconcileResult(dataset, controller, activeAccount to report, callbacks)
    }
}

private fun initialGroupSelection(
    dataset: Dataset,
    savedMappings: kalita.plugin.reconcile.BankMappingStore.Mappings?,
    groupKey: Pair<String, String>,
): Pair<Long?, Long?> {
    val account =
        savedMappings?.accounts?.get(groupKey.first)?.takeIf { id ->
            dataset.accounts.any { it.id == id && !it.deleted }
        }
    val currency =
        savedMappings?.currencies?.get(groupKey.second)?.takeIf { id ->
            dataset.currencies.any { it.id == id && !it.deleted }
        } ?: dataset.currencies.firstOrNull { it.name.equals(groupKey.second, true) && !it.deleted }?.id
    return account to currency
}

@Composable
private fun StatementReconcileForm(
    dataset: Dataset,
    binding: ReconcileFormBinding,
    onReconcile: suspend (ReconcileSelection) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var matchForeign by remember { mutableStateOf(true) }
    var tolerance by remember { mutableStateOf("1") }
    var amountTolerance by remember { mutableStateOf("0") }

    PickerField(
        label = Strings.ACCOUNT,
        selectedText = dataset.account(binding.account)?.name ?: "—",
        items = dataset.accounts.filter { !it.deleted },
        itemText = { it.name ?: "id:${it.id}" },
        onSelect = { binding.onAccountChange(it.id) },
    )
    PickerField(
        label = Strings.CURRENCY,
        selectedText = dataset.currency(binding.currency)?.name ?: "—",
        items = dataset.currencies.filter { !it.deleted },
        itemText = { it.name ?: "id:${it.id}" },
        onSelect = { binding.onCurrencyChange(it.id) },
    )
    Row {
        Checkbox(checked = matchForeign, onCheckedChange = { matchForeign = it })
        Text(DesktopStrings.RECON_CROSS_CURRENCY)
    }
    val rateTolerance = if (matchForeign) rateTolerancePercent(tolerance) else -1.0
    if (matchForeign) {
        OutlinedTextField(
            value = tolerance,
            onValueChange = { tolerance = it },
            label = { Text(AndroidStatementStrings.STATEMENT_RATE_TOLERANCE_LABEL) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            isError = rateTolerance == null,
            singleLine = true,
        )
    }
    val amountTol = amountToleranceValue(amountTolerance)
    OutlinedTextField(
        value = amountTolerance,
        onValueChange = { amountTolerance = it },
        label = { Text(AndroidStatementStrings.STATEMENT_AMOUNT_TOLERANCE_LABEL) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = amountTol == null,
        singleLine = true,
    )
    val selection =
        buildReconcileSelection(binding.savedMappingsReady, binding.account, binding.currency, rateTolerance, amountTol)
    Button(
        enabled = selection != null,
        onClick = { selection?.let { valid -> scope.launch { onReconcile(valid) } } },
    ) { Text(AndroidStatementStrings.STATEMENT_RECONCILE_BUTTON) }
}

private fun buildReconcileSelection(
    savedMappingsReady: Boolean,
    account: Long?,
    currency: Long?,
    rateTolerance: Double?,
    amountTolerance: BigDecimal?,
): ReconcileSelection? =
    when {
        !savedMappingsReady || account == null || currency == null -> null
        rateTolerance == null || amountTolerance == null -> null
        else -> ReconcileSelection(account, currency, rateTolerance, amountTolerance)
    }

@Composable
private fun StatementReconcileResult(
    dataset: Dataset,
    controller: AndroidAppController,
    target: Pair<Long, ReconciliationReport>,
    callbacks: GroupStepCallbacks,
) {
    val (accountId, report) = target
    var importDuplicates by remember(report) { mutableStateOf<ImportDuplicates?>(null) }

    fun applyImport(
        decisions: List<Decision>,
        rules: List<CategoryRule>,
        plan: DuplicatePlan,
    ) {
        runCatching { controller.applyImport(decisions, accountId, plan) }
            .onSuccess { result ->
                when (result) {
                    is SubmitResult.Applied -> {
                        callbacks.onNextGroup()
                        val ruleError =
                            runCatching {
                                rules.asReversed().forEach { controller.categoryRules()?.add(it) }
                            }.exceptionOrNull()
                        callbacks.onErrorChange(ruleError?.let { it.message ?: it.toString() })
                    }
                    is SubmitResult.Failed -> callbacks.onErrorChange(result.reason)
                    is SubmitResult.Conflicts -> callbacks.onErrorChange(AndroidStatementStrings.STATEMENT_CONFLICTS)
                }
            }.onFailure {
                callbacks.onReportChange(null)
                callbacks.onErrorChange(it.message ?: it.toString())
            }
    }

    ReconciliationScreen(
        dataset = dataset,
        report = report,
        onApply = { decisions, rules ->
            // The duplicate control over the rows to create — a bank import is the
            // classic way a receipt already entered by hand turns into a duplicate.
            val dupReport = controller.importDuplicateReport(decisions)
            if (dupReport == null || dupReport.clean) {
                applyImport(decisions, rules, DuplicatePlan())
            } else {
                val creates = decisions.filterIsInstance<Decision.Create>()
                val candidates =
                    creates.map { d ->
                        val tx = d.proposal.transaction
                        DuplicateCandidate("${tx.postedAt} ${tx.amount} · ${tx.description}", d.draft)
                    }
                importDuplicates =
                    ImportDuplicates(DuplicateSession(candidates, dupReport, DuplicateSource.IMPORT), decisions, rules)
            }
        },
        onSkip = callbacks.onNextGroup,
    )
    importDuplicates?.let { pending ->
        DuplicateResolveDialog(
            session = pending.session,
            dataset = dataset,
            onFinished = { result ->
                importDuplicates = null
                if (result == DuplicateSessionResult.APPLIED) {
                    applyImport(mergeImportDuplicates(dataset, pending), pending.rules, pending.session.plan())
                }
            },
        )
    }
}

@Composable
private fun readSavedGroupMappings(
    groupIndex: Int,
    transactions: List<BankTransaction>,
    mappings: kalita.plugin.reconcile.BankMappingStore,
): kalita.plugin.reconcile.BankMappingStore.Mappings? {
    val loadedMappings = remember(groupIndex, transactions) { runCatching { mappings.read() } }
    loadedMappings.exceptionOrNull()?.let { Text(it.message ?: it.toString()) }
    return loadedMappings.getOrNull()
}
