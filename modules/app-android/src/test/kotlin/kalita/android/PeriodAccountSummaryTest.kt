// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import io.kotest.matchers.shouldBe
import kalita.core.Account
import kalita.core.Currency
import kalita.core.DateCondition
import kalita.core.DateInterval
import kalita.core.Dataset
import kalita.core.JournalFilter
import kalita.core.JournalQuery
import kalita.core.Operation
import kalita.core.RateService
import kalita.presentation.JournalState
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class PeriodAccountSummaryTest {
    private val day = LocalDate.of(2026, 11, 29)
    private fun operation(id: Long, date: LocalDate, amount: String, from: Long? = null, to: Long? = null, currency: Long = 1) =
        Operation(id, date, BigDecimal(amount), currency, null, null, accountFrom = from, accountTo = to)

    @Test
    fun `period movements and closing balances stay independent of older history pagination`() {
        val dataset = Dataset(
            operations = listOf(
                operation(1, day.minusMonths(1), "100", to = 1),
                operation(2, day.minusDays(1), "30", from = 1, to = 2),
                operation(3, day.minusDays(1), "10", from = 2),
                operation(4, day.minusMonths(1), "999", to = 3),
            ),
            accounts = listOf(Account(1, "A"), Account(2, "B"), Account(3, "C")),
            currencies = listOf(Currency(1, "RUB", "RUB")), baseCurrencyOverride = 1,
        )
        val filter = JournalFilter(listOf(DateCondition(listOf(DateInterval.month(2026, 11)))))
        val rows = JournalQuery(dataset, RateService.of(dataset)).run(filter, reductionCurrencyId = 1, today = day)
        val state = JournalState(rows = rows, filter = filter, reductionCurrencyId = 1)
        periodAccountSummary(dataset, state, day) shouldBe listOf(
            PeriodAccountLine(1, BigDecimal.ZERO, BigDecimal("30"), BigDecimal("70"), false),
            PeriodAccountLine(2, BigDecimal("30"), BigDecimal("10"), BigDecimal("20"), false),
        )
        olderJournalRows(dataset, state, day).map { it.operation.id }.toSet() shouldBe setOf(1L, 4L)
    }

    @Test
    fun `unknown rates make closing and period values explicitly incomplete`() {
        val dataset = Dataset(
            operations = listOf(operation(1, day, "12", to = 1, currency = 2)),
            accounts = listOf(Account(1, "A")), currencies = listOf(Currency(1, "RUB", "RUB"), Currency(2, "EUR", "EUR")),
            baseCurrencyOverride = 1,
        )
        val filter = JournalFilter(listOf(DateCondition(listOf(DateInterval.month(2026, 11)))))
        val state = JournalState(rows = JournalQuery(dataset, RateService.of(dataset)).run(filter, reductionCurrencyId = 1, today = day), filter = filter, reductionCurrencyId = 1)
        periodAccountSummary(dataset, state, day).single().incomplete shouldBe true
    }
}
