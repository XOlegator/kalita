// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.qt.core.QDate
import io.qt.core.QSettings
import io.qt.widgets.QApplication
import kalita.core.DateCondition
import kalita.core.DateInterval
import kalita.core.JournalFilter
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.presentation.Formatter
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
 * Offscreen Qt UI tests for account closing dates in [DictionaryBrowser], [AccountEditDialog],
 * [AppController], and [SaldoPanel].
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccountClosingDateTest {
    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    private inline fun withIsolatedQSettings(block: () -> Unit) {
        val prevOrg = QApplication.organizationName()
        val prevApp = QApplication.applicationName()
        QApplication.setOrganizationName("kalita-test")
        QApplication.setApplicationName("kalita-test-closing-${System.nanoTime()}")
        QSettings().apply { clear(); sync() }
        try {
            block()
        } finally {
            QSettings().apply { clear(); sync() }
            QApplication.setOrganizationName(prevOrg)
            QApplication.setApplicationName(prevApp)
        }
    }

    @Test
    fun `closing date shows in accounts dictionary, persists across reopen, and filters SaldoPanel by period`(@TempDir dir: Path) =
        withIsolatedQSettings {
            val file = createDemoFixture(dir.resolve("Data.mdb").toFile(), operationCount = 0)
            val settings = AppSettings(dir.resolve("config"))
            val ctrl = AppController(settings)
            ctrl.openDatabase(file)
            try {
                ctrl.addCurrency("RUB", "RUB")
                ctrl.addBudgetItem(null, "Приход")
                val ds0 = (ctrl.state.value as AppState.Ready).dataset
                val cur = ds0.currencies.first().id
                val cat = ds0.budgetItems.first().id
                val income = ds0.operationTypes.first { it.kind == OperationKind.Income }.id
                val activeAcc = ds0.accounts.first().id

                val lastMonthEnd = LocalDate.now().withDayOfMonth(1).minusDays(1)
                val thisMonthFirst = LocalDate.now().withDayOfMonth(1)
                ctrl.addAccount("Старый счёт", closedOn = lastMonthEnd)
                ctrl.addAccount("Закрыт в этом месяце", closedOn = thisMonthFirst)
                val ds1 = (ctrl.state.value as AppState.Ready).dataset
                val oldAcc = ds1.accounts.first { it.name == "Старый счёт" }.id
                val partialAcc = ds1.accounts.first { it.name == "Закрыт в этом месяце" }.id

                ctrl.addOperation(OperationDraft(LocalDate.of(2025, 1, 10), BigDecimal("500"), cur, cat, income, null, null, null, activeAcc))
                ctrl.addOperation(OperationDraft(LocalDate.of(2025, 1, 11), BigDecimal("300"), cur, cat, income, null, null, null, oldAcc))
                ctrl.addOperation(OperationDraft(LocalDate.of(2025, 1, 12), BigDecimal("200"), cur, cat, income, null, null, null, partialAcc))

                val window = MainWindow(ctrl, settings)
                window.updateFromState()

                // Accounts browser shows the closing date column.
                val accModel = checkNotNull(window.accountsBrowser.tableView.model())
                accModel.columnCount() shouldBe 3
                accModel.headerData(1, io.qt.core.Qt.Orientation.Horizontal).toString() shouldBe Strings.ACCOUNT_CLOSED_ON
                val oldRow = (0 until accModel.rowCount()).first { accModel.data(accModel.index(it, 0)).toString() == "Старый счёт" }
                accModel.data(accModel.index(oldRow, 1)).toString() shouldBe Formatter.date(lastMonthEnd)

                // Default CURRENT_MONTH period: oldAcc (closed lastMonthEnd) is hidden; activeAcc + partialAcc are shown.
                val saldoModel = checkNotNull(window.saldoPanel.tableView.model())
                saldoModel.rowCount() shouldBe 3 // 2 visible accounts + ИТОГО
                val shownNames = (0 until 2).map { saldoModel.data(saldoModel.index(it, 0)).toString() }
                shownNames.contains("Старый счёт") shouldBe false
                shownNames.contains("Закрыт в этом месяце") shouldBe true
                saldoModel.data(saldoModel.index(2, 4)).toString() shouldContain "700"

                // Switching journal filter to past month (when oldAcc was active) reveals oldAcc in Остатки.
                val pastMonth = LocalDate.of(2025, 1, 1)
                ctrl.applyFilter(JournalFilter(listOf(DateCondition(listOf(DateInterval.month(pastMonth.year, pastMonth.monthValue))))))
                window.saldoPanel.refreshData()
                saldoModel.rowCount() shouldBe 4 // all 3 accounts + ИТОГО
                val pastShownNames = (0 until 3).map { saldoModel.data(saldoModel.index(it, 0)).toString() }
                pastShownNames.contains("Старый счёт") shouldBe true
                saldoModel.data(saldoModel.index(3, 4)).toString() shouldContain "1"

                // Clearing closing date brings oldAcc back under CURRENT_MONTH too.
                ctrl.applyFilter(JournalFilter.CURRENT_MONTH)
                ctrl.setAccountClosingDate(oldAcc, null)
                window.saldoPanel.refreshData()
                saldoModel.rowCount() shouldBe 4

                // Re-set closing date and verify persistence after reopening database.
                ctrl.setAccountClosingDate(oldAcc, lastMonthEnd)
                ctrl.closeDatabase()

                val ctrl2 = AppController(settings)
                ctrl2.openDatabase(file)
                try {
                    val reopenedDs = (ctrl2.state.value as AppState.Ready).dataset
                    reopenedDs.account(oldAcc)?.closedOn shouldBe lastMonthEnd
                    reopenedDs.account(partialAcc)?.closedOn shouldBe thisMonthFirst
                } finally {
                    ctrl2.closeDatabase()
                }
            } finally {
                ctrl.closeDatabase()
            }
        }

    @Test
    fun `account edit dialog toggles closing date cleanly`() {
        val d = LocalDate.of(2026, 11, 15)
        val dialog = AccountEditDialog(null, "Карта", d, isNew = false)
        dialog.nameValue() shouldBe "Карта"
        dialog.closedCheck.isChecked shouldBe true
        dialog.closedDateEdit.isEnabled shouldBe true
        dialog.closedOnValue() shouldBe d

        dialog.closedCheck.setChecked(false)
        QApplication.processEvents()
        dialog.closedDateEdit.isEnabled shouldBe false
        dialog.closedOnValue() shouldBe null

        dialog.closedCheck.setChecked(true)
        dialog.closedDateEdit.setDate(QDate(2026, 12, 1))
        QApplication.processEvents()
        dialog.closedDateEdit.isEnabled shouldBe true
        dialog.closedOnValue() shouldBe LocalDate.of(2026, 12, 1)
    }
}
