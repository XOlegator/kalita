// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.qt.core.QSettings
import io.qt.core.Qt
import io.qt.widgets.QApplication
import kalita.core.JournalColumn
import kalita.core.JournalFilter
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
 * Offscreen Qt UI tests for [InformationPanel] width stability and its «Вид» menu toggle.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InformationPanelTest {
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
        QApplication.setApplicationName("kalita-test-info-${System.nanoTime()}")
        QSettings().apply { clear(); sync() }
        try {
            block()
        } finally {
            QSettings().apply { clear(); sync() }
            QApplication.setOrganizationName(prevOrg)
            QApplication.setApplicationName(prevApp)
        }
    }

    private fun openWindowWithOperations(dir: Path): Pair<AppController, MainWindow> {
        val file = createDemoFixture(dir.resolve("Data.mdb").toFile(), operationCount = 0)
        val settings = AppSettings(dir.resolve("config"))
        val ctrl = AppController(settings)
        ctrl.openDatabase(file)
        ctrl.addCurrency("RUB", "RUB")
        ctrl.addBudgetItem(null, "Расход")
        val ds = (ctrl.state.value as AppState.Ready).dataset
        val cur = ds.currencies.first().id
        val acc = ds.accounts.first().id
        val cat = ds.budgetItems.first().id
        val expense = ds.operationTypes.first { it.kind == OperationKind.Expense }.id
        ctrl.addOperation(
            OperationDraft(
                date = LocalDate.of(2026, 1, 5),
                amount = BigDecimal("100.00"),
                currencyId = cur,
                budgetItemId = cat,
                typeId = expense,
                comment = "Коротко",
                counterpartyId = null,
                accountFrom = acc,
                accountTo = null,
            ),
        )
        ctrl.addOperation(
            OperationDraft(
                date = LocalDate.of(2026, 1, 6),
                amount = BigDecimal("250.00"),
                currencyId = cur,
                budgetItemId = cat,
                typeId = expense,
                comment = "Очень длинный комментарий про покупку продуктов и товаров для дома ".repeat(5),
                counterpartyId = null,
                accountFrom = acc,
                accountTo = null,
            ),
        )
        ctrl.addOperation(
            OperationDraft(
                date = LocalDate.of(2026, 1, 7),
                amount = BigDecimal("350.00"),
                currencyId = cur,
                budgetItemId = cat,
                typeId = expense,
                comment = "https://example.com/" + "unbreakable_token_".repeat(8),
                counterpartyId = null,
                accountFrom = acc,
                accountTo = null,
            ),
        )
        ctrl.applyFilter(JournalFilter.NONE)

        val window = MainWindow(ctrl, settings)
        window.setAnimated(false)
        window.resize(1600, 800)
        window.updateFromState()
        window.show()
        flushQtEvents()
        return ctrl to window
    }

    private fun flushQtEvents() {
        repeat(4) {
            QApplication.sendPostedEvents()
            QApplication.processEvents()
        }
    }

    @Test
    fun `information dock preserves user-chosen width across short, long, and unbreakable rows`(@TempDir dir: Path) =
        withIsolatedQSettings {
            val (ctrl, window) = openWindowWithOperations(dir)
            try {
                val infoDock = checkNotNull(window.dockWidgets[Strings.INFORMATION_TITLE])
                val saldoDock = checkNotNull(window.dockWidgets[Strings.SALDO_TITLE])
                infoDock.setVisible(true)
                infoDock.raise()
                flushQtEvents()

                withClue("centralTabs minWidth=${window.centralTabs.minimumSizeHint().width()}") {
                    (window.centralTabs.minimumSizeHint().width() < 700) shouldBe true
                }

                // Case 1: tabified with «Остатки» (the default layout). Resize the right dock area
                // via resizeDocks and check that row selection never shifts either dock or table width.
                val filterDock = window.dockWidgets[Strings.FILTER_TITLE]
                val quickDock = window.dockWidgets[Strings.QUICK_FILTER_TITLE]
                val histDock = window.dockWidgets[Strings.HISTORY_TITLE]
                val beforeSnap =
                    "before(info=${infoDock.width()},central=${window.centralTabs.width()}," +
                        "cHint=${window.centralTabs.sizeHint().width()},cMin=${window.centralTabs.minimumSizeHint().width()}," +
                        "filter=${filterDock?.width()},fHint=${filterDock?.sizeHint()?.width()},fMin=${filterDock?.minimumSizeHint()?.width()}," +
                        "qMin=${quickDock?.minimumSizeHint()?.width()},hMin=${histDock?.minimumSizeHint()?.width()})"
                window.resizeDocks(listOf(saldoDock, infoDock), listOf(300, 300), Qt.Orientation.Horizontal)
                flushQtEvents()
                val after1Snap = "after1(info=${infoDock.width()},central=${window.centralTabs.width()},cMin=${window.centralTabs.minimumSizeHint().width()},filter=${filterDock?.width()})"
                val tabifiedDockWidth = infoDock.width()
                val tabifiedCentralWidth = window.centralTabs.width()

                for (rowIdx in 0 until 3) {
                    window.journalGrid.tableView.selectRow(rowIdx)
                    flushQtEvents()
                    val kids = window.journalGrid.children().filterIsInstance<io.qt.widgets.QWidget>()
                        .joinToString { "${it::class.simpleName}(w=${it.width()},min=${it.minimumSizeHint().width()})" }
                    withClue(
                        "Case1 row=$rowIdx $beforeSnap $after1Snap " +
                            "now(window=${window.width()},info=${infoDock.width()},saldo=${saldoDock.width()}," +
                            "central=${window.centralTabs.width()},cMin=${window.centralTabs.minimumSizeHint().width()}," +
                            "filter=${filterDock?.width()},kids=[$kids])",
                    ) {
                        infoDock.width() shouldBe tabifiedDockWidth
                        window.centralTabs.width() shouldBe tabifiedCentralWidth
                    }
                }

                // Case 2: «Информация» alone on the right — user shrinks/widens it explicitly.
                saldoDock.setVisible(false)
                flushQtEvents()
                window.resizeDocks(listOf(infoDock), listOf(280), Qt.Orientation.Horizontal)
                flushQtEvents()
                infoDock.width() shouldBe 280
                val chosenCentralWidth = window.centralTabs.width()

                for (rowIdx in listOf(0, 1, 2, 0)) {
                    window.journalGrid.tableView.selectRow(rowIdx)
                    flushQtEvents()
                    infoDock.width() shouldBe 280
                    window.centralTabs.width() shouldBe chosenCentralWidth
                }

                // Even while displaying the long unbreakable comment, user can shrink the dock narrower
                // and the wrapped label stays inside the dock width instead of forcing it wider.
                window.journalGrid.tableView.selectRow(2)
                flushQtEvents()
                window.resizeDocks(listOf(infoDock), listOf(180), Qt.Orientation.Horizontal)
                flushQtEvents()
                infoDock.width() shouldBe 180
                (window.informationPanel.valueLabels.getValue(JournalColumn.Comment).width() <= infoDock.width()) shouldBe true

                window.journalGrid.tableView.selectRow(1)
                flushQtEvents()
                infoDock.width() shouldBe 180
                (window.informationPanel.valueLabels.getValue(JournalColumn.Comment).width() <= infoDock.width()) shouldBe true

                window.hide()
            } finally {
                ctrl.closeDatabase()
            }
        }

    @Test
    fun `information panel can be toggled from journal View menu and stays synced when dock closes`(@TempDir dir: Path) =
        withIsolatedQSettings {
            val (ctrl, window) = openWindowWithOperations(dir)
            try {
                val infoDock = checkNotNull(window.dockWidgets[Strings.INFORMATION_TITLE])
                val viewMenu = window.journalGrid.viewMenu
                val toggleAction = viewMenu.actions().firstOrNull { it?.text() == Strings.INFORMATION_PANEL_VISIBLE }
                toggleAction shouldNotBe null
                val action = checkNotNull(toggleAction)
                action.isCheckable shouldBe true

                // Sync check state before menu opens.
                viewMenu.aboutToShow.emit()
                action.isChecked shouldBe !infoDock.isHidden

                // Uncheck in journal's View menu -> hides the dock.
                action.setChecked(false)
                QApplication.processEvents()
                infoDock.isHidden shouldBe true

                // Check in journal's View menu -> shows and raises the dock.
                action.setChecked(true)
                QApplication.processEvents()
                infoDock.isHidden shouldBe false

                // Closing the dock directly updates the menu item on next aboutToShow.
                infoDock.close()
                QApplication.processEvents()
                infoDock.isHidden shouldBe true
                viewMenu.aboutToShow.emit()
                action.isChecked shouldBe false

                // Top menu bar «Вид» has the same synchronized toggle.
                val topViewMenu = window.menuBar()?.actions()?.firstNotNullOfOrNull { it?.menu()?.takeIf { m -> m.title().contains("Вид") } }
                val topToggle = checkNotNull(topViewMenu).actions().firstOrNull { it?.text() == Strings.INFORMATION_PANEL_VISIBLE }
                val topAction = checkNotNull(topToggle)
                topViewMenu.aboutToShow.emit()
                topAction.isChecked shouldBe false
                topAction.setChecked(true)
                QApplication.processEvents()
                infoDock.isHidden shouldBe false

                // Open journal View menu (aboutToShow syncs check state), then uncheck -> hides & persists.
                viewMenu.aboutToShow.emit()
                action.isChecked shouldBe true
                action.setChecked(false)
                QApplication.processEvents()
                infoDock.isHidden shouldBe true
                window.close()
                QApplication.processEvents()

                val reopened = MainWindow(ctrl, AppSettings(dir.resolve("config")))
                reopened.setAnimated(false)
                reopened.resize(1600, 800)
                reopened.updateFromState()
                reopened.show()
                flushQtEvents()
                val reopenedDock = checkNotNull(reopened.dockWidgets[Strings.INFORMATION_TITLE])
                reopenedDock.isHidden shouldBe true
                reopened.journalGrid.viewMenu.aboutToShow.emit()
                val reopenedAction = checkNotNull(
                    reopened.journalGrid.viewMenu.actions().firstOrNull { it?.text() == Strings.INFORMATION_PANEL_VISIBLE },
                )
                reopenedAction.isChecked shouldBe false
                reopened.hide()
                // Reopen database for finally cleanup since window.close() closed it.
                ctrl.openDatabase(dir.resolve("Data.mdb").toFile())
            } finally {
                ctrl.closeDatabase()
            }
        }

    @Test
    fun `information panel displays row details and falls back to em-dash when cleared`(@TempDir dir: Path) =
        withIsolatedQSettings {
            val (ctrl, window) = openWindowWithOperations(dir)
            try {
                window.journalGrid.tableView.selectRow(0)
                QApplication.processEvents()
                window.informationPanel.valueLabels.getValue(JournalColumn.Comment).text() shouldBe "Коротко"

                window.journalGrid.refreshData()
                QApplication.processEvents()
                window.informationPanel.valueLabels.getValue(JournalColumn.Comment).text() shouldBe "—"

                window.hide()
            } finally {
                ctrl.closeDatabase()
            }
        }
}
