// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.core.DuplicateCheckOptions
import kalita.core.DuplicateFinding
import kalita.core.DuplicateOperation
import kalita.core.OperationKind
import kalita.core.OperationRules
import kalita.core.ReceiptDuplicateCheck
import kalita.i18n.I18n
import kalita.presentation.Formatter
import kalita.presentation.Strings
import kalita.storage.local.DatabaseSettings
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

sealed interface InboxDisplayNode {
    val id: String
    val createdAt: Instant
    val device: String
    val clientRequestId: String
    val duplicateHint: String
    val isDuplicateError: Boolean
    val isExpansionHint: Boolean
    val hasBankTx: Boolean
    val entryIds: List<String>

    data class ReceiptGroup(
        val groupId: String,
        val meta: ReceiptGroupMeta?,
        val entries: List<InboxEntry>,
        val proposal: ReceiptProposal,
        val merchant: String?,
        val date: LocalDate?,
        val totalAmount: BigDecimal,
        val currencyId: Long?,
        val accountFromId: Long?,
        val budgetItemSummary: String,
        val lineHints: Map<String, String>,
        override val duplicateHint: String,
        override val isDuplicateError: Boolean,
        override val isExpansionHint: Boolean,
    ) : InboxDisplayNode {
        override val id: String get() = groupId
        override val createdAt: Instant get() = meta?.createdAt ?: entries.first().createdAt
        override val device: String get() = meta?.device ?: entries.first().device
        override val clientRequestId: String get() = meta?.clientRequestId ?: entries.first().clientRequestId
        override val hasBankTx: Boolean get() = entries.any { it.bankTx != null }
        override val entryIds: List<String> get() = entries.map { it.id }
    }

    data class SingleEntry(
        val entry: InboxEntry,
        val kind: OperationKind?,
        override val duplicateHint: String,
        override val isDuplicateError: Boolean,
        val isComplete: Boolean,
    ) : InboxDisplayNode {
        override val id: String get() = entry.id
        override val createdAt: Instant get() = entry.createdAt
        override val device: String get() = entry.device
        override val clientRequestId: String get() = entry.clientRequestId
        override val isExpansionHint: Boolean get() = false
        override val hasBankTx: Boolean get() = entry.bankTx != null
        override val entryIds: List<String> get() = listOf(entry.id)
    }
}

data class UnifiedInboxSnapshot(
    val nodes: List<InboxDisplayNode>,
    val applyingEntries: List<InboxEntry>,
) {
    val pendingCount: Int get() = nodes.size
    val receiptCount: Int get() = nodes.count { it is InboxDisplayNode.ReceiptGroup }
    val operationCount: Int get() = nodes.count { it is InboxDisplayNode.SingleEntry }
    val applyingCount: Int get() = applyingEntries.size
    val hasBankStatements: Boolean get() = nodes.any { it.hasBankTx }
}

fun loadUnifiedInbox(
    dataDirectory: File,
    dataset: Dataset,
): UnifiedInboxSnapshot {
    val snap = InboxStore(dataDirectory).locked { readSnapshot() }
    val options = DatabaseSettings(dataDirectory).duplicateOptions()
    val pending = snap.entries.filter { it.status == INBOX_STATUS_PENDING }
    val applying = snap.entries.filter { it.status == INBOX_STATUS_APPLYING }
    val groupsById = snap.groups.associateBy { it.groupId }
    val nodes = buildInboxDisplayNodes(pending, groupsById, dataset, options)
    return UnifiedInboxSnapshot(nodes = nodes, applyingEntries = applying)
}

fun countPendingUnifiedInbox(dataDirectory: File): Int {
    val snap = InboxStore(dataDirectory).locked { readSnapshot() }
    val pending = snap.entries.filter { it.status == INBOX_STATUS_PENDING }
    val seenGroups = HashSet<String>()
    var count = 0
    for (entry in pending) {
        val gid = entry.groupId
        if (gid == null || seenGroups.add(gid)) count++
    }
    return count
}

internal fun buildInboxDisplayNodes(
    pending: List<InboxEntry>,
    groupsById: Map<String, ReceiptGroupMeta>,
    dataset: Dataset,
    options: DuplicateCheckOptions,
): List<InboxDisplayNode> {
    val grouped = HashMap<String, MutableList<InboxEntry>>()
    pending.forEach { entry ->
        entry.groupId?.let { gid -> grouped.getOrPut(gid) { ArrayList() }.add(entry) }
    }
    val emittedGroups = HashSet<String>()
    val rules = OperationRules(dataset)
    val nodes = ArrayList<InboxDisplayNode>()
    for (entry in pending) {
        val gid = entry.groupId
        if (gid != null) {
            if (emittedGroups.add(gid)) {
                nodes += buildGroupNode(gid, groupsById[gid], grouped.getValue(gid), dataset, options)
            }
        } else {
            nodes += buildSingleNode(entry, dataset, options, rules)
        }
    }
    return nodes
}

private fun buildGroupNode(
    groupId: String,
    meta: ReceiptGroupMeta?,
    entries: List<InboxEntry>,
    dataset: Dataset,
    options: DuplicateCheckOptions,
): InboxDisplayNode.ReceiptGroup {
    val proposal = meta?.toProposal() ?: synthesizeGroupProposal(groupId, entries, dataset)
    val model = ReceiptReviewModel(proposal, dataset)
    val totalAmount = model.linesTotal().takeIf { it.signum() > 0 } ?: (proposal.total ?: BigDecimal.ZERO)
    val items = entries.mapNotNull { it.draft.budgetItemId }.distinct()
    val budgetSummary =
        when (items.size) {
            0 -> "—"
            1 -> dataset.budgetItem(items.single())?.name ?: "—"
            else -> I18n.t("inbox.mixed_categories", "Mixed ({count})", mapOf("count" to items.size))
        }
    val dupSummary = groupDuplicateSummary(model, entries, dataset, options)
    val lineHints = entries.associate { it.id to entryDuplicateHint(it, dataset, options).first }
    return InboxDisplayNode.ReceiptGroup(
        groupId = groupId,
        meta = meta,
        entries = entries,
        proposal = proposal,
        merchant = model.merchant ?: proposal.merchant,
        date = model.date ?: proposal.date,
        totalAmount = totalAmount,
        currencyId = model.currencyId ?: proposal.currencyId,
        accountFromId = model.accountFromId ?: proposal.accountFromId,
        budgetItemSummary = budgetSummary,
        lineHints = lineHints,
        duplicateHint = dupSummary.hint,
        isDuplicateError = dupSummary.isRepeat,
        isExpansionHint = dupSummary.isExpansion,
    )
}

private fun buildSingleNode(
    entry: InboxEntry,
    dataset: Dataset,
    options: DuplicateCheckOptions,
    rules: OperationRules,
): InboxDisplayNode.SingleEntry {
    val kind =
        dataset.operationType(entry.draft.typeId)?.kind
            ?: entry.bankTx?.let { if (it.amount.signum() < 0) OperationKind.Expense else OperationKind.Income }
    val (hint, hasDup) = entryDuplicateHint(entry, dataset, options)
    return InboxDisplayNode.SingleEntry(
        entry = entry,
        kind = kind,
        duplicateHint = hint,
        isDuplicateError = hasDup,
        isComplete = rules.validate(entry.draft).isEmpty(),
    )
}

private data class GroupDuplicateSummary(
    val hint: String,
    val isRepeat: Boolean,
    val isExpansion: Boolean,
)

private fun groupDuplicateSummary(
    model: ReceiptReviewModel,
    entries: List<InboxEntry>,
    dataset: Dataset,
    options: DuplicateCheckOptions,
): GroupDuplicateSummary {
    val report =
        runCatching {
            ReceiptDuplicateCheck.check(
                dataset,
                model.duplicateCandidates(),
                options = options,
                totalDraftOverride = model.receiptTotalDraft(),
            )
        }.getOrNull()
    val first = report?.findings?.firstOrNull()
    return when {
        first == null -> GroupDuplicateSummary("", isRepeat = false, isExpansion = false)
        first.rows.size > 1 || entries.size <= 1 ->
            GroupDuplicateSummary(
                "${Strings.DUPLICATES_REPEAT_LABEL} ${formatMatchedRows(first)}",
                isRepeat = true,
                isExpansion = false,
            )
        else ->
            GroupDuplicateSummary(
                "${Strings.DUPLICATES_EXPAND_LABEL} ${formatMatchedRows(first)}",
                isRepeat = false,
                isExpansion = true,
            )
    }
}

private fun entryDuplicateHint(
    entry: InboxEntry,
    dataset: Dataset,
    options: DuplicateCheckOptions,
): Pair<String, Boolean> {
    val finding =
        runCatching { inboxDuplicateReport(entry.draft, dataset, options).findings.firstOrNull() }.getOrNull()
            ?: return "" to false
    return formatMatchedRows(finding) to true
}

private fun formatMatchedRows(finding: DuplicateFinding): String {
    val rows: List<DuplicateOperation> = finding.rows.sortedBy { it.operation.id }
    val ids = rows.joinToString(" + ") { "#${it.operation.id}" }
    val date =
        rows
            .firstOrNull()
            ?.operation
            ?.date
            ?.let { " " + Formatter.date(it) }
            .orEmpty()
    val accountsDiff = rows.any { it.accountFromMismatch || it.accountToMismatch }
    val diffText = if (accountsDiff) " (${Strings.DUPLICATES_ACCOUNTS_DIFFER})" else ""
    return "$ids$date$diffText"
}

private fun synthesizeGroupProposal(
    groupId: String,
    entries: List<InboxEntry>,
    dataset: Dataset,
): ReceiptProposal {
    val first = entries.first()
    val merchant = dataset.counterparty(first.draft.counterpartyId)?.name ?: first.bankTx?.merchant
    val lines =
        entries.map { entry ->
            ReceiptLine(
                text = entry.draft.comment.orEmpty(),
                amount = entry.draft.amount ?: BigDecimal.ZERO,
                budgetItemId = entry.draft.budgetItemId,
            )
        }
    return ReceiptProposal(
        id = groupId,
        createdAt = first.createdAt,
        device = first.device,
        clientRequestId = first.clientRequestId,
        merchant = merchant,
        date = first.draft.date,
        currencyId = first.draft.currencyId,
        accountFromId = first.draft.accountFrom,
        total = lines.fold(BigDecimal.ZERO) { acc, l -> acc + l.amount },
        note = null,
        imagePath = null,
        lines = lines,
        status = RECEIPT_STATUS_PENDING,
        resolution = null,
    )
}
