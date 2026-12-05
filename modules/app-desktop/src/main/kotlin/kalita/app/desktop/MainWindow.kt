// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QByteArray
import io.qt.core.QMetaObject
import io.qt.core.QSettings
import io.qt.core.QTimer
import io.qt.core.Qt
import io.qt.gui.QAction
import io.qt.gui.QCloseEvent
import io.qt.gui.QKeySequence
import io.qt.widgets.QApplication
import io.qt.widgets.QCheckBox
import io.qt.widgets.QDialog
import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QDockWidget
import io.qt.widgets.QFileDialog
import io.qt.widgets.QLabel
import io.qt.widgets.QMainWindow
import io.qt.widgets.QMenu
import io.qt.widgets.QMessageBox
import io.qt.widgets.QTabWidget
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.Dataset
import kalita.plugin.api.ActionOutcome
import kalita.plugin.api.StatementImporter
import kalita.presentation.Strings
import kalita.sync.NextcloudClient
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * The application's main window (dev_plan.md §9.9, stages 3–4): menu bar, status bar, central
 * tab widget for dictionary browsers and future journal grid, and dock panels for info/balances.
 * Saves and restores its geometry and dock state via [QSettings].
 */
class MainWindow(private val controller: AppController, private val settings: AppSettings) : QMainWindow() {
    private val statusLabel = QLabel()
    private val recentMenu = QMenu("&Недавние")
    internal val centralTabs = QTabWidget()

    // Dictionary browsers
    internal val accountsBrowser = DictionaryBrowser(controller, DictionaryKind.Accounts).also {
        it.onDataChanged = {
            saldoPanel.refreshData()
            journalGrid.refreshData()
        }
    }
    private val counterpartiesBrowser = DictionaryBrowser(controller, DictionaryKind.Counterparties)
    private val currenciesBrowser = DictionaryBrowser(controller, DictionaryKind.Currencies).also { it.onBaseCurrencyChanged = { updateFromState() } }
    private val budgetTreeBrowser = BudgetTreeBrowser(controller)
    private val rateBrowser = RateBrowser(controller)

    // Journal and dock panels (stage 5)
    internal val journalGrid = JournalGrid(controller, settings)
    internal val saldoPanel = SaldoPanel(controller)
    private val historyPanel = HistoryPanel(controller)

    // Filter and quick filter panels (stage 6, §6.3)
    private val quickFilterPanel = QuickFilterPanel(controller).also { it.onFilterApplied = ::onJournalFilterChanged }
    private val filterPanel = FilterPanel(controller, settings).also {
        it.quickFilterPanel = quickFilterPanel
        it.onFilterApplied = ::onJournalFilterChanged
    }

    // Information panel (stage 7, §6.2/FR-40): current journal row's card.
    internal val informationPanel = InformationPanel()

    internal val dockWidgets = LinkedHashMap<String, QDockWidget>()

    // Local-channel live refresh (dev_plan.md §12.15, FR-AG6): a CLI/`kalita mcp` write forwarded
    // through AgentChannelServer updates AppController's state from a connection thread, not this
    // one — this timer is what notices it on the Qt thread and repaints, the same way F5 already
    // does, instead of only finding out the next time the user happens to press it.
    private val remoteChangePollTimer = QTimer(this)
    private var lastNextcloudServer: String? = null
    private val pluginsMenu = QMenu(Strings.PLUGINS_MENU)

    init {
        setWindowTitle("Kalita")
        resize(960, 640)
        centralTabs.setTabsClosable(true)
        centralTabs.tabCloseRequested.connect(this::onTabCloseRequested)
        setCentralWidget(centralTabs)
        journalGrid.onSelectionChanged = { row ->
            informationPanel.showOperation(row, (controller.state.value as? AppState.Ready)?.dataset ?: Dataset.EMPTY)
        }
        journalGrid.onViewApplied = { saldoPanel.refreshData() }
        setupMenuBar()
        setupStatusBar()
        setupDockPanels()
        journalGrid.bindInformationPanel(
            isVisible = { isDockOpen(Strings.INFORMATION_TITLE) },
            onToggle = { visible -> setInformationPanelVisible(visible) },
        )
        restoreWindowState()
        remoteChangePollTimer.setInterval(1000)
        remoteChangePollTimer.timeout.connect(QMetaObject.Slot0 { onRemoteChangePoll() })
        remoteChangePollTimer.start()
    }

    private fun onRemoteChangePoll() {
        if (controller.consumeRemoteChange()) updateFromState()
        showNextAgentReceipt()
    }

    // Receipt review window (dev_plan.md §12.19). The 1 s poll above also looks for receipts agents
    // sent for review. [snoozedReceipts] holds ones the person closed with «Позже»: they are not
    // forced open again, only via «Агенты → Чеки на проверку…». [receiptDialogOpen] keeps the nested
    // event loop of the modal dialog from opening a second window from the same timer.
    private var receiptDialogOpen = false
    private val snoozedReceipts = HashSet<String>()

    private fun showNextAgentReceipt(includeSnoozed: Boolean = false) {
        if (receiptDialogOpen) return
        val next = controller.pendingReceipts().firstOrNull { includeSnoozed || it.id !in snoozedReceipts } ?: run {
            if (includeSnoozed) QMessageBox.information(this, Strings.RECEIPT_TITLE, Strings.RECEIPT_NO_PENDING)
            return
        }
        receiptDialogOpen = true
        try {
            activateWindow()
            raise()
            val dialog = ReceiptReviewDialog(this, controller, next)
            dialog.exec()
            if (dialog.outcome == ReceiptReviewDialog.Outcome.Later) snoozedReceipts += next.id else updateFromState()
        } finally {
            receiptDialogOpen = false
        }
    }

    private fun setupMenuBar() {
        val fileMenu = menuBar().addMenu("&Файл")

        val openAction = QAction("&Открыть…", this)
        openAction.setShortcut(QKeySequence(QKeySequence.StandardKey.Open))
        openAction.triggered.connect(this::onOpen)
        fileMenu.addAction(openAction)

        fileMenu.addMenu(recentMenu)
        rebuildRecentMenu()

        fileMenu.addSeparator()

        val refreshAction = QAction("О&бновить", this)
        refreshAction.setShortcut(QKeySequence("F5"))
        refreshAction.triggered.connect(this::onRefresh)
        fileMenu.addAction(refreshAction)

        fileMenu.addSeparator()

        val moveToNextcloudAction = QAction("Переместить базу в Nextcloud…", this)
        moveToNextcloudAction.triggered.connect(this::onMoveToNextcloud)
        fileMenu.addAction(moveToNextcloudAction)

        val openFromNextcloudAction = QAction("Открыть базу из Nextcloud…", this)
        openFromNextcloudAction.triggered.connect(this::onOpenFromNextcloud)
        fileMenu.addAction(openFromNextcloudAction)

        fileMenu.addSeparator()

        val closeAction = QAction("&Закрыть базу", this)
        closeAction.setShortcut(QKeySequence("Ctrl+W"))
        closeAction.triggered.connect(this::onCloseDatabase)
        fileMenu.addAction(closeAction)

        fileMenu.addSeparator()

        val exitAction = QAction("&Выход", this)
        exitAction.setShortcut(QKeySequence(QKeySequence.StandardKey.Quit))
        exitAction.triggered.connect(QMetaObject.Slot0 { QApplication.quit() })
        fileMenu.addAction(exitAction)

        // Справочники menu (FR-10…FR-12)
        val dictMenu = menuBar().addMenu("&Справочники")

        val accountsAction = QAction(Strings.ACCOUNTS_TITLE, this)
        accountsAction.triggered.connect(QMetaObject.Slot0 { openTab(accountsBrowser, Strings.ACCOUNTS_TITLE) })
        dictMenu.addAction(accountsAction)

        val counterpartiesAction = QAction(Strings.COUNTERPARTIES_TITLE, this)
        counterpartiesAction.triggered.connect(QMetaObject.Slot0 { openTab(counterpartiesBrowser, Strings.COUNTERPARTIES_TITLE) })
        dictMenu.addAction(counterpartiesAction)

        val budgetAction = QAction(Strings.BUDGET_ITEMS_TITLE, this)
        budgetAction.triggered.connect(QMetaObject.Slot0 { openTab(budgetTreeBrowser, Strings.BUDGET_ITEMS_TITLE) })
        dictMenu.addAction(budgetAction)

        val currenciesAction = QAction(Strings.CURRENCIES_TITLE, this)
        currenciesAction.triggered.connect(QMetaObject.Slot0 { openTab(currenciesBrowser, Strings.CURRENCIES_TITLE) })
        dictMenu.addAction(currenciesAction)

        dictMenu.addSeparator()

        val ratesAction = QAction(Strings.RATES_TITLE, this)
        ratesAction.triggered.connect(QMetaObject.Slot0 { openTab(rateBrowser, Strings.RATES_TITLE) })
        dictMenu.addAction(ratesAction)

        // The original keeps this under «Сервис»; here it sits next to the rates it fills (FR-R12).
        val loadRatesAction = QAction(Strings.RATES_FROM_INTERNET, this)
        loadRatesAction.triggered.connect(QMetaObject.Slot0 { loadRatesFromInternet() })
        dictMenu.addAction(loadRatesAction)

        // Журналы menu (FR-20)
        val journalMenu = menuBar().addMenu("&Журналы")
        val incExpAction = QAction(Strings.JOURNAL_MENU, this)
        incExpAction.triggered.connect(QMetaObject.Slot0 { openJournal() })
        journalMenu.addAction(incExpAction)

        journalMenu.addSeparator()

        val historyAction = QAction(Strings.HISTORY_TITLE, this)
        historyAction.triggered.connect(QMetaObject.Slot0 { openTab(historyPanel, Strings.HISTORY_TITLE) })
        journalMenu.addAction(historyAction)

        // Контроль дублей (dev_plan.md «Контроль дублей»): the mode setting, and the whole-journal
        // check over a period of the person's choice.
        journalMenu.addSeparator()

        val duplicatesSettingsAction = QAction(Strings.DUPLICATES_SETTINGS_MENU, this)
        duplicatesSettingsAction.triggered.connect(QMetaObject.Slot0 {
            if (controller.state.value is AppState.Ready) DuplicateSettingsDialog(controller, this).exec()
            else QMessageBox.information(this, Strings.DUPLICATES_TITLE, "Сначала откройте базу.")
        })
        journalMenu.addAction(duplicatesSettingsAction)

        val duplicatesScanAction = QAction(Strings.DUPLICATES_SCAN_MENU, this)
        duplicatesScanAction.triggered.connect(QMetaObject.Slot0 {
            if (controller.state.value is AppState.Ready) DuplicateScanDialog(controller, this).exec()
            else QMessageBox.information(this, Strings.DUPLICATES_TITLE, "Сначала откройте базу.")
        })
        journalMenu.addAction(duplicatesScanAction)

        // Фильтр menu (§6.1, §6.3, FR-26…FR-28)
        val filterMenu = menuBar().addMenu("&Фильтр")

        // The panel's own dock isn't built until setupDockPanels() runs (below), so this looks
        // it up by title lazily, both here and in aboutToShow, instead of holding a reference —
        // same lookup showPanelVisibilityDialog() already does for every dock.
        val toggleFilterPanelAction = QAction(Strings.FILTER_PANEL_VISIBLE, this)
        toggleFilterPanelAction.setCheckable(true)
        toggleFilterPanelAction.setChecked(true)
        toggleFilterPanelAction.setShortcut(QKeySequence("Ctrl+Shift+F"))
        toggleFilterPanelAction.toggled.connect(QMetaObject.Slot1 { visible: Boolean ->
            dockWidgets[Strings.FILTER_TITLE]?.setVisible(visible)
        })
        filterMenu.addAction(toggleFilterPanelAction)
        filterMenu.aboutToShow.connect(QMetaObject.Slot0 {
            dockWidgets[Strings.FILTER_TITLE]?.let { dock ->
                toggleFilterPanelAction.blockSignals(true)
                toggleFilterPanelAction.setChecked(dock.isVisible)
                toggleFilterPanelAction.blockSignals(false)
            }
        })

        filterMenu.addSeparator()

        val applyFilterAction = QAction(Strings.APPLY, this)
        applyFilterAction.triggered.connect(QMetaObject.Slot0 { filterPanel.applyFilterPanel() })
        filterMenu.addAction(applyFilterAction)

        val clearFilterAction = QAction(Strings.CLEAR_FILTER, this)
        clearFilterAction.setShortcut(QKeySequence("F8"))
        clearFilterAction.triggered.connect(QMetaObject.Slot0 { filterPanel.clearFilterPanel() })
        filterMenu.addAction(clearFilterAction)

        filterMenu.addSeparator()

        val saveFilterAction = QAction(Strings.SAVE_FILTER, this)
        saveFilterAction.triggered.connect(QMetaObject.Slot0 { filterPanel.saveCurrentFilter() })
        filterMenu.addAction(saveFilterAction)

        val loadFilterAction = QAction(Strings.LOAD_FILTER, this)
        loadFilterAction.triggered.connect(QMetaObject.Slot0 { filterPanel.showLoadFilterDialog() })
        filterMenu.addAction(loadFilterAction)

        filterMenu.addSeparator()

        val toQuickFilterAction = QAction(Strings.TO_QUICK_FILTER, this)
        toQuickFilterAction.setShortcut(QKeySequence("Ctrl+Q"))
        toQuickFilterAction.triggered.connect(QMetaObject.Slot0 { filterPanel.promoteCurrentFieldToQuickFilter() })
        filterMenu.addAction(toQuickFilterAction)

        // Вид menu (§6.1, FR-40…FR-43): panel/column visibility and named journal layouts.
        val viewMenu = menuBar().addMenu("&Вид")

        val panelVisibilityAction = QAction(Strings.PANEL_VISIBILITY, this)
        panelVisibilityAction.triggered.connect(QMetaObject.Slot0 { showPanelVisibilityDialog() })
        viewMenu.addAction(panelVisibilityAction)

        val toggleInfoPanelAction = QAction(Strings.INFORMATION_PANEL_VISIBLE, this)
        toggleInfoPanelAction.setCheckable(true)
        toggleInfoPanelAction.setChecked(true)
        toggleInfoPanelAction.toggled.connect(QMetaObject.Slot1 { visible: Boolean ->
            setInformationPanelVisible(visible)
        })
        viewMenu.addAction(toggleInfoPanelAction)
        viewMenu.aboutToShow.connect(QMetaObject.Slot0 {
            toggleInfoPanelAction.blockSignals(true)
            toggleInfoPanelAction.setChecked(isDockOpen(Strings.INFORMATION_TITLE))
            toggleInfoPanelAction.blockSignals(false)
        })

        val columnVisibilityAction = QAction(Strings.COLUMN_VISIBILITY, this)
        columnVisibilityAction.setShortcut(QKeySequence("Ctrl+D"))
        columnVisibilityAction.triggered.connect(QMetaObject.Slot0 { journalGrid.showColumnVisibilityDialog() })
        viewMenu.addAction(columnVisibilityAction)

        viewMenu.addSeparator()

        val saveViewAction = QAction(Strings.SAVE_VIEW, this)
        saveViewAction.setShortcut(QKeySequence("Alt+S"))
        saveViewAction.triggered.connect(QMetaObject.Slot0 { journalGrid.saveNamedView() })
        viewMenu.addAction(saveViewAction)

        val loadViewAction = QAction(Strings.LOAD_VIEW, this)
        loadViewAction.setShortcut(QKeySequence("Alt+L"))
        loadViewAction.triggered.connect(QMetaObject.Slot0 { journalGrid.showLoadViewDialog() })
        viewMenu.addAction(loadViewAction)

        val agentsMenu = menuBar().addMenu(Strings.AGENTS_MENU)
        val agentConnectionsAction = QAction(Strings.AGENT_CONNECTIONS, this)
        agentConnectionsAction.triggered.connect(QMetaObject.Slot0 { showAgentConnectionsDialog() })
        agentsMenu.addAction(agentConnectionsAction)
        val receiptsAction = QAction(Strings.RECEIPTS_MENU_ITEM, this)
        receiptsAction.triggered.connect(QMetaObject.Slot0 { showNextAgentReceipt(includeSnoozed = true) })
        agentsMenu.addAction(receiptsAction)
        val inboxAction = QAction(Strings.INBOX_MENU_ITEM, this)
        inboxAction.triggered.connect(QMetaObject.Slot0 { showInboxDialog() })
        agentsMenu.addAction(inboxAction)
        val receiptCategoriesAction = QAction(Strings.RECEIPT_CATEGORIES, this)
        receiptCategoriesAction.triggered.connect(QMetaObject.Slot0 { ReceiptCategorizationDialog.edit(this, controller) })
        agentsMenu.addAction(receiptCategoriesAction)

        // Плагины menu (§9.11, FR-P1): one submenu per active plugin with what it contributes
        // (ActionProvider actions, «Импортировать выписку…» for a StatementImporter, its settings
        // form), rebuilt whenever a plugin is switched on/off or reconfigured.
        menuBar().addMenu(pluginsMenu)
        rebuildPluginsMenu()

        val helpMenu = menuBar().addMenu("&Справка")
        val aboutAction = QAction("О &программе", this)
        aboutAction.triggered.connect(this::onAbout)
        helpMenu.addAction(aboutAction)
    }

    /** Builds «Плагины» from the registry's current state — called at startup and after [PluginsDialog] changes anything. */
    fun rebuildPluginsMenu() {
        pluginsMenu.clear()
        val hasDatabase = controller.state.value is AppState.Ready
        for (entry in controller.plugins.entries.filter { it.active }) {
            val plugin = entry.plugin ?: continue
            val sub = pluginsMenu.addMenu(entry.descriptor.displayName)
            val pluginId = entry.descriptor.id
            var any = false
            if (plugin is kalita.plugin.api.ActionProvider) {
                for (action in plugin.actions) {
                    val qa = sub.addAction(action.label)
                    qa.setEnabled(!action.requiresDatabase || hasDatabase)
                    val actionId = action.id
                    qa.triggered.connect(QMetaObject.Slot0 { runPluginAction(pluginId, actionId, entry.descriptor.displayName) })
                    any = true
                }
            }
            if (plugin is StatementImporter) {
                val extensions = plugin.supportedExtensions
                val importAction = sub.addAction(Strings.IMPORT_STATEMENT)
                importAction.setEnabled(hasDatabase)
                importAction.triggered.connect(QMetaObject.Slot0 {
                    runStatementImport(this, controller, pluginId, extensions)
                    updateFromState()
                })
                val mappingsAction = sub.addAction(Strings.BANK_MAPPINGS)
                mappingsAction.setEnabled(hasDatabase)
                mappingsAction.triggered.connect(QMetaObject.Slot0 { StatementImportDialog.editMappings(this, controller) })
                val rulesAction = sub.addAction(Strings.RULES_MENU)
                rulesAction.setEnabled(hasDatabase)
                rulesAction.triggered.connect(QMetaObject.Slot0 { CategoryRulesDialog.edit(this, controller) })
                any = true
            }
            if (plugin is kalita.plugin.api.RateSource) {
                val loadAction = sub.addAction(Strings.RATES_FROM_INTERNET)
                loadAction.setEnabled(hasDatabase)
                loadAction.triggered.connect(QMetaObject.Slot0 { loadRatesFromInternet() })
                any = true
            }
            if (entry.descriptor.settings.fields.isNotEmpty()) {
                if (any) sub.addSeparator()
                val settingsAction = sub.addAction(Strings.PLUGIN_SETTINGS)
                settingsAction.triggered.connect(QMetaObject.Slot0 {
                    controller.plugins.entry(pluginId)?.let { PluginSettingsDialog(this, controller.plugins, it).exec() }
                })
            }
        }
        if (!pluginsMenu.isEmpty) pluginsMenu.addSeparator()
        val pending = pluginsMenu.addAction("Продолжить ожидающие выписки…")
        pending.setEnabled(hasDatabase)
        pending.triggered.connect(QMetaObject.Slot0 {
            runPendingStatements(this, controller)
            updateFromState()
        })
        pluginsMenu.addSeparator()
        val manage = pluginsMenu.addAction(Strings.MANAGE_PLUGINS)
        manage.triggered.connect(QMetaObject.Slot0 {
            PluginsDialog(this, controller.plugins) { rebuildPluginsMenu() }.exec()
            rebuildPluginsMenu()
        })
    }

    /** «Курсы из Интернета…»: the load window, then every view that shows converted amounts is rebuilt. */
    private fun loadRatesFromInternet() {
        if (controller.state.value !is AppState.Ready) return
        if (controller.rateSources().isEmpty()) {
            QMessageBox.information(this, Strings.RATE_LOAD_TITLE, Strings.RATE_LOAD_NO_SOURCE)
            return
        }
        val dialog = RateLoadDialog(this, controller)
        dialog.exec()
        if (dialog.changed) updateFromState()
    }

    private fun runPluginAction(pluginId: String, actionId: String, title: String) {
        when (val outcome = runBlocking { controller.plugins.perform(pluginId, actionId) }) {
            is ActionOutcome.Done -> outcome.message?.let { QMessageBox.information(this, title, it) }
            is ActionOutcome.Failed -> QMessageBox.warning(this, title, outcome.message)
        }
    }

    /** Plugin hooks that failed while a database was being closed ([AppController.consumeWarnings]). */
    private fun showPendingWarnings() {
        val warnings = controller.consumeWarnings()
        if (warnings.isNotEmpty()) QMessageBox.warning(this, Strings.PLUGINS_TITLE, warnings.joinToString("\n"))
    }

    private fun showAgentConnectionsDialog() {
        val store = controller.agentConnectionsStore() ?: run {
            QMessageBox.information(this, Strings.AGENT_CONNECTIONS_TITLE, "Сначала откройте базу.")
            return
        }
        AgentConnectionsDialog(this, store).exec()
    }

    private fun showInboxDialog() {
        if (controller.state.value !is AppState.Ready) {
            QMessageBox.information(this, "Входящие", "Сначала откройте базу.")
            return
        }
        InboxDialog(this, controller, onChanged = this::updateFromState).exec()
        updateFromState()
    }

    private fun setupStatusBar() {
        statusBar().addWidget(statusLabel)
        updateStatusBar()
    }

    // FR-40: every dock resizes, floats and closes — Qt's QDockWidget defaults already give
    // Closable|Movable|Floatable and AllDockWidgetAreas, made explicit here rather than relied on.
    private fun newDock(title: String, objectName: String, widget: QWidget): QDockWidget {
        val dock = QDockWidget(title, this)
        dock.setWidget(widget)
        dock.setObjectName(objectName)
        dock.setFeatures(
            io.qt.widgets.QDockWidget.DockWidgetFeature.DockWidgetClosable,
            io.qt.widgets.QDockWidget.DockWidgetFeature.DockWidgetMovable,
            io.qt.widgets.QDockWidget.DockWidgetFeature.DockWidgetFloatable,
        )
        dock.setAllowedAreas(Qt.DockWidgetArea.AllDockWidgetAreas)
        dockWidgets[title] = dock
        return dock
    }

    private fun setupDockPanels() {
        val saldoDock = newDock(Strings.SALDO_TITLE, "saldoDock", saldoPanel)
        addDockWidget(Qt.DockWidgetArea.RightDockWidgetArea, saldoDock)

        val informationDock = newDock(Strings.INFORMATION_TITLE, "informationDock", informationPanel)
        addDockWidget(Qt.DockWidgetArea.RightDockWidgetArea, informationDock)
        tabifyDockWidget(saldoDock, informationDock)

        val historyDock = newDock(Strings.HISTORY_TITLE, "historyDock", historyPanel)
        addDockWidget(Qt.DockWidgetArea.BottomDockWidgetArea, historyDock)

        val filterDock = newDock(Strings.FILTER_TITLE, "filterDock", filterPanel)
        addDockWidget(Qt.DockWidgetArea.LeftDockWidgetArea, filterDock)

        val quickFilterDock = newDock(Strings.QUICK_FILTER_TITLE, "quickFilterDock", quickFilterPanel)
        addDockWidget(Qt.DockWidgetArea.TopDockWidgetArea, quickFilterDock)
    }

    private fun isDockOpen(title: String): Boolean = dockWidgets[title]?.let { !it.isHidden } ?: false

    private fun setInformationPanelVisible(visible: Boolean) {
        val dock = dockWidgets[Strings.INFORMATION_TITLE] ?: return
        dock.setVisible(visible)
        if (visible) dock.raise()
    }

    /** "Видимость панелей" dialog (FR-41): a checkbox per dock, bound to its visibility. */
    @Suppress("UNUSED_PARAMETER")
    private fun showPanelVisibilityDialog(checked: Boolean = false) {
        val dialog = QDialog(this)
        dialog.setWindowTitle(Strings.PANEL_VISIBILITY_TITLE)
        val layout = QVBoxLayout(dialog)
        for ((title, dock) in dockWidgets) {
            val check = QCheckBox(title)
            check.setChecked(!dock.isHidden)
            check.toggled.connect(QMetaObject.Slot1 { visible: Boolean ->
                dock.setVisible(visible)
                if (visible) dock.raise()
            })
            layout.addWidget(check)
        }
        val buttons = QDialogButtonBox(QDialogButtonBox.StandardButtons(QDialogButtonBox.StandardButton.Close))
        buttons.rejected.connect(dialog::accept)
        buttons.accepted.connect(dialog::accept)
        layout.addWidget(buttons)
        dialog.exec()
    }

    private fun onJournalFilterChanged() {
        journalGrid.refreshData()
        saldoPanel.refreshData()
    }

    private fun openJournal() {
        openTab(journalGrid, Strings.JOURNAL_MENU)
    }

    /** Open a browser widget as a tab or activate its existing tab. */
    private fun openTab(widget: io.qt.widgets.QWidget, title: String) {
        val existing = (0 until centralTabs.count()).firstOrNull { centralTabs.widget(it) === widget }
        if (existing != null) {
            centralTabs.setCurrentIndex(existing)
            return
        }
        centralTabs.addTab(widget, title)
        centralTabs.setCurrentWidget(widget)
        when (widget) {
            is DictionaryBrowser -> widget.refreshData()
            is BudgetTreeBrowser -> widget.refreshData()
            is RateBrowser -> widget.refreshData()
            is JournalGrid -> widget.refreshData()
            is HistoryPanel -> widget.refreshData()
        }
    }

    private fun onTabCloseRequested(index: Int) {
        centralTabs.removeTab(index)
    }

    fun updateFromState() {
        showPendingWarnings()
        rebuildPluginsMenu()
        val appState = controller.state.value
        when (appState) {
            is AppState.Ready -> {
                // No "Kalita — " prefix: setDesktopFileName (Main.kt) makes KWin's own task
                // preview show that as a separate bold heading above this title, from the
                // installed .desktop entry's Name= — repeating it here doubled up as "Kalita —
                // Data.mdb — Kalita".
                val ro = if (appState.readOnly) " [только чтение]" else ""
                setWindowTitle("${File(appState.filePath).name}$ro")
                refreshAllBrowsers()
                openJournal()
            }
            is AppState.NoDatabase -> {
                setWindowTitle("Kalita")
            }
            is AppState.Error -> {
                setWindowTitle("Kalita")
            }
        }
        updateStatusBar()
    }

    private fun updateStatusBar() {
        val appState = controller.state.value
        statusLabel.setText(
            when (appState) {
                is AppState.Ready -> {
                    val ro = if (appState.readOnly) " · Только чтение" else ""
                    val ops = appState.dataset.operations.count { !it.deleted }
                    "${appState.filePath}$ro · Операций: $ops"
                }
                is AppState.NoDatabase -> "Нет открытой базы"
                is AppState.Error -> "Ошибка"
            },
        )
    }

    private fun refreshAllBrowsers() {
        accountsBrowser.refreshData()
        counterpartiesBrowser.refreshData()
        currenciesBrowser.refreshData()
        budgetTreeBrowser.refreshData()
        rateBrowser.refreshData()
        journalGrid.refreshData()
        saldoPanel.refreshData()
        historyPanel.refreshData()
        filterPanel.refreshData()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onOpen(checked: Boolean = false) {
        val dialogResult = QFileDialog.getOpenFileName(
            this,
            "Открыть базу данных",
            settings.lastDatabasePath?.let { File(it).parent } ?: System.getProperty("user.home"),
            "Microsoft Access (*.mdb);;Все файлы (*)",
        )
        val path = dialogResult.result
        if (path.isNullOrEmpty()) return
        openFile(File(path))
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onMoveToNextcloud(checked: Boolean = false) {
        val credentials = promptNextcloudLogin(this, lastNextcloudServer) ?: return
        lastNextcloudServer = credentials.server
        val client = NextcloudClient(credentials.server, credentials.loginName, credentials.appPassword)
        val remotePath = promptRemotePath(this, client) ?: return
        handleOpenResult(controller.moveToNextcloud(credentials, remotePath))
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onOpenFromNextcloud(checked: Boolean = false) {
        val credentials = promptNextcloudLogin(this, lastNextcloudServer) ?: return
        lastNextcloudServer = credentials.server
        val client = NextcloudClient(credentials.server, credentials.loginName, credentials.appPassword)
        val remotePath = promptRemotePath(this, client) ?: return
        handleOpenResult(controller.openFromNextcloud(credentials, remotePath))
    }

    private fun handleOpenResult(result: OpenResult) {
        when (result) {
            is OpenResult.Success -> {
                if (result.readOnly) {
                    QMessageBox.warning(this, "Только чтение", "База открыта только для чтения: файл занят другой программой.")
                }
                updateFromState()
            }
            is OpenResult.Failure -> {
                QMessageBox.critical(this, "Ошибка открытия", result.message)
                updateFromState()
            }
        }
    }

    /**
     * Startup auto-reopen (dev_plan.md NFR-8/FR-S2's fix for "the app password lived in memory
     * only, so a restart asked to log in again") — called by `Main.kt` before it falls back to
     * [openFile]'s own [AppSettings.lastDatabasePath] logic. Returns `false`, touching nothing,
     * when there was no remembered Nextcloud location or its password isn't available (any more),
     * exactly as if this method didn't exist.
     */
    fun tryOpenLastNextcloud(): Boolean {
        val result = controller.tryAutoOpenLastNextcloud() ?: return false
        handleOpenResult(result)
        return true
    }

    fun openFile(file: File) {
        when (val result = controller.openDatabase(file)) {
            is OpenResult.Success -> {
                if (result.readOnly) {
                    QMessageBox.warning(
                        this,
                        "Только чтение",
                        "База открыта только для чтения: файл занят другой программой.",
                    )
                }
                rebuildRecentMenu()
                updateFromState()
            }
            is OpenResult.Failure -> {
                QMessageBox.critical(this, "Ошибка открытия", result.message)
                updateFromState()
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onRefresh(checked: Boolean = false) {
        controller.refresh()
        updateFromState()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onCloseDatabase(checked: Boolean = false) {
        controller.closeDatabase()
        // Close all tabs
        while (centralTabs.count() > 0) centralTabs.removeTab(0)
        updateFromState()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onAbout(checked: Boolean = false) {
        // Implementation-Version comes from the jar's own manifest (build.gradle.kts, read back
        // from .release-please-manifest.json at build time) — only present when run from the
        // built jar (installDist/jpackage/the installed package), not from :run's class
        // directories, hence the "dev" fallback.
        val version = javaClass.`package`?.implementationVersion ?: "dev"
        QMessageBox.about(
            this,
            "О программе Kalita",
            "Kalita — программа учёта доходов и расходов.\n\n" +
                "Версия: $version\n" +
                "Автор: Oleg Ekhlakov <o.ekhlakov@protonmail.com>\n\n" +
                "Совместима с X-Cash 2.1 (Data.mdb).\n" +
                "Лицензия: GPL-3.0-only",
        )
    }

    private fun rebuildRecentMenu() {
        recentMenu.clear()
        val recent = settings.recentDatabases
        if (recent.isEmpty()) {
            recentMenu.setEnabled(false)
            return
        }
        recentMenu.setEnabled(true)
        for (path in recent) {
            val action = recentMenu.addAction(File(path).name)
            action.setToolTip(path)
            val filePath = path
            action.triggered.connect(QMetaObject.Slot0 { openFile(File(filePath)) })
        }
    }

    override fun closeEvent(event: QCloseEvent) {
        saveWindowState()
        journalGrid.persistState()
        accountsBrowser.persistHeaderState()
        counterpartiesBrowser.persistHeaderState()
        currenciesBrowser.persistHeaderState()
        budgetTreeBrowser.persistHeaderState()
        rateBrowser.persistHeaderState()
        controller.closeDatabase()
        showPendingWarnings()
        super.closeEvent(event)
    }

    private fun saveWindowState() {
        val qs = QSettings()
        qs.setValue("mainWindow/geometry", saveGeometry())
        qs.setValue("mainWindow/state", saveState())
    }

    private fun restoreWindowState() {
        val qs = QSettings()
        val geom = qs.value("mainWindow/geometry")
        if (geom is QByteArray && !geom.isEmpty) restoreGeometry(geom)
        val winState = qs.value("mainWindow/state")
        if (winState is QByteArray && !winState.isEmpty) restoreState(winState)
    }
}
