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
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class ReceiptDuplicateTextsTest {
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
                    label = "Повтор:",
                    text =
                        "операция от 07.12.2026 · $amount · со счёта Муж · UNIVEREXPORT, Tekerška 15" +
                            " — чек уже занесён по позициям, повторное сохранение нежелательно.",
                ),
                ReceiptDuplicateLine(
                    kind = ReceiptDuplicateKind.EXPAND,
                    label = "Раскрытие:",
                    text =
                        "запись №46408 от 04.12.2026 · $amount · Молочные продукты · со счёта Муж" +
                            " — будет раскрыта на отдельные строки этого чека.",
                ),
            )

        ReceiptDuplicateTexts.report(dataset, report, receiptLineCount = 2) shouldBe
            "Возможные дубли в журнале — проверка по чеку целиком (не по позициям):\n" +
            "Повтор: операция от 07.12.2026 · $amount · со счёта Муж · UNIVEREXPORT, Tekerška 15" +
            " — чек уже занесён по позициям, повторное сохранение нежелательно.\n" +
            "Раскрытие: запись №46408 от 04.12.2026 · $amount · Молочные продукты · со счёта Муж" +
            " — будет раскрыта на отдельные строки этого чека."
    }
}
