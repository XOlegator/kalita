// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.core.OperationRules
import kalita.i18n.I18n
import kalita.presentation.ReceiptStrings
import kalita.presentation.Strings
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * State of the receipt window (dev_plan.md §12.19), free of any UI toolkit so the sum, the
 * problems list and the operations it would write are tested without Qt. The window edits [rows]
 * and the header fields; [drafts] is exactly what «Сохранить» writes.
 */
class ReceiptReviewModel(
    val proposal: ReceiptProposal,
    internal val dataset: Dataset,
) {
    class Row(
        var text: String,
        var amount: BigDecimal?,
        var budgetItemId: Long?,
        val originIndex: Int?,
    )

    var merchant: String? = if (proposal.reviewDraft != null) proposal.reviewDraft.merchant else proposal.merchant
    var date: LocalDate? = if (proposal.reviewDraft != null) proposal.reviewDraft.date else proposal.date
    var accountFromId: Long? =
        if (proposal.reviewDraft !=
            null
        ) {
            proposal.reviewDraft.accountFromId
        } else {
            proposal.accountFromId
        }
    var currencyId: Long? =
        if (proposal.reviewDraft !=
            null
        ) {
            proposal.reviewDraft.currencyId
        } else {
            proposal.currencyId ?: dataset.detectBaseCurrency()
        }

    /** One operation per budget item (texts joined in the comment) instead of one per receipt line. */
    var mergeByItem: Boolean = proposal.reviewDraft?.mergeByItem ?: true
    var duplicateWarning: String? = proposal.reviewDraft?.duplicateWarning
    val rows: MutableList<Row> =
        proposal.reviewDraft?.rows?.mapTo(ArrayList()) { Row(it.text, it.amount, it.budgetItemId, it.originIndex) }
            ?: proposal.lines.mapIndexedTo(ArrayList()) { i, l -> Row(l.text, l.amount, l.budgetItemId, i) }

    /** Snapshot even incomplete edits for [ReceiptProposalStore.saveReviewDraft]. */
    fun reviewDraft(): ReceiptReviewDraft =
        ReceiptReviewDraft(
            merchant,
            date,
            accountFromId,
            currencyId,
            mergeByItem,
            rows.map { ReceiptReviewRow(it.text, it.amount, it.budgetItemId, it.originIndex) },
            duplicateWarning,
        )

    /** Nonblocking warning candidates, using the current edits rather than a stale snapshot. */
    fun possibleDuplicates(store: ReceiptProposalStore): List<ReceiptProposal> =
        store.possibleDuplicates(proposal.copy(reviewDraft = reviewDraft()))

    /**
     * The receipt's drafts as the duplicate control sees them ([kalita.core.ReceiptDuplicateCheck.check]
     * compares the receipt's grand total as a whole against itemized documents and single summary rows).
     */
    fun duplicateCandidates(): List<DuplicateCandidate> =
        drafts().mapIndexedTo(ArrayList()) { i, d -> DuplicateCandidate(ReceiptStrings.operationLabel(i + 1), d) }

    /**
     * Budget items offered for a line: the expense branch (everything when the type has no branch),
     * labelled by full path, sorted.
     */
    fun itemChoices(): List<Pair<Long, String>> {
        val rootId =
            dataset.operationTypes
                .firstOrNull { !it.deleted && it.kind == OperationKind.Expense }
                ?.budgetRootId
        return dataset.budgetItems
            .filter { !it.deleted && isInBudgetBranch(dataset, it.id, rootId) }
            .mapNotNull { item -> budgetPath(dataset, item.id)?.let { item.id to it } }
            .sortedBy { it.second }
    }

    fun addRow(): Row = Row("", null, null, null).also { rows += it }

    fun linesTotal(): BigDecimal = rows.fold(BigDecimal.ZERO) { acc, r -> acc + (r.amount ?: BigDecimal.ZERO) }

    /**
     * Receipt total minus the sum of the lines; `null` when the receipt total is unknown.
     * Zero means the lines add up.
     */
    fun difference(): BigDecimal? = proposal.total?.let { it - linesTotal() }

    /** Rows whose budget item differs from the agent's choice — the window highlights them. */
    fun changedByPerson(row: Row): Boolean =
        row.originIndex != null && proposal.lines.getOrNull(row.originIndex)?.budgetItemId != row.budgetItemId

    /** The operations «Сохранить» would write: one per row, or one per budget item when [mergeByItem]. */
    fun drafts(): List<OperationDraft> {
        val filled =
            rows.mapNotNull { r ->
                val amount = r.amount
                val item = r.budgetItemId
                if (amount != null && item != null) Triple(r, amount, item) else null
            }
        val shop = merchant?.trim()?.takeIf { it.isNotEmpty() }
        val expenseType = resolveExpenseTypeId(dataset)
        val party = resolveCounterpartyId(dataset, merchant)
        val template =
            OperationDraft(
                date = date,
                amount = BigDecimal.ZERO,
                currencyId = currencyId,
                budgetItemId = null,
                typeId = expenseType,
                comment = null,
                counterpartyId = party,
                accountFrom = accountFromId,
            )
        return if (mergeByItem) {
            filled.groupBy { it.third }.map { (item, group) ->
                template.copy(
                    amount = group.fold(BigDecimal.ZERO) { a, entry -> a + entry.second },
                    budgetItemId = item,
                    comment = formatDraftComment(shop, group.map { it.first.text }),
                )
            }
        } else {
            filled.map { (row, amount, item) ->
                template.copy(
                    amount = amount,
                    budgetItemId = item,
                    comment = formatDraftComment(shop, listOf(row.text)),
                )
            }
        }
    }

    /** Human-readable reasons Save is blocked; empty when the receipt can be written. */
    fun problems(): List<String> {
        val out = ArrayList<String>()
        if (rows.isEmpty()) out += I18n.t("receipt.review.empty_lines", "Receipt has no lines")
        if (accountFromId == null) out += I18n.t("receipt.review.no_account", "No payment account selected")
        if (date == null) out += I18n.t("receipt.review.no_date", "No date specified")
        rows.forEachIndexed { i, r ->
            val n = i + 1
            val amt = r.amount
            if (amt == null || amt.signum() <= 0) {
                out +=
                    I18n.t(
                        "receipt.review.non_positive_amount",
                        "Line {row}: amount must be greater than zero",
                        mapOf("row" to n),
                    )
            }
            if (r.budgetItemId == null) {
                out +=
                    I18n.t(
                        "receipt.review.no_category",
                        "Line {row}: no category selected",
                        mapOf("row" to n),
                    )
            }
        }
        if (out.isEmpty()) {
            val rules = OperationRules(dataset)
            drafts().forEach { d ->
                rules.validate(d).forEach {
                    out +=
                        I18n.t(
                            "receipt.review.op_error",
                            "Operation \"{comment}\": {error}",
                            mapOf("comment" to d.comment.orEmpty(), "error" to Strings.validationError(it)),
                        )
                }
            }
        }
        return out
    }

    fun resolution(
        changeSetId: String?,
        savedOperations: Int,
        now: Instant = Instant.now(),
    ): ReceiptResolution =
        ReceiptResolution(
            resolvedAt = now,
            merchant = merchant,
            date = date,
            accountFromId = accountFromId,
            currencyId = currencyId,
            lines =
                rows.mapNotNull { r ->
                    r.amount?.let { ReceiptFinalLine(r.text, it, r.budgetItemId, r.originIndex) }
                },
            savedOperations = savedOperations,
            changeSetId = changeSetId,
            reason = null,
        )
}

/**
 * One synthetic draft representing the whole receipt (all lines with a positive amount, even
 * when some rows still lack a budget item), so whole-receipt duplicate detection works live
 * while the person is still assigning items.
 */
fun ReceiptReviewModel.receiptTotalDraft(): OperationDraft? {
    val sum =
        rows.fold(BigDecimal.ZERO) { acc, r ->
            val amt = r.amount
            if (amt != null && amt.signum() > 0) acc + amt else acc
        }
    return if (sum.signum() <= 0) {
        null
    } else {
        OperationDraft(
            date = date,
            amount = sum,
            currencyId = currencyId,
            budgetItemId = null,
            typeId = resolveExpenseTypeId(dataset),
            comment = null,
            counterpartyId = resolveCounterpartyId(dataset, merchant),
            accountFrom = accountFromId,
        )
    }
}

private const val MAX_COMMENT = 250

internal fun isInBudgetBranch(
    dataset: Dataset,
    id: Long,
    rootId: Long?,
): Boolean {
    if (rootId == null) return true
    var cur = dataset.budgetItem(id)
    val seen = HashSet<Long>()
    while (cur != null && cur.id != rootId && seen.add(cur.id)) {
        cur = dataset.budgetItem(cur.parentId)
    }
    return cur?.id == rootId
}

private fun resolveExpenseTypeId(dataset: Dataset): Long? =
    dataset.operationTypes.firstOrNull { !it.deleted && it.kind == OperationKind.Expense }?.id

private fun resolveCounterpartyId(
    dataset: Dataset,
    merchant: String?,
): Long? =
    merchant
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { name ->
            dataset.counterparties.firstOrNull { !it.deleted && it.name.equals(name, ignoreCase = true) }?.id
        }

private fun formatDraftComment(
    shop: String?,
    texts: List<String>,
): String =
    (
        listOfNotNull(shop) +
            texts
                .filter { it.isNotBlank() }
                .joinToString("; ")
                .takeIf { it.isNotEmpty() }
                .let { listOfNotNull(it) }
    ).joinToString(": ").take(MAX_COMMENT)
