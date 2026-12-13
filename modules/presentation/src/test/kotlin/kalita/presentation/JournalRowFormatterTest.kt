// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kalita.core.BudgetItem
import kalita.core.JournalColumn
import kalita.core.JournalFilter
import kalita.core.OperationKind
import kalita.i18n.I18n
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class JournalRowFormatterTest {
    private val dataset = DemoPresentationData.dataset
    private val row = JournalQueryFixture.rows(dataset).first { it.operation.id == 100L }

    @AfterEach
    fun restoreLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @Test
    fun `cellText formats the account and date columns`() {
        JournalRowFormatter.cellText(dataset, row, JournalColumn.AccountFrom) shouldBe "Основной"
        JournalRowFormatter.cellText(dataset, row, JournalColumn.AccountTo) shouldBe "Муж"
        JournalRowFormatter.cellText(dataset, row, JournalColumn.Date) shouldBe "26.01.2006"
    }

    @Test
    fun `allText contains every column's cellText`() {
        val all = JournalRowFormatter.allText(dataset, row)
        all shouldContain "Основной"
        all shouldContain "Муж"
        all shouldContain "26.01.2006"
    }

    @Test
    fun `system operation types and unmodified root budget items localize cleanly`() {
        KalitaTranslations.ensureBuiltInsLoaded()
        val incomeOp = dataset.operationTypes.first { it.kind == OperationKind.Income }
        val expenseOp = dataset.operationTypes.first { it.kind == OperationKind.Expense }
        val transferOp = dataset.operationTypes.first { it.kind == OperationKind.Transfer }
        val transferRoot = dataset.budgetItem(transferOp.budgetRootId)
        val childItem = BudgetItem(id = 999L, parentId = 2L, name = "Продукты", ord = 1L)

        I18n.setLanguage("en")
        Strings.operationTypeName(incomeOp) shouldBe "Income"
        Strings.operationTypeName(expenseOp) shouldBe "Expense"
        Strings.operationTypeName(transferOp) shouldBe "Transfer"
        Strings.budgetItemName(dataset.operationTypes, transferRoot) shouldBe "Transfer"
        Strings.budgetItemName(dataset.operationTypes, childItem) shouldBe "Продукты"

        I18n.setLanguage("ru")
        Strings.operationTypeName(incomeOp) shouldBe "Приход"
        Strings.operationTypeName(expenseOp) shouldBe "Расход"
        Strings.operationTypeName(transferOp) shouldBe "Перемещение"
        Strings.budgetItemName(dataset.operationTypes, transferRoot) shouldBe "Перемещение"

        I18n.setLanguage("sr")
        Strings.operationTypeName(transferOp) shouldBe "Пренос"

        I18n.setLanguage("sr-Latn")
        Strings.operationTypeName(transferOp) shouldBe "Prenos"
    }
}

private object JournalQueryFixture {
    fun rows(dataset: kalita.core.Dataset) =
        kalita.core.JournalQuery(dataset, kalita.core.RateService.of(dataset)).run(JournalFilter.NONE)
}
