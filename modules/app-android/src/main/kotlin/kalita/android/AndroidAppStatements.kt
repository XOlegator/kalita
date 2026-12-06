// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.plugin.api.BankTransaction
import kalita.plugin.reconcile.BankMappingStore
import kalita.plugin.reconcile.BankTransactionInbox
import kalita.plugin.reconcile.CategorizerChain
import kalita.plugin.reconcile.CategoryRuleStore
import kalita.plugin.reconcile.HistoryCategorizer
import kalita.plugin.reconcile.ReconLinkStore
import kalita.plugin.reconcile.ReconcileConfig
import kalita.plugin.reconcile.Reconciler
import kalita.plugin.reconcile.ReconciliationReport
import kalita.plugin.reconcile.RuleCategorizer
import kalita.plugin.reconcile.inboxKey
import kalita.plugin.reconcile.key
import kalita.storage.local.defaultDataDirectory

fun AndroidAppController.bankMappings(): BankMappingStore? =
    session?.let { BankMappingStore(defaultDataDirectory(databaseFile)) }

fun AndroidAppController.categoryRules(): CategoryRuleStore? =
    session?.let { CategoryRuleStore(defaultDataDirectory(databaseFile)) }

internal fun AndroidAppController.reconLinks(): ReconLinkStore? =
    session?.let { ReconLinkStore(defaultDataDirectory(databaseFile)) }

fun AndroidAppController.queueStatement(transactions: List<BankTransaction>): List<BankTransaction> =
    synchronized(this) {
        checkNotNull(session) { "Нет открытой базы" }
        val inbox = BankTransactionInbox(defaultDataDirectory(databaseFile))
        val linked = checkNotNull(reconLinks()).linkedBankTransactions()
        inbox.add(transactions.filter { it.key !in linked })
        val keys = transactions.map { it.inboxKey() }.toSet()
        inbox.read().filter { it.inboxKey() in keys && it.key !in linked }
    }

fun AndroidAppController.pendingStatements(): List<BankTransaction> =
    synchronized(this) {
        checkNotNull(session) { "Нет открытой базы" }
        val linked = checkNotNull(reconLinks()).linkedBankTransactions()
        BankTransactionInbox(defaultDataDirectory(databaseFile)).read().filter { it.key !in linked }
    }

suspend fun AndroidAppController.reconcile(
    transactions: List<BankTransaction>,
    accountId: Long,
    currencyId: Long,
    config: ReconcileConfig = ReconcileConfig(),
): ReconciliationReport {
    val dataset = (state.value as AndroidAppState.Ready).dataset
    val links = reconLinks()
    val categorizer =
        CategorizerChain(
            listOf(RuleCategorizer(categoryRules()?.read().orEmpty(), dataset), HistoryCategorizer(dataset)),
        )
    return Reconciler(dataset, config, categorizer = categorizer).reconcile(
        transactions,
        accountId,
        currencyId,
        links?.linkedBankTransactions().orEmpty(),
        links?.linkedRows().orEmpty(),
    )
}
