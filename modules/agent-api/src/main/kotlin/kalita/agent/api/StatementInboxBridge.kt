// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.plugin.api.BankTransaction
import kalita.plugin.api.Categorizer
import kalita.plugin.reconcile.BankMappingStore
import kalita.plugin.reconcile.BankTransactionKey
import kalita.plugin.reconcile.CategorizerChain
import kalita.plugin.reconcile.CategoryRuleStore
import kalita.plugin.reconcile.HistoryCategorizer
import kalita.plugin.reconcile.ReconLinkStore
import kalita.plugin.reconcile.RuleCategorizer
import kalita.plugin.reconcile.inboxKey
import kalita.plugin.reconcile.key
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Shared bank statement ↔ unified inbox bridge (dev_plan.md §11.4, Этап U2): converts unlinked
 * `Posted` bank transactions into pending [InboxEntry] items with [BankTxMeta], using
 * [BankMappingStore] and [CategorizerChain] when a [Dataset] is open.
 */
fun enqueueStatementDrafts(
    dataDirectory: File,
    dataset: Dataset?,
    transactions: List<BankTransaction>,
    categorizer: Categorizer? = null,
): List<BankTransaction> {
    val store = InboxStore(dataDirectory)
    val keys = transactions.map { it.inboxKey() }.toSet()
    return store.locked {
        val snap = readSnapshot()
        val linked = ReconLinkStore(dataDirectory).linkedBankTransactions()
        val mappings = BankMappingStore(dataDirectory).read()
        val existingKeys =
            snap.entries
                .filter { it.status == INBOX_STATUS_PENDING || it.status == INBOX_STATUS_APPLYING }
                .mapNotNullTo(HashSet()) { it.bankTx?.key }
        val toAdd =
            transactions
                .filter { it.status == BankTransaction.Status.Posted && it.key !in linked && existingKeys.add(it.key) }
                .map { tx ->
                    NewInboxEntry(
                        draft = buildBankOperationDraft(tx, dataset, mappings, categorizer),
                        device = "import:${tx.source}",
                        clientRequestId = "bank:${tx.source}:${tx.externalId}",
                        bankTx = BankTxMeta.from(tx),
                    )
                }
        if (toAdd.isNotEmpty()) addBatch(toAdd)
        readAll()
            .asSequence()
            .filter { it.status == INBOX_STATUS_PENDING }
            .mapNotNull { it.bankTx }
            .filter { it.inboxKey in keys && it.key !in linked }
            .map { it.toBankTransaction() }
            .toList()
    }
}

fun pendingStatementTransactions(dataDirectory: File): List<BankTransaction> {
    val linked = ReconLinkStore(dataDirectory).linkedBankTransactions()
    return InboxStore(dataDirectory)
        .readAll()
        .asSequence()
        .filter { it.status == INBOX_STATUS_PENDING }
        .mapNotNull { it.bankTx }
        .filter { it.key !in linked }
        .map { it.toBankTransaction() }
        .toList()
}

fun removePendingStatementTransactions(
    dataDirectory: File,
    keys: Set<BankTransactionKey>,
) {
    if (keys.isEmpty()) return
    InboxStore(dataDirectory).locked { removePendingBankEntries(keys) }
}

fun buildBankCategorizer(
    dataDirectory: File,
    dataset: Dataset,
    pluginCategorizers: List<Categorizer> = emptyList(),
): Categorizer {
    val userRules = RuleCategorizer(CategoryRuleStore(dataDirectory).read(), dataset)
    return CategorizerChain(listOf(userRules) + pluginCategorizers + HistoryCategorizer(dataset))
}

private fun buildBankOperationDraft(
    tx: BankTransaction,
    dataset: Dataset?,
    mappings: BankMappingStore.Mappings,
    categorizer: Categorizer?,
): OperationDraft {
    val accountId = mappings.accounts[tx.bankAccount]
    val currencyId = mappings.currencies[tx.currency.uppercase()]
    val isExpense = tx.amount.signum() < 0
    val kind = if (isExpense) OperationKind.Expense else OperationKind.Income
    val typeId = dataset?.operationTypes?.firstOrNull { !it.deleted && it.kind == kind }?.id
    val suggestion = categorizer?.let { runBlocking { it.suggest(tx.description, tx.merchant, tx.mcc) } }?.firstOrNull()
    val budgetItemId = suggestion?.budgetItemId
    val counterpartyId =
        suggestion?.counterpartyId
            ?: tx.merchant
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { name ->
                    dataset?.counterparties?.firstOrNull { !it.deleted && it.name.equals(name, ignoreCase = true) }?.id
                }
    return OperationDraft(
        date = tx.postedAt,
        amount = tx.amount.abs(),
        currencyId = currencyId,
        budgetItemId = budgetItemId,
        typeId = typeId,
        comment = bankDescription(tx),
        counterpartyId = counterpartyId,
        accountFrom = if (isExpense) accountId else null,
        accountTo = if (!isExpense) accountId else null,
    )
}
