// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.plugin.reconcile.BankTransactionKey
import java.nio.file.FileAlreadyExistsException
import java.time.Instant
import java.util.UUID

internal fun ReceiptProposal.toGroupMeta(): ReceiptGroupMeta =
    ReceiptGroupMeta(
        groupId = id,
        createdAt = createdAt,
        device = device,
        clientRequestId = clientRequestId,
        merchant = merchant,
        date = date,
        currencyId = currencyId,
        accountFromId = accountFromId,
        total = total,
        note = note,
        imagePath = imagePath,
        mergeByItem = reviewDraft?.mergeByItem ?: true,
        duplicateWarning = reviewDraft?.duplicateWarning,
        lines = lines,
        status = status,
        reviewDraft = reviewDraft,
        resolution = resolution,
        cloudReceiptId = cloudReceiptId,
    )

internal fun ReceiptGroupMeta.toProposal(): ReceiptProposal =
    ReceiptProposal(
        id = groupId,
        createdAt = createdAt,
        device = device,
        clientRequestId = clientRequestId,
        merchant = merchant,
        date = date,
        currencyId = currencyId,
        accountFromId = accountFromId,
        total = total,
        note = note,
        imagePath = imagePath,
        lines = lines,
        status = status,
        resolution = resolution,
        reviewDraft = reviewDraft,
        cloudReceiptId = cloudReceiptId,
    )

internal fun ReceiptGroupMeta.toPendingEntries(
    draftOverride: ReceiptReviewDraft? = reviewDraft,
    dataset: Dataset? = null,
    existingIds: List<String> = emptyList(),
): List<InboxEntry> {
    val effMerchant = if (draftOverride != null) draftOverride.merchant else merchant
    val effDate = if (draftOverride != null) draftOverride.date else date
    val effAccount = if (draftOverride != null) draftOverride.accountFromId else accountFromId
    val effCurrency = if (draftOverride != null) draftOverride.currencyId else currencyId
    val expenseTypeId = dataset?.operationTypes?.firstOrNull { !it.deleted && it.kind == OperationKind.Expense }?.id
    val partyId =
        effMerchant?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
            dataset?.counterparties?.firstOrNull { !it.deleted && it.name.equals(name, ignoreCase = true) }?.id
        }
    val rows: List<ReceiptReviewRow> =
        draftOverride?.rows
            ?: lines.mapIndexed { idx, line -> ReceiptReviewRow(line.text, line.amount, line.budgetItemId, idx) }
    return rows.mapIndexed { idx, row ->
        val agentItem = row.originIndex?.let { lines.getOrNull(it)?.budgetItemId }
        InboxEntry(
            id = existingIds.getOrNull(idx) ?: UUID.randomUUID().toString(),
            createdAt = createdAt,
            device = device,
            clientRequestId = clientRequestId,
            draft =
                OperationDraft(
                    date = effDate,
                    amount = row.amount,
                    currencyId = effCurrency,
                    budgetItemId = row.budgetItemId,
                    typeId = expenseTypeId,
                    comment = row.text.ifBlank { null },
                    counterpartyId = partyId,
                    accountFrom = effAccount,
                ),
            status = INBOX_STATUS_PENDING,
            groupId = groupId,
            agentBudgetItemId = agentItem,
            originIndex = row.originIndex,
        )
    }
}

internal fun InboxStore.LockedInbox.findGroupByClientRequestId(clientRequestId: String): ReceiptGroupMeta? =
    readGroups().firstOrNull { it.clientRequestId == clientRequestId }

internal fun InboxStore.LockedInbox.updateDraft(
    id: String,
    draft: OperationDraft,
) {
    val snap = readSnapshot()
    writeSnapshot(snap.copy(entries = snap.entries.map { if (it.id == id) it.copy(draft = draft) else it }))
}

internal fun InboxStore.LockedInbox.addBatch(
    items: List<NewInboxEntry>,
    group: ReceiptGroupMeta? = null,
): List<InboxEntry> {
    val snap = readSnapshot()
    val now = Instant.now()
    val added =
        items.map { item ->
            InboxEntry(
                id = UUID.randomUUID().toString(),
                createdAt = now,
                device = item.device,
                clientRequestId = item.clientRequestId,
                draft = item.draft,
                status = item.status,
                groupId = item.groupId,
                agentBudgetItemId = item.agentBudgetItemId,
                originIndex = item.originIndex,
                bankTx = item.bankTx,
            )
        }
    val nextGroups = if (group != null) snap.groups + group else snap.groups
    writeSnapshot(InboxSnapshot(entries = snap.entries + added, groups = nextGroups))
    return added
}

internal fun InboxStore.LockedInbox.upsertReceiptProposal(
    proposal: ReceiptProposal,
    failOnDuplicateId: Boolean = false,
    dataset: Dataset? = null,
): ReceiptProposal {
    val snap = readSnapshot()
    val exists = snap.groups.any { it.groupId == proposal.id }
    if (failOnDuplicateId && exists) throw FileAlreadyExistsException(proposal.id)
    val meta = proposal.toGroupMeta()
    val nextGroups =
        if (exists) {
            snap.groups.map { if (it.groupId == meta.groupId) meta else it }
        } else {
            snap.groups + meta
        }
    val remainingEntries = snap.entries.filterNot { it.groupId == meta.groupId }
    val groupEntries =
        if (meta.status == RECEIPT_STATUS_PENDING) {
            meta.toPendingEntries(meta.reviewDraft, dataset)
        } else {
            emptyList()
        }
    writeSnapshot(InboxSnapshot(entries = remainingEntries + groupEntries, groups = nextGroups))
    return meta.toProposal()
}

internal fun InboxStore.LockedInbox.updateReceiptDraft(
    groupId: String,
    draft: ReceiptReviewDraft?,
    dataset: Dataset? = null,
): ReceiptProposal {
    val snap = readSnapshot()
    val current = requireNotNull(snap.groups.firstOrNull { it.groupId == groupId }) { "Proposal not found: $groupId" }
    require(current.status == RECEIPT_STATUS_PENDING) { "Proposal is not pending: $groupId" }
    val updatedMeta =
        current.copy(
            reviewDraft = draft,
            mergeByItem = draft?.mergeByItem ?: true,
            duplicateWarning = draft?.duplicateWarning,
        )
    val existingIds = snap.entries.filter { it.groupId == groupId }.map { it.id }
    val remaining = snap.entries.filterNot { it.groupId == groupId }
    val rebuilt = updatedMeta.toPendingEntries(draft, dataset, existingIds)
    val nextGroups = snap.groups.map { if (it.groupId == groupId) updatedMeta else it }
    writeSnapshot(InboxSnapshot(entries = remaining + rebuilt, groups = nextGroups))
    return updatedMeta.toProposal()
}

internal fun InboxStore.LockedInbox.resolveReceiptGroup(
    groupId: String,
    status: String,
    resolution: ReceiptResolution,
): ReceiptProposal {
    val snap = readSnapshot()
    val current = snap.groups.firstOrNull { it.groupId == groupId }
    val targetEntryStatus = if (status == RECEIPT_STATUS_SAVED) INBOX_STATUS_APPROVED else INBOX_STATUS_REJECTED
    val nextEntries =
        snap.entries.map { entry ->
            val canUpdate =
                entry.groupId == groupId &&
                    entry.status != INBOX_STATUS_APPROVED &&
                    entry.status != INBOX_STATUS_REJECTED
            if (canUpdate) entry.copy(status = targetEntryStatus) else entry
        }
    val nextGroups =
        if (current != null) {
            snap.groups.map { if (it.groupId == groupId) it.copy(status = status, resolution = resolution) else it }
        } else {
            snap.groups
        }
    writeSnapshot(InboxSnapshot(entries = nextEntries, groups = nextGroups))
    val resolvedGroup =
        current?.copy(status = status, resolution = resolution) ?: error("Proposal not found: $groupId")
    return resolvedGroup.toProposal()
}

internal fun InboxStore.LockedInbox.removePendingBankEntries(keys: Set<BankTransactionKey>) {
    if (keys.isEmpty()) return
    val snap = readSnapshot()
    val nextEntries =
        snap.entries.filterNot { entry ->
            entry.status == INBOX_STATUS_PENDING && entry.bankTx?.inboxKey in keys
        }
    if (nextEntries.size != snap.entries.size) {
        writeSnapshot(snap.copy(entries = nextEntries))
    }
}
