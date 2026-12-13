// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.qt.core.QItemSelectionModel
import io.qt.core.QSettings
import io.qt.widgets.QApplication
import kalita.core.JournalColumn
import kalita.core.JournalFilter
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.core.SortKey
import kalita.i18n.I18n
import kalita.storage.api.SubmitResult
import kalita.storage.mdb.createDemoFixture
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Path
import java.time.LocalDate
import kotlin.math.abs

/**
 * Offscreen Qt UI tests for [JournalGrid]'s pinned-column resizing.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JournalGridTest {
    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @BeforeEach
    fun forceEnglish() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun resetLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    private inline fun withIsolatedQSettings(block: () -> Unit) {
        val prevOrg = QApplication.organizationName()
        val prevApp = QApplication.applicationName()
        QApplication.setOrganizationName("kalita-test")
        QApplication.setApplicationName("kalita-test-journal-${System.nanoTime()}")
        QSettings().apply {
            clear()
            sync()
        }
        try {
            block()
        } finally {
            QSettings().apply {
                clear()
                sync()
            }
            QApplication.setOrganizationName(prevOrg)
            QApplication.setApplicationName(prevApp)
        }
    }

    @Test
    fun `resizing a pinned Date column updates both views, frozen geometry, and next column position`(
        @TempDir dir: Path,
    ) = withIsolatedQSettings {
        val file = createDemoFixture(dir.resolve("Data.mdb").toFile(), operationCount = 3)
        val settings = AppSettings(dir.resolve("config"))
        val ctrl = AppController(settings)
        ctrl.openDatabase(file)
        try {
            val grid = JournalGrid(ctrl, settings)
            grid.resize(900, 400)
            grid.show()
            grid.refreshData()
            grid.columns.togglePin(JournalColumn.Date)
            QApplication.processEvents()

            val frozenHeader = checkNotNull(grid.frozenView.horizontalHeader())
            val mainHeader = checkNotNull(grid.tableView.horizontalHeader())

            // Shrinking the pinned column via the frozen header (where mouse drags land)
            // must shrink the main view's backing column and the frozen overlay together,
            // so the second column slides right up against it without a gap or duplicate.
            frozenHeader.resizeSection(0, 65)
            QApplication.processEvents()

            grid.frozenView.columnWidth(0) shouldBe 65
            grid.tableView.columnWidth(0) shouldBe 65
            grid.frozenView.width() shouldBe 65
            grid.tableView.columnViewportPosition(1) shouldBe 65

            // Growing or resizing via the main header stays synchronized in reverse too.
            mainHeader.resizeSection(0, 145)
            QApplication.processEvents()

            grid.frozenView.columnWidth(0) shouldBe 145
            grid.tableView.columnWidth(0) shouldBe 145
            grid.frozenView.width() shouldBe 145
            grid.tableView.columnViewportPosition(1) shouldBe 145

            grid.hide()
        } finally {
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `selecting multiple rows shows their sum in the journal footer and clears when deselected`(
        @TempDir dir: Path,
    ) = withIsolatedQSettings {
        val file = createDemoFixture(dir.resolve("Data.mdb").toFile(), operationCount = 3)
        val settings = AppSettings(dir.resolve("config"))
        val ctrl = AppController(settings)
        ctrl.openDatabase(file)
        try {
            val grid = JournalGrid(ctrl, settings)
            grid.resize(900, 400)
            grid.show()
            grid.refreshData()
            ctrl.applyFilter(JournalFilter.NONE)
            grid.refreshData()
            grid.selectedLabel.isVisible shouldBe false
            grid.selectedLabel.text() shouldBe ""

            val model = checkNotNull(grid.tableView.model())
            model.rowCount() shouldBe 3
            val selection = checkNotNull(grid.tableView.selectionModel())
            val flags =
                QItemSelectionModel.SelectionFlag.Select.value() or QItemSelectionModel.SelectionFlag.Rows.value()
            selection.select(model.index(0, 0), QItemSelectionModel.SelectionFlags(flags))
            selection.select(model.index(2, 0), QItemSelectionModel.SelectionFlags(flags))
            QApplication.processEvents()

            grid.selectedLabel.isVisible shouldBe true
            grid.selectedLabel.text() shouldContain "Selected: 2"
            val r0 =
                ctrl.journal.state.value.rows[0]
                    .values.signedAmount!!
            val r2 =
                ctrl.journal.state.value.rows[2]
                    .values.signedAmount!!
            val expected = kalita.presentation.Formatter.amount(r0 + r2)
            grid.selectedLabel.text() shouldContain expected

            selection.clearSelection()
            QApplication.processEvents()
            grid.selectedLabel.isVisible shouldBe false
            grid.selectedLabel.text() shouldBe ""
            grid.hide()
        } finally {
            ctrl.closeDatabase()
        }
    }

    private fun seedExpenseJournal(
        ctrl: AppController,
        baseDate: LocalDate,
        count: Int,
    ) {
        ctrl.addCurrency("RUB", "RUB")
        ctrl.addAccount("Наличные")
        ctrl.addBudgetItem(null, "Расход")
        for (dayOffset in 0 until count) {
            addExpense(ctrl, baseDate.plusDays(dayOffset.toLong()), "${10 + dayOffset}.00", "op-$dayOffset")
        }
    }

    private fun addExpense(
        ctrl: AppController,
        date: LocalDate,
        amount: String,
        comment: String,
    ): Long {
        val ds = (ctrl.state.value as AppState.Ready).dataset
        val result =
            ctrl.addOperation(
                OperationDraft(
                    date = date,
                    amount = BigDecimal(amount),
                    currencyId = ds.currencies.first().id,
                    budgetItemId = ds.budgetItems.first { !it.deleted }.id,
                    typeId = ds.operationTypes.first { it.kind == OperationKind.Expense }.id,
                    comment = comment,
                    counterpartyId = null,
                    accountFrom = ds.accounts.first().id,
                    accountTo = null,
                ),
            ) as SubmitResult.Applied
        return result.tempKeys.values.single()
    }

    @Test
    fun `refreshData with selectOperationId selects the row and centers it vertically`(
        @TempDir dir: Path,
    ) = withIsolatedQSettings {
        val file = createDemoFixture(dir.resolve("Data.mdb").toFile(), operationCount = 0)
        val settings = AppSettings(dir.resolve("config"))
        val ctrl = AppController(settings)
        ctrl.openDatabase(file)
        try {
            val baseDate = LocalDate.of(2026, 1, 1)
            seedExpenseJournal(ctrl, baseDate, count = 60)

            val grid = JournalGrid(ctrl, settings)
            var notifiedRowId: Long? = null
            grid.onSelectionChanged = { row -> notifiedRowId = row?.operation?.id }
            grid.resize(900, 300)
            grid.show()
            ctrl.applyFilter(JournalFilter.NONE)
            ctrl.journal.setSort(listOf(SortKey(JournalColumn.Date)))
            grid.columns.togglePin(JournalColumn.Date)
            grid.refreshData()
            QApplication.processEvents()

            val middleId = addExpense(ctrl, baseDate.plusDays(30), "999.00", "middle-added")
            grid.columns.hideColumn(JournalColumn.Date)
            QApplication.processEvents()
            val hBar = checkNotNull(grid.tableView.horizontalScrollBar())
            hBar.setValue(1)
            val savedHScroll = hBar.value()

            grid.refreshData(selectOperationId = middleId)
            QApplication.processEvents()

            val middleRow =
                ctrl.journal.state.value.rows
                    .indexOfFirst { it.operation.id == middleId }
            (middleRow in 25..35) shouldBe true
            grid.tableView
                .selectionModel()
                ?.selectedRows()
                ?.map { it.row() } shouldBe listOf(middleRow)
            grid.tableView.currentIndex().row() shouldBe middleRow
            notifiedRowId shouldBe middleId
            hBar.value() shouldBe savedHScroll

            val viewport = checkNotNull(grid.tableView.viewport())
            val middleRect = grid.tableView.visualRect(grid.tableModel.index(middleRow, 1))
            abs(middleRect.center().y() - viewport.height() / 2) shouldBeLessThanOrEqual middleRect.height()
            grid.frozenView.verticalScrollBar()?.value() shouldBe grid.tableView.verticalScrollBar()?.value()

            grid.hide()
        } finally {
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `refreshData with selectOperationId shows a tail row and ignores filtered-out ids`(
        @TempDir dir: Path,
    ) = withIsolatedQSettings {
        val file = createDemoFixture(dir.resolve("Data.mdb").toFile(), operationCount = 0)
        val settings = AppSettings(dir.resolve("config"))
        val ctrl = AppController(settings)
        ctrl.openDatabase(file)
        try {
            val baseDate = LocalDate.of(2026, 1, 1)
            seedExpenseJournal(ctrl, baseDate, count = 60)

            val grid = JournalGrid(ctrl, settings)
            var notifiedRowId: Long? = null
            grid.onSelectionChanged = { row -> notifiedRowId = row?.operation?.id }
            grid.resize(900, 300)
            grid.show()
            ctrl.applyFilter(JournalFilter.NONE)
            ctrl.journal.setSort(emptyList())

            val lastId = addExpense(ctrl, baseDate.plusDays(1), "555.00", "tail-added")
            grid.refreshData(selectOperationId = lastId)
            QApplication.processEvents()

            val lastRow = ctrl.journal.state.value.rows.lastIndex
            ctrl.journal.state.value.rows[lastRow]
                .operation.id shouldBe lastId
            grid.tableView
                .selectionModel()
                ?.selectedRows()
                ?.map { it.row() } shouldBe listOf(lastRow)
            notifiedRowId shouldBe lastId

            val viewport = checkNotNull(grid.tableView.viewport())
            val lastRect = grid.tableView.visualRect(grid.tableModel.index(lastRow, 0))
            lastRect.top() shouldBeGreaterThanOrEqual 0
            lastRect.bottom() shouldBeLessThanOrEqual viewport.height()

            grid.refreshData(selectOperationId = -9999L)
            QApplication.processEvents()
            grid.tableView
                .selectionModel()
                ?.selectedRows()
                .orEmpty()
                .shouldBeEmpty()
            notifiedRowId shouldBe null

            grid.hide()
        } finally {
            ctrl.closeDatabase()
        }
    }
}
