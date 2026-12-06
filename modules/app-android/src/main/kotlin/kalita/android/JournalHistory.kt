// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.core.Dataset
import kalita.core.DateCondition
import kalita.core.JournalColumn
import kalita.core.JournalFilter
import kalita.core.JournalQuery
import kalita.core.JournalRow
import kalita.core.RateService
import kalita.core.SortKey
import kalita.presentation.JournalRowFormatter
import kalita.presentation.JournalState
import java.time.LocalDate

/** Older matching entries are independent of the period-filtered rows used for the totals. */
internal fun olderJournalRows(
    dataset: Dataset,
    state: JournalState,
    today: LocalDate = LocalDate.now(),
): List<JournalRow> {
    val period =
        state.filter.conditions
            .filterIsInstance<DateCondition>()
            .singleOrNull()
    val start = period?.intervals?.mapNotNull { it.from?.resolve(today) }?.minOrNull()
    return if (start == null) {
        emptyList()
    } else {
        val withoutDate = JournalFilter(state.filter.conditions.filterNot { it is DateCondition })
        JournalQuery(dataset, RateService.of(dataset))
            .run(
                withoutDate,
                listOf(SortKey(JournalColumn.Date, descending = true)),
                state.reductionCurrencyId,
                today,
                state.showDeleted,
            ).filter { row ->
                row.operation.date?.isBefore(start) == true &&
                    (
                        state.textFilter.isBlank() ||
                            JournalRowFormatter.allText(dataset, row).contains(state.textFilter, ignoreCase = true)
                    )
            }
    }
}
