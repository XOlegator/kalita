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
data class DuplicateMatch(
    val operations: List<DuplicateOperation>,
    val amountDifference: BigDecimal = BigDecimal.ZERO,
)

data class DuplicateOperation(
    val operation: Operation,
    val accountFromMismatch: Boolean,
    val accountToMismatch: Boolean,
)

/** [truncated] is true when more matches were found than [DuplicateLimits] lets the answer hold. */
data class DuplicateSearchResult(
    val matches: List<DuplicateMatch>,
    val truncated: Boolean,
) {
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

/** Options controlling duplicate search matching and result limits. */
data class DuplicateSearchOptions(
    val editingId: Long? = null,
    val daysWindow: Int = 3,
    val amountTolerance: BigDecimal = BigDecimal.ZERO,
    val kindOf: ((Long?) -> OperationKind?)? = null,
    val limits: DuplicateLimits = DuplicateLimits(),
)

/**
 * Stateless duplicate search: journal rows that look like the same purchase as `draft`.
 *
 * A row qualifies when it is live, is not `editingId`, has the draft's currency and operation
 * type (or another type of the same kind — expense with expense, income with income — when
 * `kindOf` is given), is dated at most `daysWindow` before or after the draft, and has a positive
 * amount. Missing required draft fields or a non-positive draft amount cannot match.
 *
 * `amountTolerance` widens every comparison: an amount within that many currency units of the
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
 * (`editingId`) belongs to is left alone: an edit is not a duplicate of the rest of its receipt.
 *
 * [DuplicateLimits] bound the answer and [DuplicateSearchResult.truncated] reports the matches
 * that did not fit. Matches come back best first: smallest amount difference, then fewest rows,
 * then nearest day, then by ID. Each row is identified by its ID; callers must supply unique IDs.
 */
object DuplicateSearch {
    /** The largest `amountTolerance` a caller may ask for, in currency units. */
    val MAX_AMOUNT_TOLERANCE: BigDecimal = BigDecimal(100)

    /** The finest amount difference that counts: Jet's Currency keeps four decimals. */
    private const val SCALE = 4

    /** The source of rows without a comment. */
    private const val NO_SOURCE = ""

    fun find(
        draft: OperationDraft,
        operations: Iterable<Operation>,
        options: DuplicateSearchOptions = DuplicateSearchOptions(),
    ): DuplicateSearchResult {
        require(options.daysWindow >= 0) { "daysWindow must be non-negative" }
        require(
            options.amountTolerance.signum() >= 0 && options.amountTolerance <= MAX_AMOUNT_TOLERANCE,
        ) { "amountTolerance must be between 0 and $MAX_AMOUNT_TOLERANCE" }

        val query = buildQuery(draft, options)
        return if (query == null) {
            DuplicateSearchResult.EMPTY
        } else {
            searchMatches(query, operations)
        }
    }

    private fun buildQuery(
        draft: OperationDraft,
        options: DuplicateSearchOptions,
    ): SearchQuery? {
        val date = draft.date
        val amount = draft.amount?.takeIf { it.signum() > 0 }
        val typeId = draft.typeId
        val currencyId = draft.currencyId
        val amountUnits = amount?.let(::units)
        val tolerance = units(options.amountTolerance)
        val valid =
            date != null &&
                amount != null &&
                typeId != null &&
                currencyId != null &&
                amountUnits != null &&
                tolerance != null
        return if (!valid) {
            null
        } else {
            SearchQuery(
                draft = draft,
                amount = amount,
                currencyId = currencyId,
                typeId = typeId,
                dateWindow = DateWindow(date, options.daysWindow, amountUnits - tolerance, amountUnits + tolerance),
                options = options,
            )
        }
    }

    private fun searchMatches(
        query: SearchQuery,
        operations: Iterable<Operation>,
    ): DuplicateSearchResult {
        val matches = ArrayList<DuplicateMatch>()
        val documents = HashMap<DocumentKey, ArrayList<Row>>()
        for (op in operations) {
            val row = toMatchingRow(op, query) ?: continue
            if (op.id != query.options.editingId && row.units in query.dateWindow.amountRange) {
                matches += toMatch(listOf(row), query)
            }
            // Every row stays with its document, whatever its amount: left out, a receipt's other
            // lines would look like a receipt of their own (20 + 30 of 20 + 30 + 150).
            val docKey = DocumentKey(row.date, op.accountFrom, op.accountTo, op.typeId, sourceOf(op.comment))
            documents.getOrPut(docKey) { ArrayList() }.add(row)
        }
        val truncated = collectDocumentMatches(documents, query, matches)
        sortMatches(matches, query.dateWindow.date)
        return DuplicateSearchResult(matches, truncated)
    }

    private fun toMatchingRow(
        op: Operation,
        query: SearchQuery,
    ): Row? {
        val opDate = op.date
        val opAmount = op.amount
        val withinCriteria =
            !op.deleted &&
                opDate != null &&
                opAmount != null &&
                op.currencyId == query.currencyId &&
                opAmount.signum() > 0 &&
                opDate >= query.dateWindow.firstDate &&
                opDate <= query.dateWindow.lastDate &&
                query.sameType(op.typeId)
        val opUnits = if (withinCriteria) units(opAmount) else null
        return if (opDate != null && opAmount != null && opUnits != null) {
            Row(op, opDate, opAmount, opUnits)
        } else {
            null
        }
    }

    private fun collectDocumentMatches(
        documents: Map<DocumentKey, ArrayList<Row>>,
        query: SearchQuery,
        matches: MutableList<DuplicateMatch>,
    ): Boolean {
        val groups =
            documents.values
                .asSequence()
                .filter { it.size >= 2 }
                .flatMap { documentGroups(it).asSequence() }
                .filter { group ->
                    group.size >= 2 &&
                        group.none { it.op.id == query.options.editingId } &&
                        group.sumOf { it.units } in query.dateWindow.amountRange
                }
        var truncated = false
        for (group in groups) {
            if (matches.size >= query.options.limits.maxMatches) {
                truncated = true
                break
            }
            matches += toMatch(group, query)
        }
        return truncated
    }

    private fun documentGroups(rows: MutableList<Row>): List<List<Row>> {
        rows.sortBy { it.op.id }
        // Two receipts of one shop on one day share a source; the lines of each were entered
        // together, so they have neighbouring IDs.
        val runs = splitRuns(rows)
        return if (runs.size > 1) listOf(rows) + runs else listOf(rows)
    }

    private fun splitRuns(rows: List<Row>): List<List<Row>> {
        val runs = ArrayList<List<Row>>()
        var start = 0
        for (i in 1 until rows.size) {
            if (rows[i].op.id != rows[i - 1].op.id + 1) {
                runs += rows.subList(start, i)
                start = i
            }
        }
        runs += rows.subList(start, rows.size)
        return runs
    }

    private fun toMatch(
        rows: List<Row>,
        query: SearchQuery,
    ): DuplicateMatch {
        val sorted = rows.sortedBy { it.op.id }
        val total = sorted.fold(BigDecimal.ZERO) { sum, row -> sum + row.amount }
        return DuplicateMatch(
            sorted.map {
                DuplicateOperation(
                    it.op,
                    it.op.accountFrom != query.draft.accountFrom,
                    it.op.accountTo != query.draft.accountTo,
                )
            },
            total.subtract(query.amount).stripTrailingZeros(),
        )
    }

    private fun sortMatches(
        matches: MutableList<DuplicateMatch>,
        date: LocalDate,
    ) {
        // Best first. Every row of a match shares one date, so its first row's distance is the match's.
        matches.sortWith(
            compareBy<DuplicateMatch> { it.amountDifference.abs() }
                .thenBy { it.operations.size }
                .thenBy {
                    abs(
                        ChronoUnit.DAYS.between(
                            date,
                            it.operations
                                .first()
                                .operation.date,
                        ),
                    )
                }.thenBy { it.operations.joinToString("-") { dup -> dup.operation.id.toString() } },
        )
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

    private class DateWindow(
        val date: LocalDate,
        daysWindow: Int,
        lowerUnits: Long,
        upperUnits: Long,
    ) {
        val firstDate: LocalDate = date.minusDays(daysWindow.toLong())
        val lastDate: LocalDate = date.plusDays(daysWindow.toLong())
        val amountRange: LongRange = lowerUnits..upperUnits
    }

    private class SearchQuery(
        val draft: OperationDraft,
        val amount: BigDecimal,
        val currencyId: Long,
        private val typeId: Long,
        val dateWindow: DateWindow,
        val options: DuplicateSearchOptions,
    ) {
        private val kind: OperationKind? = options.kindOf?.invoke(typeId)

        fun sameType(other: Long?): Boolean = other == typeId || kind != null && options.kindOf?.invoke(other) == kind
    }

    private class Row(
        val op: Operation,
        val date: LocalDate,
        val amount: BigDecimal,
        val units: Long,
    )

    private fun units(value: BigDecimal): Long? =
        try {
            value.setScale(SCALE, RoundingMode.HALF_UP).movePointRight(SCALE).longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
}
