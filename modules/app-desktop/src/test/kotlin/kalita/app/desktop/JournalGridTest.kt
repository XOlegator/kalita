// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.qt.core.QItemSelectionModel
import io.qt.core.QSettings
import io.qt.widgets.QApplication
import kalita.core.JournalColumn
import kalita.core.JournalFilter
import kalita.storage.mdb.createDemoFixture
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * Offscreen Qt UI tests for [JournalGrid]'s pinned-column resizing.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JournalGridTest {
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
            grid.selectedLabel.text() shouldContain "Выделено: 2"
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
}
