// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QLocale
import io.qt.core.QMetaObject
import io.qt.gui.QKeySequence
import io.qt.widgets.QApplication
import io.qt.widgets.QMenu
import io.qt.widgets.QMenuBar
import io.qt.widgets.QMessageBox
import kalita.i18n.I18n
import kalita.presentation.AppStrings
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.CompanionStrings
import kalita.presentation.LanguageStrings
import kalita.presentation.OnboardingStrings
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
    buildViewMenu(bar, window, settings)
    buildAgentsAndHelpMenus(bar, window, controller)
    bar.addMenu(window.pluginsMenu)
    rebuildMainWindowPluginsMenu(window, controller)
    val helpMenu = bar.addMenu(AppStrings.MENU_HELP)
    helpMenu?.addAction(AppStrings.MENU_ABOUT)?.triggered?.connect(QMetaObject.Slot0 { showAboutDialog(window) })
}

private fun buildFileMenu(
    bar: QMenuBar,
    window: MainWindow,
    settings: AppSettings,
) {
    val fileMenu = bar.addMenu(AppStrings.MENU_FILE) ?: return
    fileMenu.addAction(OnboardingStrings.MENU_NEW_DATABASE)?.also {
        it.setShortcut(QKeySequence(QKeySequence.StandardKey.New))
        it.triggered.connect(QMetaObject.Slot0 { promptWindowCreateDatabase(window, window.controllerRef, settings) })
    }
    fileMenu.addAction(AppStrings.MENU_OPEN)?.also {
        it.setShortcut(QKeySequence(QKeySequence.StandardKey.Open))
        it.triggered.connect(QMetaObject.Slot0 { promptWindowLocalOpen(window, settings) })
    }
    fileMenu.addMenu(window.recentMenu)
    rebuildMainWindowRecentMenu(window, settings)
    fileMenu.addSeparator()
    fileMenu.addAction(AppStrings.MENU_REFRESH)?.also {
        it.setShortcut(QKeySequence("F5"))
        it.triggered.connect(
            QMetaObject.Slot0 {
                window.controllerRef.refresh()
                window.updateFromState()
            },
        )
    }
    fileMenu.addSeparator()
    fileMenu.addAction(OnboardingStrings.MENU_CREATE_IN_NEXTCLOUD)?.triggered?.connect(
        QMetaObject.Slot0 {
            connectWindowNextcloud(window, window.controllerRef, settings, NextcloudWizardMode.CREATE_NEW)
        },
    )
    fileMenu.addAction(AppStrings.MENU_OPEN_FROM_NEXTCLOUD)?.triggered?.connect(
        QMetaObject.Slot0 {
            connectWindowNextcloud(window, window.controllerRef, settings, NextcloudWizardMode.OPEN_EXISTING)
        },
    )
    fileMenu.addAction(AppStrings.MENU_MOVE_TO_NEXTCLOUD)?.triggered?.connect(
        QMetaObject.Slot0 {
            connectWindowNextcloud(window, window.controllerRef, settings, NextcloudWizardMode.MOVE_EXISTING)
        },
    )
    fileMenu.addSeparator()
    fileMenu.addAction(AppStrings.MENU_CLOSE_DATABASE)?.also {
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
    fileMenu.addAction(AppStrings.MENU_QUIT)?.also {
        it.setShortcut(QKeySequence(QKeySequence.StandardKey.Quit))
        it.triggered.connect(QMetaObject.Slot0 { QApplication.quit() })
    }
}

private fun buildDictionariesAndJournalMenus(
    bar: QMenuBar,
    window: MainWindow,
    controller: AppController,
) {
    val dictMenu = bar.addMenu(AppStrings.MENU_DICTIONARIES)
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

    val journalMenu = bar.addMenu(AppStrings.MENU_JOURNALS) ?: return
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
                QMessageBox.information(menu, Strings.DUPLICATES_TITLE, Strings.RECEIPT_NO_DATABASE)
            }
        },
    )
}

private fun buildFilterMenu(
    bar: QMenuBar,
    window: MainWindow,
) {
    val filterMenu = bar.addMenu(AppStrings.MENU_FILTER)
    val toggleFilterAction =
        filterMenu?.addAction(Strings.FILTER_PANEL_VISIBLE)?.also { action ->
            action.setCheckable(true)
            action.setChecked(true)
            action.setShortcut(QKeySequence("Ctrl+Shift+F"))
            action.toggled.connect(
                QMetaObject.Slot1<Boolean> { visible -> window.dockWidgets[DockId.Filter]?.setVisible(visible) },
            )
        }
    filterMenu?.aboutToShow?.connect(
        QMetaObject.Slot0 {
            val dock = window.dockWidgets[DockId.Filter]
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
}

private fun buildViewMenu(
    bar: QMenuBar,
    window: MainWindow,
    settings: AppSettings,
) {
    val viewMenu = bar.addMenu(AppStrings.MENU_VIEW) ?: return
    viewMenu.addAction(Strings.PANEL_VISIBILITY)?.triggered?.connect(
        QMetaObject.Slot0 { showWindowPanelVisibilityDialog(window) },
    )
    val toggleInfoAction =
        viewMenu.addAction(Strings.INFORMATION_PANEL_VISIBLE)?.also { action ->
            action.setCheckable(true)
            action.setChecked(true)
            action.toggled.connect(
                QMetaObject.Slot1<Boolean> { visible ->
                    val dock = window.dockWidgets[DockId.Information] ?: return@Slot1
                    dock.setVisible(visible)
                    if (visible) dock.raise()
                },
            )
        }
    viewMenu.aboutToShow.connect(
        QMetaObject.Slot0 {
            toggleInfoAction?.let {
                it.blockSignals(true)
                it.setChecked(window.dockWidgets[DockId.Information]?.let { d -> !d.isHidden } ?: false)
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
    viewMenu.addSeparator()
    viewMenu.addAction(LanguageStrings.MENU_LANGUAGE)?.triggered?.connect(
        QMetaObject.Slot0 {
            if (LanguageDialog.pickAndApply(window, settings)) {
                QLocale.setDefault(QLocale(I18n.currentLocale.toLanguageTag()))
                window.relocalizeWindow()
            }
        },
    )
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
                QMessageBox.information(window, Strings.AGENT_CONNECTIONS_TITLE, Strings.RECEIPT_NO_DATABASE)
            } else {
                AgentConnectionsDialog(window, store).exec()
            }
        },
    )
    window.inboxMenuAction =
        agentsMenu.addAction(Strings.INBOX_MENU_ITEM)?.also { action ->
            action.triggered.connect(
                QMetaObject.Slot0 {
                    if (controller.state.value !is AppState.Ready) {
                        QMessageBox.information(window, Strings.INBOX_TITLE, Strings.RECEIPT_NO_DATABASE)
                    } else {
                        InboxDialog(window, controller, onChanged = window::updateFromState).exec()
                        window.updateFromState()
                    }
                },
            )
        }
    window.cloudReceiptsMenuAction =
        agentsMenu.addAction(MaterialIcons.icon("cloud"), CompanionStrings.CLOUD_RECEIPTS_MENU)?.also { action ->
            action.triggered.connect(
                QMetaObject.Slot0 {
                    if (!controller.isNextcloudSession() || controller.state.value !is AppState.Ready) {
                        QMessageBox.information(
                            window,
                            CompanionDesktopStrings.DIALOG_TITLE,
                            CompanionDesktopStrings.BANNER_EMPTY,
                        )
                    } else {
                        CloudReceiptsDialog(window, controller, onChanged = window::updateCloudStatusIndicator).exec()
                        window.updateCloudStatusIndicator()
                    }
                },
            )
        }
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
        recentMenu.addAction(path)?.let { action ->
            action.setToolTip(path)
            val filePath = path
            action.triggered.connect(QMetaObject.Slot0 { window.openFile(File(filePath)) })
        }
    }
}

private fun showAboutDialog(window: MainWindow) {
    val version = window.javaClass.`package`?.implementationVersion ?: "dev"
    val body = AppStrings.aboutBody(version)
    QMessageBox.about(window, AppStrings.ABOUT_TITLE, body)
}
