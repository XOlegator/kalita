// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.gui.QKeySequence
import io.qt.widgets.QApplication
import io.qt.widgets.QMenu
import io.qt.widgets.QMenuBar
import io.qt.widgets.QMessageBox
import kalita.presentation.Strings
import java.io.File

internal fun setupMainWindowMenuBar(
    window: MainWindow,
    controller: AppController,
    settings: AppSettings,
) {
    val bar = window.menuBar() ?: return
    buildFileMenu(bar, window, settings)
    buildDictionariesAndJournalMenus(bar, window, controller)
    buildFilterMenu(bar, window)
    buildViewMenu(bar, window)
    buildAgentsAndHelpMenus(bar, window, controller)
    bar.addMenu(window.pluginsMenu)
    rebuildMainWindowPluginsMenu(window, controller)
    val helpMenu = bar.addMenu("&Справка")
    helpMenu?.addAction("О &программе")?.triggered?.connect(QMetaObject.Slot0 { showAboutDialog(window) })
}

private fun buildFileMenu(
    bar: QMenuBar,
    window: MainWindow,
    settings: AppSettings,
) {
    val fileMenu = bar.addMenu("&Файл") ?: return
    fileMenu.addAction("&Открыть…")?.also {
        it.setShortcut(QKeySequence(QKeySequence.StandardKey.Open))
        it.triggered.connect(QMetaObject.Slot0 { promptWindowLocalOpen(window, settings) })
    }
    fileMenu.addMenu(window.recentMenu)
    rebuildMainWindowRecentMenu(window, settings)
    fileMenu.addSeparator()
    fileMenu.addAction("О&бновить")?.also {
        it.setShortcut(QKeySequence("F5"))
        it.triggered.connect(
            QMetaObject.Slot0 {
                window.controllerRef.refresh()
                window.updateFromState()
            },
        )
    }
    fileMenu.addSeparator()
    fileMenu.addAction("Переместить базу в Nextcloud…")?.triggered?.connect(
        QMetaObject.Slot0 { connectWindowNextcloud(window, window.controllerRef, moveExisting = true) },
    )
    fileMenu.addAction("Открыть базу из Nextcloud…")?.triggered?.connect(
        QMetaObject.Slot0 { connectWindowNextcloud(window, window.controllerRef, moveExisting = false) },
    )
    fileMenu.addSeparator()
    fileMenu.addAction("&Закрыть базу")?.also {
        it.setShortcut(QKeySequence("Ctrl+W"))
        it.triggered.connect(
            QMetaObject.Slot0 {
                window.controllerRef.closeDatabase()
                while (window.centralTabs.count() > 0) window.centralTabs.removeTab(0)
                window.updateFromState()
            },
        )
    }
    fileMenu.addSeparator()
    fileMenu.addAction("&Выход")?.also {
        it.setShortcut(QKeySequence(QKeySequence.StandardKey.Quit))
        it.triggered.connect(QMetaObject.Slot0 { QApplication.quit() })
    }
}

private fun buildDictionariesAndJournalMenus(
    bar: QMenuBar,
    window: MainWindow,
    controller: AppController,
) {
    val dictMenu = bar.addMenu("&Справочники")
    dictMenu?.addAction(Strings.ACCOUNTS_TITLE)?.triggered?.connect(
        QMetaObject.Slot0 { window.openTab(window.accountsBrowser, Strings.ACCOUNTS_TITLE) },
    )
    dictMenu?.addAction(Strings.COUNTERPARTIES_TITLE)?.triggered?.connect(
        QMetaObject.Slot0 { window.openTab(window.counterpartiesBrowser, Strings.COUNTERPARTIES_TITLE) },
    )
    dictMenu?.addAction(Strings.BUDGET_ITEMS_TITLE)?.triggered?.connect(
        QMetaObject.Slot0 { window.openTab(window.budgetTreeBrowser, Strings.BUDGET_ITEMS_TITLE) },
    )
    dictMenu?.addAction(Strings.CURRENCIES_TITLE)?.triggered?.connect(
        QMetaObject.Slot0 { window.openTab(window.currenciesBrowser, Strings.CURRENCIES_TITLE) },
    )
    dictMenu?.addSeparator()
    dictMenu?.addAction(Strings.RATES_TITLE)?.triggered?.connect(
        QMetaObject.Slot0 { window.openTab(window.rateBrowser, Strings.RATES_TITLE) },
    )
    dictMenu?.addAction(Strings.RATES_FROM_INTERNET)?.triggered?.connect(
        QMetaObject.Slot0 { loadWindowRatesFromInternet(window, controller) },
    )

    val journalMenu = bar.addMenu("&Журналы") ?: return
    journalMenu.addAction(Strings.JOURNAL_MENU)?.triggered?.connect(
        QMetaObject.Slot0 { window.openTab(window.journalGrid, Strings.JOURNAL_MENU) },
    )
    journalMenu.addSeparator()
    journalMenu.addAction(Strings.HISTORY_TITLE)?.triggered?.connect(
        QMetaObject.Slot0 { window.openTab(window.historyPanel, Strings.HISTORY_TITLE) },
    )
    journalMenu.addSeparator()
    addDuplicatesDialogAction(journalMenu, Strings.DUPLICATES_SETTINGS_MENU, controller) {
        DuplicateSettingsDialog(controller, window).exec()
    }
    addDuplicatesDialogAction(journalMenu, Strings.DUPLICATES_SCAN_MENU, controller) {
        DuplicateScanDialog(controller, window).exec()
    }
}

private fun addDuplicatesDialogAction(
    menu: QMenu,
    label: String,
    controller: AppController,
    onReady: () -> Unit,
) {
    menu.addAction(label)?.triggered?.connect(
        QMetaObject.Slot0 {
            if (controller.state.value is AppState.Ready) {
                onReady()
            } else {
                QMessageBox.information(menu, Strings.DUPLICATES_TITLE, "Сначала откройте базу.")
            }
        },
    )
}

private fun buildFilterMenu(
    bar: QMenuBar,
    window: MainWindow,
) {
    val filterMenu = bar.addMenu("&Фильтр")
    val toggleFilterAction =
        filterMenu?.addAction(Strings.FILTER_PANEL_VISIBLE)?.also { action ->
            action.setCheckable(true)
            action.setChecked(true)
            action.setShortcut(QKeySequence("Ctrl+Shift+F"))
            action.toggled.connect(
                QMetaObject.Slot1<Boolean> { visible -> window.dockWidgets[Strings.FILTER_TITLE]?.setVisible(visible) },
            )
        }
    filterMenu?.aboutToShow?.connect(
        QMetaObject.Slot0 {
            val dock = window.dockWidgets[Strings.FILTER_TITLE]
            if (dock != null && toggleFilterAction != null) {
                toggleFilterAction.blockSignals(true)
                toggleFilterAction.setChecked(dock.isVisible)
                toggleFilterAction.blockSignals(false)
            }
        },
    )
    filterMenu?.addSeparator()
    filterMenu?.addAction(Strings.APPLY)?.triggered?.connect(
        QMetaObject.Slot0 { window.filterPanel.applyFilterPanel() },
    )
    filterMenu?.addAction(Strings.CLEAR_FILTER)?.also {
        it.setShortcut(QKeySequence("F8"))
        it.triggered.connect(QMetaObject.Slot0 { window.filterPanel.clearFilterPanel() })
    }
    filterMenu?.addSeparator()
    filterMenu?.addAction(Strings.SAVE_FILTER)?.triggered?.connect(
        QMetaObject.Slot0 { window.filterPanel.saveCurrentFilter() },
    )
    filterMenu?.addAction(Strings.LOAD_FILTER)?.triggered?.connect(
        QMetaObject.Slot0 { window.filterPanel.showLoadFilterDialog() },
    )
    filterMenu?.addSeparator()
    filterMenu?.addAction(Strings.TO_QUICK_FILTER)?.also {
        it.setShortcut(QKeySequence("Ctrl+Q"))
        it.triggered.connect(QMetaObject.Slot0 { window.filterPanel.promoteCurrentFieldToQuickFilter() })
    }
}

private fun buildViewMenu(
    bar: QMenuBar,
    window: MainWindow,
) {
    val viewMenu = bar.addMenu("&Вид") ?: return
    viewMenu.addAction(Strings.PANEL_VISIBILITY)?.triggered?.connect(
        QMetaObject.Slot0 { showWindowPanelVisibilityDialog(window) },
    )
    val toggleInfoAction =
        viewMenu.addAction(Strings.INFORMATION_PANEL_VISIBLE)?.also { action ->
            action.setCheckable(true)
            action.setChecked(true)
            action.toggled.connect(
                QMetaObject.Slot1<Boolean> { visible ->
                    val dock = window.dockWidgets[Strings.INFORMATION_TITLE] ?: return@Slot1
                    dock.setVisible(visible)
                    if (visible) dock.raise()
                },
            )
        }
    viewMenu.aboutToShow.connect(
        QMetaObject.Slot0 {
            toggleInfoAction?.let {
                it.blockSignals(true)
                it.setChecked(window.dockWidgets[Strings.INFORMATION_TITLE]?.let { d -> !d.isHidden } ?: false)
                it.blockSignals(false)
            }
        },
    )
    viewMenu.addAction(Strings.COLUMN_VISIBILITY)?.also {
        it.setShortcut(QKeySequence("Ctrl+D"))
        it.triggered.connect(QMetaObject.Slot0 { window.journalGrid.columns.showColumnVisibilityDialog() })
    }
    viewMenu.addSeparator()
    viewMenu.addAction(Strings.SAVE_VIEW)?.also {
        it.setShortcut(QKeySequence("Alt+S"))
        it.triggered.connect(QMetaObject.Slot0 { window.journalGrid.saveNamedView() })
    }
    viewMenu.addAction(Strings.LOAD_VIEW)?.also {
        it.setShortcut(QKeySequence("Alt+L"))
        it.triggered.connect(QMetaObject.Slot0 { window.journalGrid.showLoadViewDialog() })
    }
}

private fun buildAgentsAndHelpMenus(
    bar: QMenuBar,
    window: MainWindow,
    controller: AppController,
) {
    val agentsMenu = bar.addMenu(Strings.AGENTS_MENU) ?: return
    agentsMenu.addAction(Strings.AGENT_CONNECTIONS)?.triggered?.connect(
        QMetaObject.Slot0 {
            val store = controller.agentConnectionsStore()
            if (store == null) {
                QMessageBox.information(window, Strings.AGENT_CONNECTIONS_TITLE, "Сначала откройте базу.")
            } else {
                AgentConnectionsDialog(window, store).exec()
            }
        },
    )
    agentsMenu.addAction(Strings.RECEIPTS_MENU_ITEM)?.triggered?.connect(
        QMetaObject.Slot0 { window.showNextAgentReceipt(includeSnoozed = true) },
    )
    agentsMenu.addAction(Strings.INBOX_MENU_ITEM)?.triggered?.connect(
        QMetaObject.Slot0 {
            if (controller.state.value !is AppState.Ready) {
                QMessageBox.information(window, "Входящие", "Сначала откройте базу.")
            } else {
                InboxDialog(window, controller, onChanged = window::updateFromState).exec()
                window.updateFromState()
            }
        },
    )
    agentsMenu.addAction(Strings.RECEIPT_CATEGORIES)?.triggered?.connect(
        QMetaObject.Slot0 { ReceiptCategorizationDialog.edit(window, controller) },
    )
}

internal fun rebuildMainWindowRecentMenu(
    window: MainWindow,
    settings: AppSettings,
) {
    val recentMenu = window.recentMenu
    recentMenu.clear()
    val recent = settings.recentDatabases
    recentMenu.setEnabled(recent.isNotEmpty())
    for (path in recent) {
        recentMenu.addAction(File(path).name)?.let { action ->
            action.setToolTip(path)
            val filePath = path
            action.triggered.connect(QMetaObject.Slot0 { window.openFile(File(filePath)) })
        }
    }
}

private fun showAboutDialog(window: MainWindow) {
    val version = window.javaClass.`package`?.implementationVersion ?: "dev"
    val body =
        """
        Kalita — программа учёта доходов и расходов.

        Версия: $version
        Автор: Oleg Ekhlakov <o.ekhlakov@protonmail.com>

        Совместима с X-Cash 2.1 (Data.mdb).
        Лицензия: GPL-3.0-only
        """.trimIndent()
    QMessageBox.about(window, "О программе Kalita", body)
}
