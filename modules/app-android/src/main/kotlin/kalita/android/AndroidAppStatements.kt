// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.agent.api.buildBankCategorizer
import kalita.agent.api.enqueueStatementDrafts
import kalita.agent.api.pendingStatementTransactions
import kalita.plugin.api.BankTransaction
import kalita.plugin.reconcile.BankMappingStore
import kalita.plugin.reconcile.CategoryRuleStore
import kalita.plugin.reconcile.ReconLinkStore
import kalita.plugin.reconcile.ReconcileConfig
import kalita.plugin.reconcile.Reconciler
import kalita.plugin.reconcile.ReconciliationReport
import kalita.presentation.AppStrings
import kalita.storage.local.defaultDataDirectory

fun AndroidAppController.bankMappings(): BankMappingStore? =
    session?.let { BankMappingStore(defaultDataDirectory(databaseFile)) }

fun AndroidAppController.categoryRules(): CategoryRuleStore? =
    session?.let { CategoryRuleStore(defaultDataDirectory(databaseFile)) }

internal fun AndroidAppController.reconLinks(): ReconLinkStore? =
    session?.let { ReconLinkStore(defaultDataDirectory(databaseFile)) }

fun AndroidAppController.queueStatement(transactions: List<BankTransaction>): List<BankTransaction> =
    synchronized(this) {
        checkNotNull(session) { AppStrings.NO_DATABASE_OPEN }
        val dir = defaultDataDirectory(databaseFile)
        val dataset = (state.value as? AndroidAppState.Ready)?.dataset
        val categorizer = dataset?.let { buildBankCategorizer(dir, it) }
        enqueueStatementDrafts(dir, dataset, transactions, categorizer)
    }

fun AndroidAppController.pendingStatements(): List<BankTransaction> =
    synchronized(this) {
        checkNotNull(session) { AppStrings.NO_DATABASE_OPEN }
        pendingStatementTransactions(defaultDataDirectory(databaseFile))
    }

suspend fun AndroidAppController.reconcile(
    transactions: List<BankTransaction>,
    accountId: Long,
    currencyId: Long,
    config: ReconcileConfig = ReconcileConfig(),
): ReconciliationReport {
    val dataset = (state.value as AndroidAppState.Ready).dataset
    val links = reconLinks()
    val categorizer = buildBankCategorizer(defaultDataDirectory(databaseFile), dataset)
    return Reconciler(dataset, config, categorizer = categorizer).reconcile(
        transactions,
        accountId,
        currencyId,
        links?.linkedBankTransactions().orEmpty(),
        links?.linkedRows().orEmpty(),
    )
}
