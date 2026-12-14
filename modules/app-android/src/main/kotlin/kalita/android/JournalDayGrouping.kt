// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.core.Aggregate
import kalita.core.JournalRow
import kalita.core.aggregate
import java.time.LocalDate

/**
 * Groups journal rows into one entry per day, in the order they already come in — so [rows] must
 * already be sorted by date (e.g. via [kalita.core.JournalPresenter.setSort]) for same-day rows to
 * land in one group instead of splitting across several. [JournalRow.values]'s `convertedAmount`
 * is already in the journal's reduction currency (dev_plan.md §5.2), so the day's total is a plain
 * [aggregate] sum over it, not a per-currency breakdown — same as the desktop grid's own footer.
 * `null` total (via [aggregate]'s own "empty column, empty cell" rule) means every row that day is
 * missing a rate (§5.5), not a real zero.
 */
fun groupByDay(rows: List<JournalRow>): List<JournalDayGroup> {
    val groups = LinkedHashMap<LocalDate?, MutableList<JournalRow>>()
    for (row in rows) {
        groups.getOrPut(row.operation.date) { mutableListOf() }.add(row)
    }
    return groups.map { (date, dayRows) ->
        JournalDayGroup(date, dayRows, aggregate(dayRows.map { it.values.convertedAmount }, Aggregate.Sum))
    }
}

/**
 * Returns the `LazyColumn` item index of [operationId] inside [groups], accounting for one
 * sticky day header item before each group's rows, or `null` if [operationId] is absent.
 */
fun journalLazyItemIndex(
    groups: List<JournalDayGroup>,
    operationId: Long,
): Int? {
    var index = 0
    for (group in groups) {
        index += 1 // Skip this group's stickyHeader item.
        val rowOffset = group.rows.indexOfFirst { it.operation.id == operationId }
        if (rowOffset >= 0) return index + rowOffset
        index += group.rows.size
    }
    return null
}

/**
 * Computes the number of older rows to load (in multiples of [pageSize], capped at [totalOlder])
 * so the item at [olderIndex] becomes visible.
 */
fun requiredOlderRowsCount(
    olderIndex: Int,
    pageSize: Int,
    totalOlder: Int,
): Int {
    if (olderIndex < 0 || pageSize <= 0 || totalOlder <= 0) return 0
    val needed = olderIndex + 1
    val pages = (needed + pageSize - 1) / pageSize
    return (pages * pageSize).coerceAtMost(totalOlder)
}
