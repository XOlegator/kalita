// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.plugin.reconcile.LinkKind
import kalita.plugin.reconcile.ReconLink
import kalita.plugin.reconcile.ReconLinkStore
import kalita.presentation.Strings
import java.io.File
import java.math.BigDecimal
import java.time.Instant

fun inboxEntryToReceiptProposal(
    dataDirectory: File,
    dataset: Dataset,
    entryId: String,
): ReceiptProposal? =
    InboxStore(dataDirectory).locked {
        val entry = find(entryId)
        val group = entry?.groupId?.let { findGroup(it) } ?: findGroup(entryId)
        when {
            group != null -> group.toProposal()
            entry != null -> singleEntryProposal(entry, dataset)
            else -> null
        }
    }

fun inboxEntryHasBankTx(
    dataDirectory: File,
    id: String,
): Boolean =
    InboxStore(dataDirectory).locked {
        readAll().any { (it.id == id || it.groupId == id) && it.bankTx != null }
    }

fun saveUnifiedReceiptDraft(
    dataDirectory: File,
    dataset: Dataset?,
    model: ReceiptReviewModel,
) {
    InboxStore(dataDirectory).locked {
        val id = model.proposal.id
        if (findGroup(id) != null) {
            updateReceiptDraft(id, model.reviewDraft(), dataset)
        } else {
            val entry = find(id) ?: return@locked
            val draft = model.reviewDraft()
            if (draft.rows.size == 1 && draft.duplicateWarning == null) {
                val row = draft.rows.single()
                val updated =
                    updatedSingleDraft(entry.draft, draft, row, dataset)
                updateDraft(entry.id, updated)
            } else {
                promoteSingleEntryToGroup(entry, model, draft, dataset)
            }
        }
    }
}

fun completeUnifiedReceipt(ctx: UnifiedReceiptCompleteContext) {
    val savedProposal =
        InboxStore(ctx.dataDirectory).locked {
            val id = ctx.model.proposal.id
            val entries = readAll().filter { it.id == id || it.groupId == id }
            val bankTx = entries.firstNotNullOfOrNull { it.bankTx }
            val group = findGroup(id)
            val saved =
                if (group != null) {
                    val resolution = ctx.model.resolution(ctx.changeSetId, ctx.insertedTempKeys.size)
                    resolveReceiptGroup(id, RECEIPT_STATUS_SAVED, resolution)
                } else {
                    updateStatuses(entries.map { it.id }, INBOX_STATUS_APPROVED)
                    null
                }
            recordUnifiedBankLink(
                ctx,
                bankTx,
                ctx.model.proposal.device
                    .ifBlank { ctx.device },
            )
            saved
        }
    if (savedProposal != null) {
        ReceiptLearningStore(ctx.dataDirectory).append(ReceiptFeedback.record(savedProposal, ctx.dataset))
    }
}

fun rejectUnifiedReceipt(
    dataDirectory: File,
    dataset: Dataset,
    proposal: ReceiptProposal,
    reason: String?,
    ignoreBankTransactions: Boolean = false,
) {
    val now = Instant.now()
    val rejectedProposal =
        InboxStore(dataDirectory).locked {
            val entries = readAll().filter { it.id == proposal.id || it.groupId == proposal.id }
            val bankTx = entries.firstNotNullOfOrNull { it.bankTx }
            val group = findGroup(proposal.id)
            val rejected =
                if (group != null) {
                    val resolution =
                        ReceiptResolution(
                            now,
                            proposal.merchant,
                            proposal.date,
                            proposal.accountFromId,
                            proposal.currencyId,
                            emptyList(),
                            0,
                            null,
                            reason,
                        )
                    resolveReceiptGroup(proposal.id, RECEIPT_STATUS_REJECTED, resolution)
                } else {
                    updateStatuses(entries.map { it.id }, INBOX_STATUS_REJECTED)
                    null
                }
            if (ignoreBankTransactions && bankTx != null) {
                ReconLinkStore(dataDirectory).append(
                    listOf(ReconLink(bankTx.key, emptyList(), LinkKind.IGNORED, now, proposal.device)),
                )
            }
            rejected
        }
    if (rejectedProposal != null) {
        ReceiptLearningStore(dataDirectory).append(ReceiptFeedback.record(rejectedProposal, dataset))
    }
}

private fun singleEntryProposal(
    entry: InboxEntry,
    dataset: Dataset,
): ReceiptProposal {
    val merchant = dataset.counterparty(entry.draft.counterpartyId)?.name ?: entry.bankTx?.merchant
    val lineText =
        entry.draft.comment
            ?.trim()
            ?.takeIf { it.isNotEmpty() } ?: entry.bankTx?.description ?: Strings.OPERATION_TITLE
    val lineAmount = entry.draft.amount ?: BigDecimal.ZERO
    return ReceiptProposal(
        id = entry.id,
        createdAt = entry.createdAt,
        device = entry.device,
        clientRequestId = entry.clientRequestId,
        merchant = merchant,
        date = entry.draft.date,
        currencyId = entry.draft.currencyId,
        accountFromId = entry.draft.accountFrom,
        total = entry.draft.amount,
        note = entry.bankTx?.description,
        imagePath = null,
        lines = listOf(ReceiptLine(lineText, lineAmount, entry.draft.budgetItemId)),
        status = RECEIPT_STATUS_PENDING,
        resolution = null,
    )
}

private fun updatedSingleDraft(
    current: OperationDraft,
    header: ReceiptReviewDraft,
    row: ReceiptReviewRow,
    dataset: Dataset?,
): OperationDraft {
    val partyId =
        header.merchant
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { name ->
                dataset?.counterparties?.firstOrNull { !it.deleted && it.name.equals(name, ignoreCase = true) }?.id
            }
            ?: current.counterpartyId
    val expenseTypeId =
        current.typeId
            ?: dataset?.operationTypes?.firstOrNull { !it.deleted && it.kind == OperationKind.Expense }?.id
    return current.copy(
        date = header.date,
        amount = row.amount,
        currencyId = header.currencyId,
        budgetItemId = row.budgetItemId,
        typeId = expenseTypeId,
        comment = row.text.trim().ifEmpty { null },
        counterpartyId = partyId,
        accountFrom = header.accountFromId,
    )
}

private fun InboxStore.LockedInbox.promoteSingleEntryToGroup(
    entry: InboxEntry,
    model: ReceiptReviewModel,
    draft: ReceiptReviewDraft,
    dataset: Dataset?,
) {
    val snap = readSnapshot()
    val meta = model.proposal.copy(reviewDraft = draft).toGroupMeta()
    val rebuilt =
        meta.toPendingEntries(draft, dataset, listOf(entry.id)).mapIndexed { idx, item ->
            if (idx == 0) item.copy(bankTx = entry.bankTx) else item
        }
    val remaining = snap.entries.filterNot { it.id == entry.id || it.groupId == entry.id }
    val nextGroups = snap.groups.filterNot { it.groupId == meta.groupId } + meta
    writeSnapshot(InboxSnapshot(entries = remaining + rebuilt, groups = nextGroups))
}

private fun recordUnifiedBankLink(
    ctx: UnifiedReceiptCompleteContext,
    bankTx: BankTxMeta?,
    device: String,
) {
    if (bankTx == null) return
    val createdIds = ctx.insertedTempKeys.mapNotNull { ctx.appliedTempKeys[it] }
    val link =
        if (createdIds.isNotEmpty()) {
            ReconLink(bankTx.key, createdIds, LinkKind.CREATED, Instant.now(), device)
        } else {
            val matched =
                ctx.matchedRowIds.ifEmpty {
                    ctx.plan.updates.keys
                        .toList()
                }
            ReconLink(bankTx.key, matched, LinkKind.MANUAL, Instant.now(), device)
        }
    ReconLinkStore(ctx.dataDirectory).append(listOf(link))
}
