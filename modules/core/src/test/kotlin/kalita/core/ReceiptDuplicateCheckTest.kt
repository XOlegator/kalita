// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.core

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class ReceiptDuplicateCheckTest {
    private val day = LocalDate.of(2026, 12, 4)

    private val dictionaries =
        Dictionaries(
            operationTypes = listOf(OperationType(2, "Расход", null, -1)),
            accounts = listOf(Account(1, "Муж")),
            budgetItems =
                listOf(
                    BudgetItem(10, null, "Молочные продукты", null),
                    BudgetItem(11, null, "Фрукты", null),
                ),
        )

    private fun dataset(vararg operations: Operation) =
        Dataset(
            operations = operations.toList(),
            dictionaries = dictionaries,
        )

    private fun draft(
        amount: String,
        item: Long = 10,
        comment: String = "Idea 607: позиция",
    ) = OperationDraft(
        date = day,
        amount = BigDecimal(amount),
        currencyId = 1,
        budgetItemId = item,
        typeId = 2,
        comment = comment,
        accountFrom = 1,
    )

    private fun op(
        id: Long,
        amount: String,
        opDay: LocalDate = day,
        item: Long? = 10,
        comment: String? = "UNIVEREXPORT, Tekerška 15: позиция",
    ) = Operation(
        id = id,
        date = opDay,
        amount = BigDecimal(amount),
        currencyId = 1,
        budgetItemId = item,
        typeId = 2,
        comment = comment,
        accountFrom = 1,
    )

    @Test
    fun `individual receipt lines never match unrelated journal rows`() {
        val ds =
            dataset(
                op(1, "129.99", comment = "молоко"),
                op(2, "229.99", comment = "масло"),
            )
        val candidates =
            listOf(
                DuplicateCandidate("Операция 1", draft("129.99", 10)),
                DuplicateCandidate("Операция 2", draft("229.99", 11)),
            )
        ReceiptDuplicateCheck.check(ds, candidates).clean.shouldBeTrue()
    }

    @Test
    fun `finds both itemized repeat and single-row expansion for the whole receipt`() {
        val ds =
            dataset(
                op(101, "100.00", opDay = day.plusDays(1)),
                op(102, "259.98", opDay = day.plusDays(1)),
                op(46408, "359.98", comment = null),
            )
        val candidates =
            listOf(
                DuplicateCandidate("Операция 1", draft("129.99", 10)),
                DuplicateCandidate("Операция 2", draft("229.99", 11)),
            )
        val report = ReceiptDuplicateCheck.check(ds, candidates)
        report.clean.shouldBeFalse()
        report.findings shouldHaveSize 2
        report.findings[0].rows.map { it.operation.id } shouldBe listOf(101L, 102L)
        report.findings[0].candidates shouldBe listOf(0, 1)
        report.findings[1].rows.map { it.operation.id } shouldBe listOf(46408L)
        report.findings[1].candidates shouldBe listOf(0, 1)
    }

    @Test
    fun `totalDraftOverride detects whole-receipt duplicates while lines lack budget items`() {
        val ds = dataset(op(46408, "359.98", comment = "из выписки"))
        val total = draft("359.98").copy(budgetItemId = null, comment = null)
        val report = ReceiptDuplicateCheck.check(ds, emptyList(), totalDraftOverride = total)
        report.clean.shouldBeFalse()
        report.findings
            .single()
            .rows
            .single()
            .operation.id shouldBe 46408L
    }

    @Test
    fun `session skips expand question after keep-old on repeat and offers keep-both after keep-both`() {
        val ds =
            dataset(
                op(101, "100.00"),
                op(102, "259.98"),
                op(46408, "359.98", comment = null),
            )
        val candidates =
            listOf(
                DuplicateCandidate("Операция 1", draft("129.99", 10)),
                DuplicateCandidate("Операция 2", draft("229.99", 11)),
            )
        val report = ReceiptDuplicateCheck.check(ds, candidates)

        val keepOld = DuplicateSession(candidates, report, DuplicateSource.RECEIPT)
        val repeatFinding = keepOld.next()!!
        keepOld.decide(repeatFinding, DuplicateAction.KEEP_OLD)
        keepOld.next() shouldBe null
        keepOld.plan().inserts.shouldBeEmpty()
        keepOld.plan().softDeletes.shouldBeEmpty()

        val keepBoth = DuplicateSession(candidates, report, DuplicateSource.RECEIPT)
        keepBoth.decide(keepBoth.next()!!, DuplicateAction.KEEP_BOTH)
        val expandFinding = keepBoth.next()!!
        keepBoth.actions(expandFinding).contains(DuplicateAction.REPLACE).shouldBeTrue()
        keepBoth.actions(expandFinding).contains(DuplicateAction.KEEP_BOTH).shouldBeTrue()
        keepBoth.decide(expandFinding, DuplicateAction.REPLACE)
        keepBoth.plan().inserts shouldBe setOf(0, 1)
        keepBoth.plan().softDeletes shouldBe setOf(46408L)
    }
}
