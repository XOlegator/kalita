// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/** A potential duplicate; account differences are reported separately for each actual operation. */
data class DuplicateMatch(val operations: List<DuplicateOperation>, val amountDifference: BigDecimal = BigDecimal.ZERO)

data class DuplicateOperation(
    val operation: Operation,
    val accountFromMismatch: Boolean,
    val accountToMismatch: Boolean,
)

/** [truncated] is true when more matches were found than [DuplicateLimits] lets the answer hold. */
data class DuplicateSearchResult(val matches: List<DuplicateMatch>, val truncated: Boolean) {
    companion object {
        val EMPTY = DuplicateSearchResult(emptyList(), false)
    }
}

/**
 * Work limits of the search. Matching is linear in the number of journal rows looked at — groups
 * are whole documents, not combinations to try — so the only limit left is the size of the
 * answer: more matches than [maxMatches] makes the result [DuplicateSearchResult.truncated]
 * rather than silently incomplete.
 */
data class DuplicateLimits(
    /** Matches kept in total, best first. */
    val maxMatches: Int = 200,
) {
    init {
        require(maxMatches >= 1)
    }

    companion object {
        /** The period check runs one search per journal row, so it keeps each answer short. */
        val SCAN = DuplicateLimits(maxMatches = 50)
    }
}

/**
 * Rows of one date with the same accounts, operation type and source — the journal's picture of
 * one receipt (or another document entered line by line).
 */
private data class DocumentKey(
    val date: LocalDate,
    val accountFrom: Long?,
    val accountTo: Long?,
    val typeId: Long?,
    val source: String,
)

/**
 * Stateless duplicate search: journal rows that look like the same purchase as [draft].
 *
 * A row qualifies when it is live, is not [editingId], has the draft's currency and operation
 * type (or another type of the same kind — expense with expense, income with income — when
 * [kindOf] is given), is dated at most [daysWindow] before or after the draft, and has a positive
 * amount. Missing required draft fields or a non-positive draft amount cannot match.
 *
 * [amountTolerance] widens every comparison: an amount within that many currency units of the
 * target counts (a shop forgiving small change, kopecks lost in conversion), at most
 * [MAX_AMOUNT_TOLERANCE]. Zero compares exactly.
 *
 * Single rows are all compared. A group is one **document**: the rows of one date that have the
 * same accounts and operation type and the same source — the comment text before its first ':'
 * (the shop of «Магазин: позиции»); a comment without a ':' is a source of its own, and rows
 * without a comment share one. The lines of a receipt are entered that way, so a receipt meets
 * the bank line that paid for it by its total (dev_plan.md §11.3 step 3), and a receipt entered
 * twice meets itself. Two receipts of one shop on one day share a
 * source; each was entered with neighbouring IDs, so the runs of neighbouring IDs inside a source
 * are documents too. A document is compared whole and only whole: its lines are never recombined.
 * Any handful of a day's rows adds up to something, and a new receipt's line matching a few lines
 * of somebody else's receipt was the commonest false alarm. A document the draft's own row
 * ([editingId]) belongs to is left alone: an edit is not a duplicate of the rest of its receipt.
 *
 * [DuplicateLimits] bound the answer and [DuplicateSearchResult.truncated] reports the matches
 * that did not fit. Matches come back best first: smallest amount difference, then fewest rows,
 * then nearest day, then by ID. Each row is identified by its ID; callers must supply unique IDs.
 */
object DuplicateSearch {
    /** The largest [amountTolerance] a caller may ask for, in currency units. */
    val MAX_AMOUNT_TOLERANCE: BigDecimal = BigDecimal(100)

    /** The finest amount difference that counts: Jet's Currency keeps four decimals. */
    private const val SCALE = 4

    /** The source of rows without a comment. */
    private const val NO_SOURCE = ""

    fun find(
        draft: OperationDraft,
        operations: Iterable<Operation>,
        editingId: Long? = null,
        daysWindow: Int = 3,
        amountTolerance: BigDecimal = BigDecimal.ZERO,
        kindOf: ((Long?) -> OperationKind?)? = null,
        limits: DuplicateLimits = DuplicateLimits(),
    ): DuplicateSearchResult {
        require(daysWindow >= 0) { "daysWindow must be non-negative" }
        require(amountTolerance.signum() >= 0 && amountTolerance <= MAX_AMOUNT_TOLERANCE) {
            "amountTolerance must be between 0 and $MAX_AMOUNT_TOLERANCE"
        }
        val date = draft.date ?: return DuplicateSearchResult.EMPTY
        val amount = draft.amount?.takeIf { it.signum() > 0 } ?: return DuplicateSearchResult.EMPTY
        val type = draft.typeId ?: return DuplicateSearchResult.EMPTY
        val currency = draft.currencyId ?: return DuplicateSearchResult.EMPTY
        val amountUnits = units(amount) ?: return DuplicateSearchResult.EMPTY
        val tolerance = units(amountTolerance)!!
        val lower = amountUnits - tolerance
        val upper = amountUnits + tolerance
        val kind = kindOf?.invoke(type)
        val first = date.minusDays(daysWindow.toLong())
        val last = date.plusDays(daysWindow.toLong())

        fun sameType(other: Long?) = other == type || kind != null && kindOf?.invoke(other) == kind

        fun match(rows: List<Row>) = rows.sortedBy { it.op.id }.let { sorted ->
            DuplicateMatch(
                sorted.map { DuplicateOperation(it.op, it.op.accountFrom != draft.accountFrom, it.op.accountTo != draft.accountTo) },
                sorted.fold(BigDecimal.ZERO) { sum, row -> sum + row.op.amount!! }.subtract(amount).stripTrailingZeros(),
            )
        }

        val matches = ArrayList<DuplicateMatch>()
        val documents = HashMap<DocumentKey, ArrayList<Row>>()
        for (op in operations) {
            val opDate = op.date ?: continue
            val opAmount = op.amount ?: continue
            if (op.deleted || op.currencyId != currency || opAmount.signum() <= 0 ||
                opDate < first || opDate > last || !sameType(op.typeId)
            ) continue
            val opUnits = units(opAmount) ?: continue
            val row = Row(op, opUnits)
            if (op.id != editingId && opUnits in lower..upper) matches += match(listOf(row))
            // Every row stays with its document, whatever its amount: left out, a receipt's other
            // lines would look like a receipt of their own (20 + 30 of 20 + 30 + 150). The edited row
            // stays too, so that its own document is seen whole and left alone.
            documents.getOrPut(DocumentKey(opDate, op.accountFrom, op.accountTo, op.typeId, sourceOf(op.comment))) { ArrayList() }.add(row)
        }

        var truncated = false
        documentLoop@ for (rows in documents.values) {
            if (rows.size < 2) continue
            rows.sortBy { it.op.id }
            // Two receipts of one shop on one day share a source; the lines of each were entered
            // together, so they have neighbouring IDs. Lines entered at different times (drafts
            // confirmed one by one, in any order) do not — those are only ever the whole group.
            val runs = ArrayList<List<Row>>()
            var run = ArrayList<Row>()
            for (row in rows) {
                if (run.isNotEmpty() && row.op.id != run.last().op.id + 1) {
                    runs += run
                    run = ArrayList()
                }
                run += row
            }
            runs += run
            val groups = if (runs.size > 1) listOf(rows) + runs else listOf(rows)
            for (group in groups) {
                if (group.size < 2) continue
                // The draft is a row of this document itself (an edit, the period check): not its own duplicate.
                if (group.any { it.op.id == editingId }) continue
                if (group.fold(0L) { sum, row -> sum + row.units } !in lower..upper) continue
                if (matches.size >= limits.maxMatches) {
                    truncated = true
                    break@documentLoop
                }
                matches += match(group)
            }
        }
        // Best first. Every row of a match shares one date, so its first row's distance is the match's.
        matches.sortWith(
            compareBy<DuplicateMatch> { it.amountDifference.abs() }
                .thenBy { it.operations.size }
                .thenBy { abs(ChronoUnit.DAYS.between(date, it.operations.first().operation.date)) }
                .thenBy { it.operations.joinToString("-") { dup -> dup.operation.id.toString() } },
        )
        return DuplicateSearchResult(matches, truncated)
    }

    /**
     * Where a row came from, case and surrounding blanks ignored: its comment up to the first ':'
     * («Maxi (Kraljevića Marka 26)» of «Maxi (…): Cips slani Chipsy 210g»); a comment without a ':'
     * in full (a bank line's description is a source of its own); [NO_SOURCE] for a row without a
     * comment — the nameless source of rows entered line by line.
     */
    private fun sourceOf(comment: String?): String {
        val text = comment?.trim().orEmpty()
        if (text.isEmpty()) return NO_SOURCE
        val colon = text.indexOf(':')
        return (if (colon < 0) text else text.substring(0, colon)).trim().lowercase(Locale.ROOT).ifEmpty { NO_SOURCE }
    }

    private class Row(val op: Operation, val units: Long)

    private fun units(value: BigDecimal): Long? = try {
        value.setScale(SCALE, RoundingMode.HALF_UP).movePointRight(SCALE).longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
}
