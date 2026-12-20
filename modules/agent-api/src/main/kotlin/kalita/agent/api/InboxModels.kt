// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.OperationDraft
import kalita.plugin.api.BankTransaction
import kalita.plugin.reconcile.BankTransactionKey
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

const val INBOX_STATUS_PENDING = "pending"
const val INBOX_STATUS_APPROVED = "approved"
const val INBOX_STATUS_REJECTED = "rejected"
const val INBOX_STATUS_APPLYING = "applying"

/**
 * Bank statement transaction metadata stored on a unified [InboxEntry] so bank drafts keep
 * FR-B6 idempotency (`ReconLinkStore`), original posted/foreign-currency details, and batch
 * reconciliation (`StatementImportDialog` / `StatementImportScreen`) without a separate store.
 */
data class BankTxMeta(
    val source: String,
    val externalId: String,
    val bankAccount: String,
    val postedAt: LocalDate,
    val operationAt: LocalDateTime? = null,
    val amount: BigDecimal,
    val currency: String,
    val originalAmount: BigDecimal? = null,
    val originalCurrency: String? = null,
    val description: String,
    val merchant: String? = null,
    val mcc: String? = null,
) {
    val key: String get() = "$source|$externalId"
    val inboxKey: BankTransactionKey get() = BankTransactionKey(source, externalId)

    fun toBankTransaction(): BankTransaction =
        BankTransaction(
            source = source,
            externalId = externalId,
            bankAccount = bankAccount,
            postedAt = postedAt,
            operationAt = operationAt,
            amount = amount,
            currency = currency,
            originalAmount = originalAmount,
            originalCurrency = originalCurrency,
            description = description,
            merchant = merchant,
            mcc = mcc,
            status = BankTransaction.Status.Posted,
        )

    companion object {
        fun from(tx: BankTransaction): BankTxMeta =
            BankTxMeta(
                source = tx.source,
                externalId = tx.externalId,
                bankAccount = tx.bankAccount,
                postedAt = tx.postedAt,
                operationAt = tx.operationAt,
                amount = tx.amount,
                currency = tx.currency,
                originalAmount = tx.originalAmount,
                originalCurrency = tx.originalCurrency,
                description = tx.description,
                merchant = tx.merchant,
                mcc = tx.mcc,
            )
    }
}

/**
 * Group-level receipt metadata stored alongside line [InboxEntry] rows in the unified inbox so
 * multi-line receipts retain their header, original agent suggestions, unfinished review state, and
 * resolution for `get_receipt_proposal` / `receipt-learning.jsonl`.
 */
data class ReceiptGroupMeta(
    val groupId: String,
    val createdAt: Instant,
    val device: String,
    val clientRequestId: String,
    val merchant: String?,
    val date: LocalDate?,
    val currencyId: Long?,
    val accountFromId: Long?,
    val total: BigDecimal?,
    val note: String?,
    val imagePath: String?,
    val mergeByItem: Boolean = true,
    val duplicateWarning: String? = null,
    val lines: List<ReceiptLine>,
    val status: String = RECEIPT_STATUS_PENDING,
    val reviewDraft: ReceiptReviewDraft? = null,
    val resolution: ReceiptResolution? = null,
    val cloudReceiptId: String? = null,
)

/**
 * One draft operation in the unified inbox (`<dataDirectory>/inbox.jsonl`), shared across AI
 * agents, receipt recognition, and bank statement imports. Incomplete fields are allowed until
 * confirmation (`OperationRules` runs before writing to `Data.mdb`).
 */
data class InboxEntry(
    val id: String,
    val createdAt: Instant,
    val device: String,
    val clientRequestId: String,
    val draft: OperationDraft,
    val status: String,
    val groupId: String? = null,
    val agentBudgetItemId: Long? = null,
    val originIndex: Int? = null,
    val bankTx: BankTxMeta? = null,
)

internal data class NewInboxEntry(
    val draft: OperationDraft,
    val device: String,
    val clientRequestId: String,
    val status: String = INBOX_STATUS_PENDING,
    val groupId: String? = null,
    val agentBudgetItemId: Long? = null,
    val originIndex: Int? = null,
    val bankTx: BankTxMeta? = null,
)

internal data class InboxSnapshot(
    val entries: List<InboxEntry>,
    val groups: List<ReceiptGroupMeta>,
)

internal data class LegacyMigrationResult(
    val changed: Boolean,
    val migratedFiles: List<java.io.File>,
)

internal data class ApprovedSideEffectContext(
    val dataDirectory: java.io.File,
    val dataset: kalita.core.Dataset,
    val entries: List<InboxEntry>,
    val inserts: List<Int>,
    val tempKeysByIndex: Map<Int, kalita.storage.api.TempKey>,
    val appliedTempKeys: Map<kalita.storage.api.TempKey, Long>,
    val plan: kalita.core.DuplicatePlan,
    val matchedRowsByIndex: Map<Int, List<Long>>,
    val changeSetId: String?,
)

data class UnifiedReceiptCompleteContext(
    val dataDirectory: java.io.File,
    val dataset: kalita.core.Dataset,
    val model: ReceiptReviewModel,
    val changeSetId: String?,
    val insertedTempKeys: List<kalita.storage.api.TempKey>,
    val appliedTempKeys: Map<kalita.storage.api.TempKey, Long>,
    val plan: kalita.core.DuplicatePlan,
    val matchedRowIds: List<Long> = emptyList(),
    val device: String = "desktop",
)
