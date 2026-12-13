// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.qt.widgets.QApplication
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.presentation.Strings
import kalita.storage.mdb.createDemoFixture
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Path
import java.time.LocalDate

/**
 * Offscreen Qt tests for [SaldoPanel]'s whole-number ceiling-by-magnitude formatting.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SaldoPanelTest {
    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    @Test
    fun `balances and totals round up to whole numbers without fractional parts`(
        @TempDir dir: Path,
    ) {
        val file = createDemoFixture(dir.resolve("Data.mdb").toFile(), operationCount = 0)
        val settings = AppSettings(dir.resolve("config"))
        val ctrl = AppController(settings)
        ctrl.openDatabase(file)
        try {
            ctrl.addCurrency("RUB", "RUB")
            ctrl.addBudgetItem(null, "Расход")
            val ds = (ctrl.state.value as AppState.Ready).dataset
            val cur = ds.currencies.first().id
            val acc = ds.accounts.first().id
            val cat = ds.budgetItems.first().id
            val income = ds.operationTypes.first { it.kind == OperationKind.Income }.id
            val expense = ds.operationTypes.first { it.kind == OperationKind.Expense }.id
            ctrl.addOperation(
                OperationDraft(LocalDate.of(2026, 1, 5), BigDecimal("100.01"), cur, cat, income, null, null, null, acc),
            )
            ctrl.addOperation(
                OperationDraft(
                    LocalDate.of(2026, 1, 6),
                    BigDecimal("250.25"),
                    cur,
                    cat,
                    expense,
                    null,
                    null,
                    acc,
                    null,
                ),
            )

            val panel = SaldoPanel(ctrl)
            panel.refreshData()

            val model = checkNotNull(panel.tableView.model())
            model.rowCount() shouldBe 2
            // Line: received 100.01 -> 101, spent 250.25 -> 251, balance -150.24 -> -151
            model.data(model.index(0, 2)).toString() shouldBe "101"
            model.data(model.index(0, 3)).toString() shouldBe "251"
            model.data(model.index(0, 4)).toString() shouldBe "-151"
            // Total row:
            model.data(model.index(1, 0)).toString() shouldBe Strings.TOTAL
            model.data(model.index(1, 2)).toString() shouldBe "101"
            model.data(model.index(1, 3)).toString() shouldBe "251"
            model.data(model.index(1, 4)).toString() shouldBe "-151"
        } finally {
            ctrl.closeDatabase()
        }
    }
}
