// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.buildBankCategorizer
import kalita.agent.api.enqueueStatementDrafts
import kalita.agent.api.pendingStatementTransactions
import kalita.plugin.api.BankTransaction
import kalita.plugin.api.Categorizer
import kalita.plugin.api.PluginDescriptor
import kalita.plugin.api.StatementImporter
import kalita.plugin.reconcile.BankMappingStore
import kalita.plugin.reconcile.CategoryRuleStore
import kalita.plugin.reconcile.ReconLinkStore
import kalita.plugin.reconcile.ReconcileConfig
import kalita.plugin.reconcile.Reconciler
import kalita.plugin.reconcile.ReconciliationReport
import kalita.presentation.AppStrings
import kalita.presentation.ImportUiStrings
import kotlinx.coroutines.runBlocking
import java.io.File

/** Statement importers among the active plugins, for the «Плагины» menu and file-type filter. */
fun AppController.statementImporters(): List<Pair<PluginDescriptor, StatementImporter>> =
    plugins.extensions<StatementImporter>()

/** Runs [importerId]'s importer over [file]; a parse problem comes back as a failure result. */
fun AppController.readStatement(
    importerId: String,
    file: File,
): Result<List<BankTransaction>> {
    val importer =
        statementImporters().firstOrNull { it.first.id == importerId }?.second
            ?: return Result.failure(IllegalStateException(ImportUiStrings.importerNotActive(importerId)))
    return runCatching { runBlocking { importer.import(file.readBytes(), file.name) } }
}

fun AppController.bankMappings(): BankMappingStore? = currentDataDirectory?.let(::BankMappingStore)

fun AppController.reconLinks(): ReconLinkStore? = currentDataDirectory?.let(::ReconLinkStore)

fun AppController.enqueueStatement(transactions: List<BankTransaction>) {
    synchronized(this) {
        val dir = currentDataDirectory ?: error(AppStrings.NO_DATABASE_OPEN)
        val dataset = currentDataset()
        val categorizer =
            dataset?.let { buildBankCategorizer(dir, it, plugins.extensions<Categorizer>().map { p -> p.second }) }
        enqueueStatementDrafts(dir, dataset, transactions, categorizer)
    }
}

fun AppController.pendingStatements(): List<BankTransaction> =
    synchronized(this) {
        val dir = currentDataDirectory ?: error(AppStrings.NO_DATABASE_OPEN)
        pendingStatementTransactions(dir)
    }

/** The user's categorization rules (§11.3 step 5), stored next to the database. */
fun AppController.categoryRules(): CategoryRuleStore? = currentDataDirectory?.let(::CategoryRuleStore)

/** §11.3 reconciliation over the current dataset for one (bank account, currency) pair. */
fun AppController.reconcile(
    transactions: List<BankTransaction>,
    accountId: Long,
    currencyId: Long,
    config: ReconcileConfig = ReconcileConfig(),
): ReconciliationReport {
    val dataset = currentDataset() ?: return ReconciliationReport(emptyList(), emptyList(), 0, 0, null)
    val dir = currentDataDirectory
    val links = reconLinks()
    val categorizer =
        dir?.let { buildBankCategorizer(it, dataset, plugins.extensions<Categorizer>().map { p -> p.second }) }
    return runBlocking {
        Reconciler(dataset, config = config, categorizer = categorizer).reconcile(
            transactions,
            accountId,
            currencyId,
            links?.linkedBankTransactions().orEmpty(),
            links?.linkedRows().orEmpty(),
        )
    }
}
