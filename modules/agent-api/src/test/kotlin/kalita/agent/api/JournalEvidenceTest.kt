// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import io.kotest.matchers.shouldBe
import kalita.core.BudgetItem
import kalita.core.Dataset
import kalita.core.Dictionaries
import kalita.core.Operation
import kalita.core.OperationType
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class JournalEvidenceTest {
    private val expense = OperationType(1, "Расход", 1, -1)
    private val root = BudgetItem(1, null, "Расход", null)
    private val cheese = BudgetItem(2, 1, "Сырные изделия", null)
    private val cookies = BudgetItem(3, 1, "Печенья", null)
    private val dairy = BudgetItem(4, 1, "Молочные продукты", null)
    private val day = LocalDate.of(2026, 11, 20)

    private fun row(
        id: Long,
        item: BudgetItem,
        comment: String,
        deleted: Boolean = false,
    ) = Operation(
        id,
        day,
        BigDecimal("100"),
        1,
        item.id,
        1,
        comment = comment,
        accountFrom = 1,
        deleted = deleted,
    )

    private fun evidence(
        vararg rows: Operation,
        items: List<BudgetItem> = listOf(cheese, cookies, dairy),
        types: List<OperationType> = listOf(expense),
    ) = JournalEvidence(
        Dataset(
            operations = rows.toList(),
            dictionaries = Dictionaries(operationTypes = types, budgetItems = listOf(root) + items),
        ),
    )

    @Test
    fun `a word that opens a line is the product, a passing mention is a quarter of a vote`() {
        val journal =
            evidence(
                row(1, cookies, "Idea Marketi doo: KREKER TUC SIR 100G MONDELEZ (крекеры с сыром)"),
                row(2, cookies, "Idea Market doo: KREKER TUC SIR 100G (2)"),
                row(3, cheese, "Maxi: Sir Gauda 48%mm ribana 200g (тёртый сыр гауда)"),
                row(4, cheese, "Maxi: Sirko sir.nam.min 60% mm (плавленый сыр)"),
            )
        // Two passing mentions (a quarter each) against two lines that are cheese: 2 of 2.5.
        journal.answer(listOf("sir")) shouldBe JournalAnswer(cheese.id, 0.8, 2)
    }

    @Test
    fun `the first two words of a line name the product, in either script`() {
        val journal =
            evidence(
                row(1, dairy, "Idea: MLEKO SVEZE 2.8% 1.75L"),
                row(2, dairy, "Maxi: Sv.mleko Moja Kravica XXL1,75l (молоко)"),
            )
        journal.answer(listOf("mleko")) shouldBe JournalAnswer(dairy.id, 1.0, 2)
        // The Russian gloss in brackets is not heard at all — it transliterates to «burek», «moloko»…
        journal.answer(listOf("молоко")) shouldBe null
        val glossed =
            evidence(
                row(1, cookies, "Idea: KREKER TUC SIR 100G (крекеры с сыром)"),
                row(2, cookies, "Idea: KREKER TUC SIR 100G (крекеры с сыром)"),
            )
        glossed.answer(listOf("sir")) shouldBe null
    }

    @Test
    fun `a single row, a tie or a bare mention is no answer`() {
        evidence(row(1, dairy, "Idea: MLEKO SVEZE 2.8% 1.75L")).answer(listOf("mleko")) shouldBe null
        evidence(
            row(1, dairy, "Idea: MLEKO SVEZE"),
            row(2, cookies, "Idea: MLEKO COKOLADA"),
        ).answer(listOf("mleko")) shouldBe
            null
        evidence(
            row(1, cookies, "KREKER TUC SIR 100G"),
            row(2, cookies, "KREKER TUC SIR 100G"),
        ).answer(listOf("sir")) shouldBe
            null
        evidence(row(1, dairy, "Idea: MLEKO SVEZE 2.8% 1.75L")).answer(emptyList()) shouldBe null
    }

    @Test
    fun `deleted rows and items outside the expenses are not heard`() {
        val income = BudgetItem(9, null, "Доход", null)
        val journal =
            evidence(
                row(1, dairy, "Idea: MLEKO SVEZE 2.8% 1.75L", deleted = true),
                row(2, dairy, "Idea: MLEKO SVEZE 2.8% 1.75L"),
                row(3, income, "Idea: MLEKO SVEZE 2.8% 1.75L"),
                row(4, income, "Idea: MLEKO SVEZE 2.8% 1.75L"),
                items = listOf(cheese, cookies, dairy, income),
            )
        // Only one live expense row is left: not a habit yet.
        journal.answer(listOf("mleko")) shouldBe null
    }

    @Test
    fun `a phrase of several words is matched as a whole`() {
        val household = BudgetItem(5, 1, "Хозтовары", null)
        val journal =
            evidence(
                row(1, household, "Максима: SREDSTVO ZA ČIŠĆENJE 500ml"),
                row(2, household, "Максима: Sredstvo za čišćenje i omekšivač"),
                items = listOf(cheese, cookies, dairy, household),
            )
        journal.answer(listOf("sredstvo za čišćenje")) shouldBe JournalAnswer(household.id, 1.0, 2)
        // Words that are each there, but not in a row.
        journal.answer(listOf("čišćenje sredstvo")) shouldBe null
    }
}
