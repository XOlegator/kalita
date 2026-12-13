// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import io.kotest.matchers.shouldBe
import kalita.core.Account
import kalita.core.BudgetItem
import kalita.core.Dataset
import kalita.core.Dictionaries
import kalita.core.DuplicateCandidate
import kalita.core.Operation
import kalita.core.OperationDraft
import kalita.core.OperationType
import kalita.core.ReceiptDuplicateCheck
import kalita.i18n.I18n
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class ReceiptDuplicateTextsTest {
    @BeforeEach
    fun forceEnglish() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun resetLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    private val dataset =
        Dataset(
            operations =
                listOf(
                    Operation(
                        id = 101,
                        date = LocalDate.of(2026, 12, 7),
                        amount = BigDecimal("1000.00"),
                        currencyId = 1,
                        budgetItemId = 10,
                        typeId = 2,
                        comment = "UNIVEREXPORT, Tekerška 15: Хлеб",
                        accountFrom = 1,
                    ),
                    Operation(
                        id = 102,
                        date = LocalDate.of(2026, 12, 7),
                        amount = BigDecimal("1310.53"),
                        currencyId = 1,
                        budgetItemId = 11,
                        typeId = 2,
                        comment = "UNIVEREXPORT, Tekerška 15: Сыр",
                        accountFrom = 1,
                    ),
                    Operation(
                        id = 46408,
                        date = LocalDate.of(2026, 12, 4),
                        amount = BigDecimal("2310.53"),
                        currencyId = 1,
                        budgetItemId = 10,
                        typeId = 2,
                        comment = null,
                        accountFrom = 1,
                    ),
                ),
            dictionaries =
                Dictionaries(
                    operationTypes = listOf(OperationType(2, "Расход", null, -1)),
                    accounts = listOf(Account(1, "Муж")),
                    budgetItems =
                        listOf(
                            BudgetItem(10, null, "Молочные продукты", null),
                            BudgetItem(11, null, "Сыр", null),
                        ),
                ),
        )

    @Test
    fun `renders repeat and expand lines matching the receipt review mockup`() {
        val day = LocalDate.of(2026, 12, 4)
        val candidates =
            listOf(
                DuplicateCandidate(
                    "Операция 1",
                    OperationDraft(day, BigDecimal("1000.00"), 1, budgetItemId = 10, typeId = 2, accountFrom = 1),
                ),
                DuplicateCandidate(
                    "Операция 2",
                    OperationDraft(day, BigDecimal("1310.53"), 1, budgetItemId = 11, typeId = 2, accountFrom = 1),
                ),
            )
        val report = ReceiptDuplicateCheck.check(dataset, candidates)
        val lines = ReceiptDuplicateTexts.lines(dataset, report, receiptLineCount = 2)

        val amount = Formatter.amount(BigDecimal("2310.53"))
        lines shouldBe
            listOf(
                ReceiptDuplicateLine(
                    kind = ReceiptDuplicateKind.REPEAT,
                    label = "Repeat:",
                    text =
                        "operation from 07.12.2026 · $amount · from account Муж · UNIVEREXPORT, Tekerška 15" +
                            " — receipt already entered by line items, saving again is not recommended.",
                ),
                ReceiptDuplicateLine(
                    kind = ReceiptDuplicateKind.EXPAND,
                    label = "Expansion:",
                    text =
                        "entry #46408 from 04.12.2026 · $amount · Молочные продукты · from account Муж" +
                            " — will be expanded into individual lines of this receipt.",
                ),
            )

        ReceiptDuplicateTexts.report(dataset, report, receiptLineCount = 2) shouldBe
            "Possible duplicates in the journal — whole-receipt check (not per line):\n" +
            "Repeat: operation from 07.12.2026 · $amount · from account Муж · UNIVEREXPORT, Tekerška 15" +
            " — receipt already entered by line items, saving again is not recommended.\n" +
            "Expansion: entry #46408 from 04.12.2026 · $amount · Молочные продукты · from account Муж" +
            " — will be expanded into individual lines of this receipt."
    }
}
