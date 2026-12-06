// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.core

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.LocalDate

class DuplicateSearchTest {
    private val date = LocalDate.of(2026, 11, 28)
    private val draft = OperationDraft(date, BigDecimal("100.00"), 1, typeId = 2, accountFrom = 3, accountTo = 4)

    private fun op(
        id: Long,
        amount: String = "100",
        day: LocalDate = date,
    ) = Operation(
        id,
        day,
        BigDecimal(amount),
        1,
        null,
        2,
        accountFrom = 3,
        accountTo = 4,
    )

    @Test
    fun `singles compare numeric amounts and report both account differences`() {
        val same = op(1).copy(date = date.minusDays(3))
        val different = op(2).copy(date = date.plusDays(3), accountFrom = 9, accountTo = null)
        val result = DuplicateSearch.find(draft, listOf(same, different))
        result.matches shouldBe
            listOf(
                DuplicateMatch(listOf(DuplicateOperation(same, false, false))),
                DuplicateMatch(listOf(DuplicateOperation(different, true, true))),
            )
        result.truncated.shouldBeFalse()
    }

    /** A journal row with a «источник: позиция» comment — a line of a receipt or of another entered document. */
    private fun line(
        id: Long,
        amount: String,
        source: String,
        accountFrom: Long? = 3,
        accountTo: Long? = 4,
    ) = op(id, amount, date).copy(comment = "$source: позиция", accountFrom = accountFrom, accountTo = accountTo)

    @Test
    fun `a document of any size sums up and reports the difference and both account differences`() {
        // One receipt: same day, accounts and source («Магазин: позиции», case and blanks ignored).
        val a = op(1, "20").copy(comment = "Магазин: хлеб", accountFrom = 7, accountTo = 8)
        val b = op(2, "30").copy(comment = "Магазин : молоко", accountFrom = 7, accountTo = 8)
        val c = op(3, "50.00").copy(comment = "магазин: сыр", accountFrom = 7, accountTo = 8)
        // Another receipt the next day, its lines without any source.
        val d = op(4, "0.01", date.plusDays(1))
        val e = op(5, "99.99", date.plusDays(1))
        val result = DuplicateSearch.find(draft, listOf(a, b, c, d, e))
        val three = result.matches.first { it.operations.size == 3 }
        three.operations.map { it.operation.id } shouldBe listOf(1L, 2L, 3L)
        three.amountDifference shouldBe BigDecimal.ZERO
        three.operations.forEach {
            it.accountFromMismatch.shouldBeTrue()
            it.accountToMismatch.shouldBeTrue()
        }
        val pair = result.matches.first { it.operations.size == 2 }
        pair.operations.map { it.operation.id } shouldBe listOf(4L, 5L)
        pair.amountDifference shouldBe BigDecimal.ZERO
        result.matches shouldHaveSize 2
        result.truncated.shouldBeFalse()
    }

    @Test
    fun `a document shares one day accounts type and source`() {
        fun matches(other: Operation) = DuplicateSearch.find(draft, listOf(line(1, "40", "Maxi"), other)).matches

        matches(line(2, "60", "Maxi")) shouldHaveSize 1
        // Another receipt of the same day and account is another document.
        matches(line(2, "60", "Idea Market doo")).shouldBeEmpty()
        // A line without a source is not known to belong to the one with it.
        matches(op(2, "60").copy(comment = "сыр")).shouldBeEmpty()
        matches(op(2, "60")).shouldBeEmpty()
        matches(line(2, "60", "Maxi", accountFrom = 9)).shouldBeEmpty()
        matches(line(2, "60", "Maxi", accountTo = 8)).shouldBeEmpty()
        matches(line(2, "60", "Maxi").copy(date = date.minusDays(1))).shouldBeEmpty()
        // Lines without any source are one document with each other.
        DuplicateSearch
            .find(
                draft,
                listOf(op(1, "40"), op(2, "60"), op(3, "60").copy(accountFrom = 9)),
            ).matches shouldHaveSize
            1
    }

    @Test
    fun `two receipts of one shop are two documents, and lines entered at different times are still one`() {
        // The same shop twice on one day, some time apart (another receipt's line in between):
        // each receipt was entered in one go, so its lines have neighbouring IDs.
        val twice =
            listOf(
                line(1, "40", "Maxi"),
                line(2, "60", "Maxi"),
                line(5, "10", "Idea"),
                line(8, "40", "Maxi"),
                line(9, "60", "Maxi"),
            )
        val separate = DuplicateSearch.find(draft, twice)
        separate.matches.map { match -> match.operations.map { it.operation.id } }.toSet() shouldBe
            setOf(listOf(1L, 2L), listOf(8L, 9L))
        // Drafts of one receipt confirmed one by one, interleaved with another receipt's: no neighbours.
        val interleaved =
            listOf(line(1, "40", "Lidl"), line(2, "10", "Idea"), line(3, "60", "Lidl"), line(4, "90", "Idea"))
        val together = DuplicateSearch.find(draft, interleaved)
        together.matches.map { match -> match.operations.map { it.operation.id } } shouldBe
            listOf(listOf(1L, 3L), listOf(2L, 4L))
    }

    @Test
    fun `an edited row is not a duplicate of the rest of its own receipt`() {
        // 20 + 30 = 50: editing the 50 of this receipt must not find its own first two lines.
        val receipt = listOf(line(1, "20", "Maxi"), line(2, "30", "Maxi"), line(3, "50", "Maxi"))
        DuplicateSearch
            .find(
                draft.copy(amount = BigDecimal("50")),
                receipt,
                DuplicateSearchOptions(editingId = 3),
            ).matches
            .shouldBeEmpty()
        // The same rows seen by a new draft are a receipt of 100, not a duplicate of a line.
        DuplicateSearch
            .find(draft, receipt)
            .matches
            .single()
            .operations shouldHaveSize 3
        // And another receipt's lines still add up for the edit.
        val both = receipt + line(4, "20", "Idea") + line(5, "30", "Idea")
        DuplicateSearch
            .find(draft.copy(amount = BigDecimal("50")), both, DuplicateSearchOptions(editingId = 3))
            .matches
            .single()
            .operations
            .map { it.operation.id } shouldBe listOf(4L, 5L)
    }

    @Test
    fun `a document is compared whole and never recombined`() {
        // Regression: a receipt's lines used to be tried in every combination, so a new receipt's
        // line equal to a few lines of another receipt was reported as a duplicate.
        val receipt = listOf(line(1, "20", "Микромаркет"), line(2, "30", "Микромаркет"), line(3, "150", "Микромаркет"))
        val part =
            DuplicateSearch.find(
                draft.copy(amount = BigDecimal("50")),
                receipt,
                DuplicateSearchOptions(amountTolerance = BigDecimal("5")),
            )
        part.matches.shouldBeEmpty()
        // The same three lines without a source are still one document, not three.
        val anonymous = receipt.map { it.copy(comment = null) }
        DuplicateSearch
            .find(
                draft.copy(amount = BigDecimal("50")),
                anonymous,
                DuplicateSearchOptions(amountTolerance = BigDecimal("5")),
            ).matches
            .shouldBeEmpty()
        // The whole receipt does meet its own total.
        val whole = DuplicateSearch.find(draft.copy(amount = BigDecimal("200")), receipt)
        whole.matches
            .single()
            .operations
            .map { it.operation.id } shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `groups never span two days`() {
        val a = op(1, "40", date.minusDays(1))
        val b = op(2, "60", date)
        DuplicateSearch.find(draft, listOf(a, b)).matches.shouldBeEmpty()
    }

    @Test
    fun `amount tolerance widens singles and documents`() {
        // A bank line off by half a unit, and a receipt whose lines add up to the same half-unit miss.
        val result =
            DuplicateSearch.find(
                draft,
                listOf(op(1, "99.50").copy(comment = "с карты"), op(2, "40"), op(3, "59.50")),
                DuplicateSearchOptions(amountTolerance = BigDecimal("1")),
            )
        result.matches shouldHaveSize 2
        // Best first: the nearer single, then the group; both half a unit off.
        result.matches[0].operations.map { it.operation.id } shouldBe listOf(1L)
        result.matches[0].amountDifference shouldBe BigDecimal("-0.5")
        result.matches[1].operations.map { it.operation.id } shouldBe listOf(2L, 3L)
        result.matches[1].amountDifference shouldBe BigDecimal("-0.5")
    }

    @Test
    fun `tolerance is capped and must not be negative`() {
        assertThrows<IllegalArgumentException> {
            DuplicateSearch.find(draft, emptyList(), DuplicateSearchOptions(amountTolerance = BigDecimal("-0.01")))
        }
        assertThrows<IllegalArgumentException> {
            DuplicateSearch.find(draft, emptyList(), DuplicateSearchOptions(amountTolerance = BigDecimal("100.01")))
        }
        DuplicateSearch
            .find(
                draft,
                listOf(op(1, "200")),
                DuplicateSearchOptions(amountTolerance = DuplicateSearch.MAX_AMOUNT_TOLERANCE),
            ).matches shouldHaveSize
            1
    }

    @Test
    fun `kindOf lets another type of the same kind match`() {
        val otherType = op(1).copy(typeId = 7)
        DuplicateSearch.find(draft, listOf(otherType)).matches.shouldBeEmpty()
        val result =
            DuplicateSearch.find(
                draft,
                listOf(otherType),
                DuplicateSearchOptions(
                    kindOf = { id ->
                        if (id == 2L || id == 7L) OperationKind.Expense else null
                    },
                ),
            )
        result.matches shouldHaveSize 1
    }

    @Test
    fun `pairs are found and unrelated rows cannot form groups`() {
        val a = op(1, "40")
        val b = op(2, "60")
        val result = DuplicateSearch.find(draft, listOf(a, b, op(3, "60").copy(typeId = 8)))
        result.matches shouldBe
            listOf(DuplicateMatch(listOf(DuplicateOperation(a, false, false), DuplicateOperation(b, false, false))))
    }

    @Test
    fun `deleted edited invalid and mismatched rows are excluded`() {
        val rows =
            listOf(
                op(1),
                op(2).copy(deleted = true),
                op(3).copy(date = date.plusDays(4)),
                op(4).copy(date = date.minusDays(4)),
                op(5).copy(typeId = 3),
                op(6).copy(currencyId = 2),
                op(7).copy(date = null),
                op(8).copy(amount = null),
                op(9, "0"),
                op(10, "-1"),
                op(11).copy(typeId = null),
                op(12).copy(currencyId = null),
            )
        DuplicateSearch.find(draft, rows, DuplicateSearchOptions(editingId = 1)).matches.shouldBeEmpty()
        DuplicateSearch
            .find(draft, listOf(op(1).copy(date = date.plusDays(1))), DuplicateSearchOptions(daysWindow = 0))
            .matches
            .shouldBeEmpty()
    }

    @Test
    fun `incomplete or non-positive drafts do not match`() {
        val drafts =
            listOf(
                draft.copy(date = null),
                draft.copy(amount = null),
                draft.copy(amount = BigDecimal.ZERO),
                draft.copy(amount = BigDecimal("-1")),
                draft.copy(typeId = null),
                draft.copy(currencyId = null),
            )
        drafts.forEach { DuplicateSearch.find(it, listOf(op(1))).matches.shouldBeEmpty() }
        assertThrows<IllegalArgumentException> {
            DuplicateSearch.find(draft, emptyList(), DuplicateSearchOptions(daysWindow = -1))
        }
    }

    @Test
    fun `more matches than the limit are reported as truncated`() {
        // Four receipts, each 40 + 60, in whatever order they come.
        val documents =
            (1L..4L).flatMap { n ->
                listOf(line(n * 2 - 1, "40", "Магазин $n"), line(n * 2, "60", "Магазин $n"))
            }
        val full = DuplicateSearch.find(draft, documents.shuffled())
        full.matches shouldHaveSize 4
        full.truncated.shouldBeFalse()
        // A long day is no work at all any more: every row is looked at, however many there are.
        val longDay = (1L..60L).map { op(it, "2").copy(comment = "Магазин: позиция $it") }
        val itsTotal = DuplicateSearch.find(draft.copy(amount = BigDecimal("120")), longDay)
        itsTotal.truncated.shouldBeFalse()
        itsTotal.matches.single().operations shouldHaveSize 60
        val cut =
            DuplicateSearch.find(
                draft,
                documents,
                DuplicateSearchOptions(limits = DuplicateLimits(maxMatches = 2)),
            )
        cut.truncated.shouldBeTrue()
        cut.matches shouldHaveSize 2
        assertThrows<IllegalArgumentException> { DuplicateLimits(maxMatches = 0) }
    }

    @Test
    fun `matches are ordered best first regardless of input order`() {
        val exact = op(1, "100", date.plusDays(2))
        val near = op(2, "100.5")
        val group = listOf(op(3, "40"), op(4, "60.5"))
        val result =
            DuplicateSearch.find(
                draft,
                listOf(group[1], group[0], exact, near),
                DuplicateSearchOptions(amountTolerance = BigDecimal("1")),
            )
        result.matches
            .map { it.amountDifference.abs() }
            .zipWithNext()
            .forEach { (a, b) -> (a <= b).shouldBeTrue() }
        result.matches
            .first()
            .operations
            .single()
            .operation.id shouldBe 1L
    }
}
