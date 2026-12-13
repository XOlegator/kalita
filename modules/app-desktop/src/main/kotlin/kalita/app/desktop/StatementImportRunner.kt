// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.widgets.QDialog
import io.qt.widgets.QFileDialog
import io.qt.widgets.QMessageBox
import io.qt.widgets.QWidget
import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateControl
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.Operation
import kalita.plugin.api.BankTransaction
import kalita.plugin.reconcile.BankMappingStore
import kalita.plugin.reconcile.Decision
import kalita.plugin.reconcile.LinkKind
import kalita.plugin.reconcile.ReconcileConfig
import kalita.plugin.statement.StatementFilePlugin
import kalita.presentation.ImportStrings
import kalita.presentation.StatementUiStrings
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val IMPORT_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

internal fun LocalDate?.fmtImport(): String = this?.format(IMPORT_DATE_FORMAT).orEmpty()

internal fun BigDecimal?.fmtImport(): String = this?.setScale(2, RoundingMode.HALF_UP)?.toPlainString().orEmpty()

internal fun describeImportOperation(
    dataset: Dataset,
    op: Operation,
): String =
    "${op.date.fmtImport()} ${op.amount.fmtImport()} · ${dataset.budgetItem(op.budgetItemId)?.name ?: "—"}" +
        dataset
            .counterparty(op.counterpartyId)
            ?.name
            ?.let { " · $it" }
            .orEmpty() +
        op.comment
            ?.takeIf { it.isNotBlank() }
            ?.let { " · $it" }
            .orEmpty()

/**
 * «Плагины → <импортёр> → Импортировать выписку…» end to end (dev_plan.md §11.4, FR-B1…FR-B6):
 * pick the file → the importer plugin reads it → missing account/currency mappings are asked once
 * (FR-B3) → the reconciler's proposals are shown per (account, currency) group → the user's
 * decisions are applied as one change set, with links remembered for the next import.
 */
internal fun runStatementImport(
    parent: QWidget,
    controller: AppController,
    importerId: String,
    extensions: Set<String>,
) {
    if (controller.state.value !is AppState.Ready) {
        QMessageBox.information(parent, Strings.IMPORT_TITLE, Strings.RECEIPT_NO_DATABASE)
        return
    }
    val filter = extensions.joinToString(" ") { "*.$it" }
    val picked =
        QFileDialog
            .getOpenFileName(
                parent,
                Strings.IMPORT_OPEN_TITLE,
                System.getProperty("user.home"),
                StatementUiStrings.statementFileFilter(filter),
            )?.result
    val transactions =
        picked
            ?.takeIf { it.isNotEmpty() }
            ?.let { readStatementTransactions(parent, controller, importerId, File(it)) }
            ?: return
    try {
        val ready = controller.state.value as? AppState.Ready
        val mappings = controller.bankMappings()
        val mapped =
            ready == null ||
                mappings == null ||
                ensureMappings(parent, ready.dataset, mappings, transactions)
        if (mapped) {
            controller.enqueueStatement(transactions)
            runPendingStatements(parent, controller)
        }
    } catch (e: java.io.IOException) {
        QMessageBox.critical(
            parent,
            Strings.IMPORT_TITLE,
            StatementUiStrings.statementSaveInboxError(e.message ?: e.toString()),
        )
    } catch (e: IllegalStateException) {
        QMessageBox.critical(
            parent,
            Strings.IMPORT_TITLE,
            StatementUiStrings.statementSaveInboxError(e.message ?: e.toString()),
        )
    }
}

private fun readStatementTransactions(
    parent: QWidget,
    controller: AppController,
    importerId: String,
    file: File,
): List<BankTransaction>? {
    val manual =
        importerId == StatementFilePlugin.ID &&
            file.extension.equals("csv", ignoreCase = true) &&
            askLocalizedYesNo(parent, Strings.IMPORT_TITLE, StatementUiStrings.STATEMENT_MANUAL_CSV_PROMPT)
    val result =
        if (manual) {
            runCatching {
                val bytes = file.readBytes()
                val dialog = CsvMappingDialog(parent, bytes, file.name)
                if (dialog.exec() == QDialog.DialogCode.Accepted.value()) dialog.transactions else emptyList()
            }
        } else {
            controller.readStatement(importerId, file)
        }
    return result
        .getOrElse { e ->
            QMessageBox.critical(
                parent,
                Strings.IMPORT_TITLE,
                StatementUiStrings.statementReadError(e.message ?: e.toString()),
            )
            null
        }?.takeIf { !manual || it.isNotEmpty() }
}

internal fun runPendingStatements(
    parent: QWidget,
    controller: AppController,
) {
    try {
        reconcilePendingStatements(parent, controller)
    } catch (e: java.io.IOException) {
        QMessageBox.critical(
            parent,
            Strings.IMPORT_TITLE,
            StatementUiStrings.statementProcessError(e.message ?: e.toString()),
        )
    } catch (e: IllegalStateException) {
        QMessageBox.critical(
            parent,
            Strings.IMPORT_TITLE,
            StatementUiStrings.statementProcessError(e.message ?: e.toString()),
        )
    } catch (e: IllegalArgumentException) {
        QMessageBox.critical(
            parent,
            Strings.IMPORT_TITLE,
            StatementUiStrings.statementProcessError(e.message ?: e.toString()),
        )
    }
}

private fun reconcilePendingStatements(
    parent: QWidget,
    controller: AppController,
) {
    val ready = controller.state.value as? AppState.Ready
    val transactions = if (ready != null) controller.pendingStatements() else emptyList()
    if (ready != null && transactions.isEmpty()) {
        QMessageBox.information(parent, Strings.IMPORT_TITLE, StatementUiStrings.STATEMENT_NO_PENDING)
    }
    if (ready == null || transactions.isEmpty()) return
    val configDialog = ReconcileConfigDialog(parent)
    val mappings =
        if (configDialog.exec() == QDialog.DialogCode.Accepted.value()) {
            controller.bankMappings()?.takeIf { ensureMappings(parent, ready.dataset, it, transactions) }
        } else {
            null
        }
    if (mappings == null) return
    val config = configDialog.config()
    val groups = transactions.groupBy { it.bankAccount to it.currency.uppercase() }
    for ((key, group) in groups) {
        reconcileImportGroup(parent, controller, ImportGroupParams(mappings, config, key, group))
    }
}

private data class ImportGroupParams(
    val mappings: BankMappingStore,
    val config: ReconcileConfig,
    val key: Pair<String, String>,
    val group: List<BankTransaction>,
)

private fun reconcileImportGroup(
    parent: QWidget,
    controller: AppController,
    params: ImportGroupParams,
) {
    val accountId = params.mappings.accountFor(params.key.first)
    val currencyId = params.mappings.currencyFor(params.key.second)
    val dataset = (controller.state.value as? AppState.Ready)?.dataset
    if (accountId == null || currencyId == null || dataset == null) return
    val report = controller.reconcile(params.group, accountId, currencyId, params.config)
    val accountName = dataset.account(accountId)?.name ?: params.key.first
    if (report.proposals.isEmpty() && report.notInBank.isEmpty()) {
        QMessageBox.information(
            parent,
            Strings.IMPORT_TITLE,
            "$accountName, ${params.key.second}: ${Strings.IMPORT_NOTHING}\n" +
                ImportStrings.importSummary(
                    null,
                    params.group.size - report.skippedPending,
                    report.skippedAlreadyLinked,
                    report.skippedPending,
                ),
        )
        return
    }
    val dialog = StatementImportDialog(parent, dataset, report, accountId, "$accountName · ${params.key.second}")
    if (dialog.exec() == QDialog.DialogCode.Accepted.value()) {
        applyImportDecisions(parent, controller, dataset, accountId, dialog)
    }
}

private fun applyImportDecisions(
    parent: QWidget,
    controller: AppController,
    dataset: Dataset,
    accountId: Long,
    dialog: StatementImportDialog,
) {
    val decisions = dialog.decisions()
    val resolved = resolveImportDuplicates(parent, controller, dataset, decisions) ?: return
    when (val result = controller.applyImport(resolved.decisions, accountId, resolved.plan)) {
        is SubmitResult.Applied -> {
            val rules = dialog.rulesToRemember()
            controller.categoryRules()?.let { store -> rules.asReversed().forEach(store::add) }
            QMessageBox.information(
                parent,
                Strings.IMPORT_TITLE,
                ImportStrings.importApplied(
                    created = decisions.count { it is Decision.Create },
                    moved = decisions.count { it is Decision.MoveToAccount },
                    linked = decisions.count { it is Decision.Link },
                    ignored = decisions.count { it is Decision.Ignore },
                ) + if (rules.isEmpty()) "" else "\n" + ImportStrings.rulesRemembered(rules.size),
            )
        }
        is SubmitResult.Conflicts ->
            QMessageBox.warning(
                parent,
                Strings.IMPORT_TITLE,
                StatementUiStrings.statementConflicts(result.conflicts.size),
            )
        is SubmitResult.Failed -> QMessageBox.critical(parent, Strings.IMPORT_TITLE, result.reason)
    }
}

/**
 * The duplicate control's answer for the import's new rows ([Decision.Create]): «оставить старую»
 * turns the creation into a [Decision.Link] to those rows and their enrichment goes into the plan;
 * «заменить» keeps the creation and marks the old rows deleted; «записать обе» just creates.
 * `null` — the person deferred or cancelled: leave the statement in the inbox untouched.
 */
internal class ResolvedImport(
    val decisions: List<Decision>,
    val plan: DuplicatePlan,
)

internal fun resolveImportDuplicates(
    parent: QWidget,
    controller: AppController,
    dataset: Dataset,
    decisions: List<Decision>,
): ResolvedImport? {
    val creates = decisions.withIndex().filter { it.value is Decision.Create }
    val candidates =
        creates.map { (_, d) ->
            val tx = (d as Decision.Create).proposal.transaction
            DuplicateCandidate("${tx.postedAt.fmtImport()} ${tx.amount.fmtImport()} · ${tx.description}", d.draft)
        }
    val report =
        if (creates.isEmpty()) {
            null
        } else {
            try {
                DuplicateControl.check(dataset, candidates, options = controller.duplicateOptions())
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        }
    if (report == null || report.clean) return ResolvedImport(decisions, DuplicatePlan())
    val session = DuplicateSession(candidates, report, DuplicateSource.IMPORT)
    return when (DuplicateConflictDialog(parent, dataset, session).run()) {
        DuplicateConflictDialog.Result.Applied -> {
            val opsById = dataset.operations.associateBy { it.id }
            val merged =
                decisions.flatMapIndexed { di, d ->
                    if (d !is Decision.Create) {
                        listOf(d)
                    } else {
                        val candidateIndex = creates.indexOfFirst { it.index == di }
                        when (val outcome = session.outcome(candidateIndex)) {
                            null, is DuplicateSession.Outcome.Write -> listOf(d)
                            is DuplicateSession.Outcome.Merge ->
                                listOf(
                                    Decision.Link(d.proposal, outcome.rows.mapNotNull(opsById::get), LinkKind.MANUAL),
                                )
                        }
                    }
                }
            ResolvedImport(merged, session.plan())
        }
        DuplicateConflictDialog.Result.Later, DuplicateConflictDialog.Result.Cancelled -> null
    }
}

private fun ensureMappings(
    parent: QWidget,
    dataset: Dataset,
    store: BankMappingStore,
    transactions: List<BankTransaction>,
): Boolean {
    val accounts = transactions.map { it.bankAccount }.distinct().filter { store.accountFor(it) == null }
    val currencies = transactions.map { it.currency.uppercase() }.distinct().filter { store.currencyFor(it) == null }
    if (accounts.isEmpty() && currencies.isEmpty()) return true
    val dialog = BankMappingDialog(parent, dataset, store, accounts, currencies, requireAll = true)
    return dialog.exec() == QDialog.DialogCode.Accepted.value()
}
