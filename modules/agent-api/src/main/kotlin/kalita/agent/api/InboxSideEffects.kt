// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.plugin.reconcile.LinkKind
import kalita.plugin.reconcile.ReconLink
import kalita.plugin.reconcile.ReconLinkStore
import java.io.File
import java.time.Instant

internal fun InboxStore.LockedInbox.finalizeApprovedSideEffects(ctx: ApprovedSideEffectContext) {
    val now = Instant.now()
    finalizeApprovedReceiptGroups(ctx, now)
    recordApprovedBankLinks(ctx, now)
}

private fun InboxStore.LockedInbox.finalizeApprovedReceiptGroups(
    ctx: ApprovedSideEffectContext,
    now: Instant,
) {
    val touchedGroups = ctx.entries.mapNotNull { it.groupId }.distinct()
    if (touchedGroups.isEmpty()) return
    val allEntries = readAll()
    val learning = ReceiptLearningStore(ctx.dataDirectory)
    val insertedSet = ctx.inserts.toSet()
    for (groupId in touchedGroups) {
        val group = findGroup(groupId)?.takeIf { it.status == RECEIPT_STATUS_PENDING }
        val groupEntries = allEntries.filter { it.groupId == groupId }
        val stillOpen = groupEntries.any { it.status == INBOX_STATUS_PENDING || it.status == INBOX_STATUS_APPLYING }
        if (group != null && !stillOpen) {
            val resolution = buildGroupResolution(group, groupEntries, ctx, insertedSet, now)
            val saved = resolveReceiptGroup(groupId, RECEIPT_STATUS_SAVED, resolution)
            learning.append(ReceiptFeedback.record(saved, ctx.dataset))
        }
    }
}

private fun buildGroupResolution(
    group: ReceiptGroupMeta,
    groupEntries: List<InboxEntry>,
    ctx: ApprovedSideEffectContext,
    insertedSet: Set<Int>,
    now: Instant,
): ReceiptResolution {
    val approvedLines =
        groupEntries
            .filter { it.status == INBOX_STATUS_APPROVED }
            .mapNotNull { entry ->
                entry.draft.amount?.let { amount ->
                    ReceiptFinalLine(
                        text = entry.draft.comment.orEmpty(),
                        amount = amount,
                        budgetItemId = entry.draft.budgetItemId,
                        originIndex = entry.originIndex,
                    )
                }
            }
    val insertedInGroup =
        ctx.entries.indices.count { i ->
            i in insertedSet && ctx.entries[i].groupId == group.groupId
        }
    return ReceiptResolution(
        resolvedAt = now,
        merchant = group.reviewDraft?.merchant ?: group.merchant,
        date = group.reviewDraft?.date ?: group.date,
        accountFromId = group.reviewDraft?.accountFromId ?: group.accountFromId,
        currencyId = group.reviewDraft?.currencyId ?: group.currencyId,
        lines = approvedLines,
        savedOperations = insertedInGroup,
        changeSetId = ctx.changeSetId,
        reason = null,
    )
}

private fun recordApprovedBankLinks(
    ctx: ApprovedSideEffectContext,
    now: Instant,
) {
    val insertedSet = ctx.inserts.toSet()
    val links =
        ctx.entries.mapIndexedNotNull { index, entry ->
            val bank = entry.bankTx ?: return@mapIndexedNotNull null
            val kind: LinkKind
            val rows: List<Long>
            if (index in insertedSet) {
                kind = LinkKind.CREATED
                rows = listOfNotNull(ctx.tempKeysByIndex[index]?.let { ctx.appliedTempKeys[it] })
            } else {
                kind = LinkKind.MANUAL
                rows = ctx.matchedRowsByIndex[index]?.takeIf { it.isNotEmpty() } ?: ctx.plan.updates.keys
                    .toList()
            }
            ReconLink(bankTx = bank.key, rows = rows, kind = kind, at = now, device = entry.device)
        }
    if (links.isNotEmpty()) {
        ReconLinkStore(ctx.dataDirectory).append(links)
    }
}

internal fun InboxStore.LockedInbox.finalizeRejectedSideEffects(
    dataDirectory: File,
    dataset: Dataset,
    entries: List<InboxEntry>,
    reason: String?,
    ignoreBankTransactions: Boolean,
) {
    val now = Instant.now()
    val touchedGroups = entries.mapNotNull { it.groupId }.distinct()
    if (touchedGroups.isNotEmpty()) {
        val allEntries = readAll()
        val learning = ReceiptLearningStore(dataDirectory)
        for (groupId in touchedGroups) {
            val group = findGroup(groupId)?.takeIf { it.status == RECEIPT_STATUS_PENDING }
            val stillOpen =
                allEntries.any {
                    it.groupId == groupId && (it.status == INBOX_STATUS_PENDING || it.status == INBOX_STATUS_APPLYING)
                }
            if (group != null && !stillOpen) {
                val resolution =
                    ReceiptResolution(
                        resolvedAt = now,
                        merchant = group.merchant,
                        date = group.date,
                        accountFromId = group.accountFromId,
                        currencyId = group.currencyId,
                        lines = emptyList(),
                        savedOperations = 0,
                        changeSetId = null,
                        reason = reason,
                    )
                val rejected = resolveReceiptGroup(groupId, RECEIPT_STATUS_REJECTED, resolution)
                learning.append(ReceiptFeedback.record(rejected, dataset))
            }
        }
    }
    if (ignoreBankTransactions) {
        val ignored =
            entries.mapNotNull { entry ->
                entry.bankTx?.let { ReconLink(it.key, emptyList(), LinkKind.IGNORED, now, entry.device) }
            }
        if (ignored.isNotEmpty()) ReconLinkStore(dataDirectory).append(ignored)
    }
}
