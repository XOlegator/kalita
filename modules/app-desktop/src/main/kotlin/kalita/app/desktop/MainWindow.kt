// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QByteArray
import io.qt.core.QMetaObject
import io.qt.core.QSettings
import io.qt.core.QTimer
import io.qt.core.Qt
import io.qt.gui.QCloseEvent
import io.qt.widgets.QDockWidget
import io.qt.widgets.QLabel
import io.qt.widgets.QMainWindow
import io.qt.widgets.QMenu
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QTabWidget
import io.qt.widgets.QWidget
import kalita.core.Dataset
import kalita.presentation.AppStrings
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.CompanionStrings
import kalita.presentation.Strings
import java.io.File

/** Identifiers for dock panels so [MainWindow.dockWidgets] stays independent of active language titles. */
enum class DockId {
    Saldo,
    Information,
    History,
    Filter,
    QuickFilter,
}

/**
 * The application's main window (dev_plan.md §9.9, stages 3–4): menu bar, status bar, central
 * tab widget for dictionary browsers and journal grid, and dock panels for info/balances.
 * Saves and restores its geometry and dock state via [QSettings].
 */
class MainWindow(
    private val controller: AppController,
    private val settings: AppSettings,
) : QMainWindow() {
    internal val controllerRef get() = controller
    private val statusLabel = QLabel()
    internal val recentMenu = QMenu(AppStrings.MENU_RECENT)
    internal val centralTabs = QTabWidget()

    internal val accountsBrowser =
        DictionaryBrowser(controller, DictionaryKind.Accounts).also {
            it.onDataChanged = {
                saldoPanel.refreshData()
                journalGrid.refreshData()
            }
        }
    internal val counterpartiesBrowser = DictionaryBrowser(controller, DictionaryKind.Counterparties)
    internal val currenciesBrowser =
        DictionaryBrowser(controller, DictionaryKind.Currencies).also {
            it.onBaseCurrencyChanged = { updateFromState() }
        }
    internal val budgetTreeBrowser = BudgetTreeBrowser(controller)
    internal val rateBrowser = RateBrowser(controller)

    internal val journalGrid: JournalGrid =
        JournalGrid(controller, settings).also { grid ->
            grid.onToggleQuickFilter = { name -> quickFilterPanel.toggleFilterActive(name) }
        }
    internal val saldoPanel = SaldoPanel(controller)
    internal val historyPanel = HistoryPanel(controller)

    private val onFilterChanged: () -> Unit = {
        journalGrid.refreshData()
        saldoPanel.refreshData()
    }
    internal val quickFilterPanel: QuickFilterPanel =
        QuickFilterPanel(controller, settings).also { panel ->
            panel.onFilterApplied = onFilterChanged
            panel.onQuickFiltersChanged = { journalGrid.quickFilterBar.refresh(panel.journalBarFilters()) }
            journalGrid.quickFilterBar.refresh(panel.journalBarFilters())
        }
    internal val filterPanel =
        FilterPanel(controller, settings).also {
            it.quickFilterPanel = quickFilterPanel
            it.onFilterApplied = onFilterChanged
        }

    internal val informationPanel = InformationPanel()
    internal val dockWidgets = LinkedHashMap<DockId, QDockWidget>()

    private val remoteChangePollTimer = QTimer(this)
    internal var lastNextcloudServer: String? = null
    internal val pluginsMenu = QMenu(Strings.PLUGINS_MENU)
    internal var inboxMenuAction: io.qt.gui.QAction? = null
    internal var cloudReceiptsMenuAction: io.qt.gui.QAction? = null
    internal val cloudStatusButton =
        QPushButton(MaterialIcons.icon("cloud"), CompanionStrings.CLOUD_RECEIPTS_TITLE).apply {
            setFlat(true)
            setVisible(false)
            clicked.connect(
                QMetaObject.Slot0 {
                    CloudReceiptsDialog(this@MainWindow, controller, onChanged = ::updateCloudStatusIndicator).exec()
                    updateCloudStatusIndicator()
                },
            )
        }

    private var receiptDialogOpen = false
    private val snoozedReceipts = HashSet<String>()
    private var relocalizing = false

    init {
        setWindowTitle("Kalita")
        resize(WINDOW_WIDTH, WINDOW_HEIGHT)
        centralTabs.setTabsClosable(true)
        centralTabs.tabCloseRequested.connect(QMetaObject.Slot1<Int> { index -> centralTabs.removeTab(index) })
        setCentralWidget(centralTabs)
        journalGrid.onSelectionChanged = { row ->
            informationPanel.showOperation(row, (controller.state.value as? AppState.Ready)?.dataset ?: Dataset.EMPTY)
        }
        journalGrid.onViewApplied = { saldoPanel.refreshData() }
        setupMainWindowMenuBar(this, controller, settings)
        statusBar()?.addWidget(statusLabel)
        statusBar()?.addPermanentWidget(cloudStatusButton)
        setupMainWindowDocks(this)
        journalGrid.bindInformationPanel(
            isVisible = { dockWidgets[DockId.Information]?.let { !it.isHidden } ?: false },
            onToggle = { visible ->
                dockWidgets[DockId.Information]?.let { dock ->
                    dock.setVisible(visible)
                    if (visible) dock.raise()
                }
            },
        )
        val qs = QSettings()
        (qs.value("mainWindow/geometry") as? QByteArray)?.takeIf { !it.isEmpty }?.let(::restoreGeometry)
        (qs.value("mainWindow/state") as? QByteArray)?.takeIf { !it.isEmpty }?.let(::restoreState)
        remoteChangePollTimer.setInterval(REMOTE_CHANGE_POLL_MS)
        remoteChangePollTimer.timeout.connect(
            QMetaObject.Slot0 {
                if (controller.consumeRemoteChange()) {
                    updateFromState(controller.remoteFocusOperationId.getAndSet(null))
                }
                if (controller.consumeCloudSummaryUpdated()) {
                    updateCloudStatusIndicator()
                }
                showNextAgentDraft()
            },
        )
        remoteChangePollTimer.start()
        updateFromState()
    }

    internal fun showNextAgentDraft() {
        if (receiptDialogOpen) return
        val next = controller.nextAutoShowAgentDraft(snoozedReceipts) ?: return
        receiptDialogOpen = true
        try {
            activateWindow()
            raise()
            when (next) {
                is AutoShowAgentTarget.Receipt -> {
                    val dialog = ReceiptReviewDialog(this, controller, next.proposal)
                    dialog.exec()
                    if (dialog.outcome == ReceiptReviewDialog.Outcome.Later) {
                        snoozedReceipts += next.id
                    } else {
                        updateFromState()
                    }
                }
                is AutoShowAgentTarget.Operation -> {
                    controller.operationForm.editOperation(next.draft)
                    val dialog = OperationFormDialog(this, controller, Strings.EDIT_INBOX_DRAFT, inboxId = next.id)
                    val saved = dialog.exec() != 0
                    // Draft saves stay pending in inbox.jsonl until confirmed, so snooze to avoid reopening it.
                    snoozedReceipts += next.id
                    if (saved) updateFromState()
                }
            }
        } finally {
            receiptDialogOpen = false
        }
    }

    internal fun openTab(
        widget: QWidget,
        title: String,
    ) {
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

    fun updateFromState(selectOperationId: Long? = null) {
        val warnings = controller.consumeWarnings()
        if (warnings.isNotEmpty()) QMessageBox.warning(this, Strings.PLUGINS_TITLE, warnings.joinToString("\n"))
        rebuildMainWindowPluginsMenu(this, controller)
        val pendingCount = controller.pendingInboxCount()
        inboxMenuAction?.setText(
            if (pendingCount > 0) "${Strings.INBOX_MENU_ITEM} ($pendingCount)" else Strings.INBOX_MENU_ITEM,
        )
        when (val appState = controller.state.value) {
            is AppState.Ready -> {
                val ro = if (appState.readOnly) AppStrings.READ_ONLY_BADGE else ""
                setWindowTitle("${File(appState.filePath).name}$ro")
                accountsBrowser.refreshData()
                counterpartiesBrowser.refreshData()
                currenciesBrowser.refreshData()
                budgetTreeBrowser.refreshData()
                rateBrowser.refreshData()
                saldoPanel.refreshData()
                historyPanel.refreshData()
                filterPanel.refreshData()
                openTab(journalGrid, Strings.JOURNAL_MENU)
                journalGrid.refreshData(selectOperationId)
            }
            is AppState.NoDatabase, is AppState.Error -> setWindowTitle("Kalita")
        }
        statusLabel.setText(
            when (val appState = controller.state.value) {
                is AppState.Ready -> {
                    val ro = if (appState.readOnly) AppStrings.READ_ONLY_STATUS else ""
                    val ops = appState.dataset.operations.count { !it.deleted }
                    "${appState.filePath}$ro${AppStrings.statusOperations(ops)}"
                }
                is AppState.NoDatabase -> AppStrings.STATUS_NO_DATABASE
                is AppState.Error -> AppStrings.STATUS_ERROR
            },
        )
        updateCloudStatusIndicator()
    }

    internal fun updateCloudStatusIndicator() {
        val nextcloudOpen = controller.isNextcloudSession() && controller.state.value is AppState.Ready
        cloudReceiptsMenuAction?.setEnabled(nextcloudOpen)
        cloudStatusButton.setVisible(nextcloudOpen)
        if (!nextcloudOpen) return
        val summary = controller.cloudReceiptsSummary()
        val label =
            if (summary != null && summary.pendingCount > 0) {
                CompanionDesktopStrings.statusPending(summary.pendingCount)
            } else {
                CompanionStrings.CLOUD_RECEIPTS_TITLE
            }
        cloudStatusButton.setText(label)
    }

    fun tryOpenLastNextcloud(): Boolean {
        val result = controller.tryAutoOpenLastNextcloud() ?: return false
        handleOpenResult(result, refreshRecent = false)
        return true
    }

    fun openFile(file: File) {
        handleOpenResult(controller.openDatabase(file), refreshRecent = true)
    }

    internal fun handleOpenResult(
        result: OpenResult,
        refreshRecent: Boolean,
    ) {
        when (result) {
            is OpenResult.Success -> {
                if (result.readOnly) {
                    QMessageBox.warning(
                        this,
                        AppStrings.READ_ONLY_TITLE,
                        AppStrings.READ_ONLY_MESSAGE,
                    )
                }
                if (refreshRecent) rebuildMainWindowRecentMenu(this, settings)
                updateFromState()
            }
            is OpenResult.Failure -> {
                QMessageBox.critical(this, AppStrings.OPEN_ERROR_TITLE, result.message)
                updateFromState()
            }
        }
    }

    internal fun relocalizeWindow() {
        relocalizing = true
        remoteChangePollTimer.stop()
        persistUiState()
        val next = MainWindow(controller, settings)
        next.lastNextcloudServer = lastNextcloudServer
        next.snoozedReceipts.addAll(snoozedReceipts)
        hide()
        next.show()
        setAttribute(Qt.WidgetAttribute.WA_DeleteOnClose, true)
        close()
    }

    private fun persistUiState() {
        val qs = QSettings()
        qs.setValue("mainWindow/geometry", saveGeometry())
        qs.setValue("mainWindow/state", saveState())
        journalGrid.persistState()
        accountsBrowser.persistHeaderState()
        counterpartiesBrowser.persistHeaderState()
        currenciesBrowser.persistHeaderState()
        budgetTreeBrowser.persistHeaderState()
        rateBrowser.persistHeaderState()
    }

    override fun closeEvent(event: QCloseEvent?) {
        remoteChangePollTimer.stop()
        persistUiState()
        if (!relocalizing) {
            controller.closeDatabase()
            val warnings = controller.consumeWarnings()
            if (warnings.isNotEmpty()) QMessageBox.warning(this, Strings.PLUGINS_TITLE, warnings.joinToString("\n"))
        }
        super.closeEvent(event)
    }

    private companion object {
        const val WINDOW_WIDTH = 960
        const val WINDOW_HEIGHT = 640
        const val REMOTE_CHANGE_POLL_MS = 1000
    }
}
