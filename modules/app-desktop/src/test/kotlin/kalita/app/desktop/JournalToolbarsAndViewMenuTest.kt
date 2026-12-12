// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.qt.core.QSettings
import io.qt.core.Qt
import io.qt.gui.QColor
import io.qt.gui.QPalette
import io.qt.widgets.QApplication
import io.qt.widgets.QToolButton
import kalita.core.JournalFilter
import kalita.core.JournalFilterJson
import kalita.core.TextCondition
import kalita.core.TextField
import kalita.presentation.Strings
import kalita.storage.mdb.createDemoFixture
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * Offscreen Qt tests for the 5 movable journal toolbars, icon-only operations toolbar,
 * and the updated «Вид» menu (Penpot «Desktop · Вкладка «Доходы/Расходы» · 01/02»).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JournalToolbarsAndViewMenuTest {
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
        QApplication.setApplicationName("kalita-test-toolbars-${System.nanoTime()}")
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
    fun `ops toolbar exposes 6 icon-only actions and all 5 toolbars are movable`(
        @TempDir tempDir: Path,
    ) = withIsolatedQSettings {
        val file = createDemoFixture(tempDir.resolve("Data.mdb").toFile(), operationCount = 2)
        val settings = AppSettings(tempDir.resolve("config"))
        val controller = AppController(settings)
        controller.openDatabase(file)
        try {
            val grid = JournalGrid(controller, settings)
            grid.opsToolbar.toolButtonStyle() shouldBe Qt.ToolButtonStyle.ToolButtonIconOnly
            val opsActions = grid.opsToolbar.actions()
            opsActions shouldHaveSize 6
            opsActions.forEach { action ->
                checkNotNull(action).icon().isNull.shouldBeFalse()
            }
            opsActions.last()?.isCheckable?.shouldBeTrue()

            val allToolbars =
                listOf(
                    grid.opsToolbar,
                    grid.currencyToolbar,
                    grid.searchToolbar,
                    grid.quickFiltersToolbar,
                    grid.viewToolbar,
                )
            allToolbars.forEach { tb ->
                tb.isMovable.shouldBeTrue()
                tb.isFloatable.shouldBeFalse()
            }
            grid.viewToolbar
                .toggleViewAction()
                ?.isEnabled
                ?.shouldBeFalse()
            (grid.minimumSizeHint().width() < 700).shouldBeTrue()

            val addBtn = grid.opsToolbar.widgetForAction(opsActions.first()) as QToolButton
            addBtn.autoRaise().shouldBeFalse()
            addBtn.palette().color(QPalette.ColorRole.Button) shouldBe QColor(accentBorderColor())
            addBtn.palette().color(QPalette.ColorRole.ButtonText) shouldBe QColor(accentButtonTextColor())
            addBtn.palette().color(QPalette.ColorRole.Highlight) shouldBe QColor(accentBorderColor())
            addBtn.palette().color(QPalette.ColorRole.Accent) shouldBe QColor(accentBorderColor())
            opsActions.drop(1).forEach { action ->
                (grid.opsToolbar.widgetForAction(action) as QToolButton).autoRaise().shouldBeTrue()
            }
            val iconImage = checkNotNull(opsActions.first()).icon().pixmap(32, 32).toImage()
            val expectedIconColor = QColor(accentButtonTextColor())
            (0 until iconImage.height())
                .any { y -> (0 until iconImage.width()).any { x -> iconImage.pixelColor(x, y) == expectedIconColor } }
                .shouldBeTrue()
        } finally {
            controller.closeDatabase()
        }
    }

    @Test
    fun `View menu hides toolbars including Quick Filters and moves Column Visibility under View`(
        @TempDir tempDir: Path,
    ) = withIsolatedQSettings {
        val file = createDemoFixture(tempDir.resolve("Data.mdb").toFile(), operationCount = 2)
        val settings = AppSettings(tempDir.resolve("config"))
        val json = JournalFilterJson.encodeToString(JournalFilter(listOf(TextCondition(TextField.Comment, "кофе"))))
        settings.addOrReplaceSavedFilter(SavedFilter("Кофе", json, quickFilter = true))

        val controller = AppController(settings)
        controller.openDatabase(file)
        try {
            val window = MainWindow(controller, settings)
            window.resize(1400, 800)
            window.show()
            QApplication.processEvents()

            val grid = window.journalGrid
            grid.quickFiltersToolbar.isHidden.shouldBeFalse()
            grid.currencyToolbar.isHidden.shouldBeFalse()

            val menuActions = grid.viewMenu.actions().filterNotNull()
            menuActions.any { it.text() == Strings.TOOLBARS_SECTION && !it.isEnabled }.shouldBeTrue()
            menuActions.any { it.text() == Strings.COLUMN_VISIBILITY }.shouldBeTrue()
            val lockedView = menuActions.first { it.text() == Strings.TOOLBAR_VIEW_LOCKED }
            lockedView.isChecked.shouldBeTrue()
            lockedView.isEnabled.shouldBeFalse()

            menuActions.first { it.text() == Strings.TOOLBAR_CURRENCY }.setChecked(false)
            menuActions.first { it.text() == Strings.TOOLBAR_QUICK_FILTERS }.setChecked(false)
            QApplication.processEvents()
            grid.currencyToolbar.isHidden.shouldBeTrue()
            grid.quickFiltersToolbar.isHidden.shouldBeTrue()
            grid.viewToolbar.isHidden.shouldBeFalse()

            window.close()
            val reopened = MainWindow(controller, settings)
            reopened.journalGrid.currencyToolbar.isHidden
                .shouldBeTrue()
            reopened.journalGrid.quickFiltersToolbarEnabled.shouldBeFalse()
            reopened.journalGrid.quickFiltersToolbar.isHidden
                .shouldBeTrue()
            reopened.journalGrid.viewToolbar.isHidden
                .shouldBeFalse()
            reopened.close()
        } finally {
            controller.closeDatabase()
        }
    }

    @Test
    fun `dragging a toolbar onto a second row persists and restores multi-row geometry`(
        @TempDir tempDir: Path,
    ) = withIsolatedQSettings {
        val file = createDemoFixture(tempDir.resolve("Data.mdb").toFile(), operationCount = 2)
        val settings = AppSettings(tempDir.resolve("config"))
        val controller = AppController(settings)
        controller.openDatabase(file)
        try {
            val grid1 = JournalGrid(controller, settings)
            grid1.resize(1200, 600)
            grid1.toolbarHost.insertToolBarBreak(grid1.searchToolbar)
            grid1.show()
            QApplication.processEvents()

            val row1Y = grid1.opsToolbar.y()
            val row2Y = grid1.searchToolbar.y()
            row2Y shouldBeGreaterThan row1Y
            row1Y shouldBeLessThan row2Y
            grid1.persistState()
            grid1.hide()

            val grid2 = JournalGrid(controller, settings)
            grid2.resize(1200, 600)
            grid2.show()
            QApplication.processEvents()
            grid2.searchToolbar.y() shouldBeGreaterThan grid2.opsToolbar.y()
            grid2.hide()
        } finally {
            controller.closeDatabase()
        }
    }
}
