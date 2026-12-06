// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QByteArray
import io.qt.core.QItemSelection
import io.qt.core.QMetaObject
import io.qt.core.QModelIndex
import io.qt.core.QPoint
import io.qt.core.QSettings
import io.qt.core.Qt
import io.qt.gui.QAction
import io.qt.gui.QKeySequence
import io.qt.gui.QResizeEvent
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QComboBox
import io.qt.widgets.QInputDialog
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QMenu
import io.qt.widgets.QTableView
import io.qt.widgets.QToolBar
import io.qt.widgets.QToolButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.JournalColumn
import kalita.core.JournalFilterJson
import kalita.core.JournalRow
import kalita.presentation.Strings

/**
 * The income/expense journal grid (dev_plan.md §6.2, FR-20): table with all columns, toolbar
 * with reduction currency, add/edit/copy/delete/restore, footer with aggregates, and status bar info.
 */
class JournalGrid(
    internal val controller: AppController,
    internal val settings: AppSettings,
    parent: QWidget? = null,
) : QWidget(parent) {
    internal val tableModel = JournalTableModel()
    internal val tableView = QTableView()
    internal val frozenView = QTableView()
    internal val columns: JournalGridColumns

    internal val currencyCombo = QComboBox()
    internal val aggCombo = QComboBox()
    internal val footerLabel = QLabel()
    internal val selectedLabel = QLabel()
    internal val rowCountLabel = QLabel()
    internal val textFilterField = QLineEdit()
    internal val viewButton = QToolButton()
    internal val viewMenu = QMenu(this)
    internal val toolbarHost = JournalToolbarHost()
    internal val opsToolbar = QToolBar()
    internal val currencyToolbar = QToolBar()
    internal val searchToolbar = QToolBar()
    internal val quickFiltersToolbar = QToolBar()
    internal val viewToolbar = QToolBar()
    internal var quickFiltersToolbarEnabled = true
    internal val toolbarVisibilityActions = LinkedHashMap<String, QAction>()
    internal var infoPanelAction: QAction? = null
    internal val columnVisibilityAction = QAction(Strings.COLUMN_VISIBILITY, this)
    internal var isInformationPanelVisible: (() -> Boolean)? = null
    internal var onInformationPanelToggled: ((Boolean) -> Unit)? = null
    internal var lastSearchTerm: String? = null
    private var sortFilterRestored = false

    /** Pushed the current row (or `null`) on every selection change — feeds [InformationPanel] (FR-40). */
    var onSelectionChanged: ((JournalRow?) -> Unit)? = null

    /** Called after loading a saved view, so dependent panels (like «Остатки») refresh for the new period. */
    var onViewApplied: (() -> Unit)? = null

    private val settingsGroup = "journal/incomeExpense"

    /** Invoked when a quick-filter icon button in [quickFilterBar] is clicked. */
    var onToggleQuickFilter: ((String) -> Unit)? = null
    internal val quickFilterBar = QuickFilterBar { name -> onToggleQuickFilter?.invoke(name) }

    init {
        val layout = QVBoxLayout(this)
        layout.setContentsMargins(0, 0, 0, 0)

        columnVisibilityAction.setShortcut(QKeySequence("Ctrl+D"))
        columnVisibilityAction.setShortcutContext(Qt.ShortcutContext.WidgetWithChildrenShortcut)
        columnVisibilityAction.triggered.connect(QMetaObject.Slot0 { columns.showColumnVisibilityDialog() })
        addAction(columnVisibilityAction)

        quickFilterBar.onItemsUpdated = { hasItems ->
            quickFiltersToolbar.setVisible(quickFiltersToolbarEnabled && hasItems)
        }
        installJournalToolbars(this)
        toolbarHost.setCentralWidget(tableView)
        layout.addWidget(toolbarHost, 1)

        tableView.setModel(tableModel)
        tableView.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        tableView.setSelectionMode(QAbstractItemView.SelectionMode.ExtendedSelection)
        tableView.setAlternatingRowColors(true)
        tableView.horizontalHeader()?.setStretchLastSection(true)
        val onHeaderClicked = { section: Int ->
            toggleJournalColumnSort(controller, section)
            tableModel.setRows(controller.journal.state.value.rows, controller)
            updateJournalSelectionSummary(this)
        }
        tableView.horizontalHeader()?.sectionClicked?.connect(QMetaObject.Slot1(onHeaderClicked))
        tableView.horizontalHeader()?.setSectionsMovable(true)
        tableView.horizontalHeader()?.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        tableView.verticalHeader()?.setVisible(false)
        tableView.setSortingEnabled(false)
        tableView.doubleClicked.connect(QMetaObject.Slot1<QModelIndex> { editSelectedJournalRow(this, isCopy = false) })
        tableView.selectionModel()?.currentChanged?.connect(
            QMetaObject.Slot2<QModelIndex, QModelIndex> { current, _ ->
                onSelectionChanged?.invoke(if (current.isValid) tableModel.rowAt(current.row()) else null)
            },
        )
        tableView.selectionModel()?.selectionChanged?.connect(
            QMetaObject.Slot2<QItemSelection, QItemSelection> { _, _ -> updateJournalSelectionSummary(this) },
        )

        columns =
            JournalGridColumns(
                owner = this,
                settingsGroup = settingsGroup,
                onHeaderClicked = onHeaderClicked,
                onDoubleClicked = { editSelectedJournalRow(this, isCopy = false) },
            )
        tableView.horizontalHeader()?.customContextMenuRequested?.connect(
            QMetaObject.Slot1<QPoint>(columns::onHeaderContextMenu),
        )
        columns.restoreHeaderAndPins()
        restoreJournalToolbarState(this)

        layout.addLayout(buildJournalFooterRow(this))
    }

    fun refreshData(selectOperationId: Long? = null) {
        if (!sortFilterRestored) {
            sortFilterRestored = true
            val qs = QSettings()
            (qs.value("$settingsGroup/sort") as? String)?.let { controller.journal.setSort(decodeSortCompact(it)) }
            (qs.value("$settingsGroup/reductionCurrencyId") as? String)?.toLongOrNull()?.let {
                controller.journal.setReductionCurrency(it)
            }
            (qs.value("$settingsGroup/filter") as? String)?.let { json ->
                runCatching { JournalFilterJson.decodeFromString(json) }.getOrNull()?.let(controller::applyFilter)
            }
        }
        val dictState = controller.dictionary.state.value
        rebuildJournalCurrencyCombo(
            currencyCombo,
            dictState.currencies,
            controller.journal.state.value.reductionCurrencyId,
        )
        val savedHScroll = tableView.horizontalScrollBar()?.value()
        tableModel.setRows(controller.journal.state.value.rows, controller)
        updateJournalFooter(this)
        if (selectOperationId == null || !selectAndCenterJournalOperation(this, selectOperationId, savedHScroll)) {
            onSelectionChanged?.invoke(null)
        }
    }

    override fun resizeEvent(event: QResizeEvent?) {
        super.resizeEvent(event)
        columns.updateFrozenGeometry()
    }

    fun saveNamedView() {
        val name = QInputDialog.getText(this, Strings.SAVE_VIEW, Strings.SAVE_VIEW_PROMPT)
        if (name.isNullOrBlank()) return
        settings.addOrReplaceSavedView(captureView(name.trim()))
        refreshJournalViewMenu(this)
    }

    fun showLoadViewDialog() {
        val dialog = LoadViewDialog(this, settings)
        if (dialog.exec() ==
            io.qt.widgets.QDialog.DialogCode.Accepted
                .value()
        ) {
            dialog.selectedView()?.let(::applyView)
        }
        refreshJournalViewMenu(this)
    }

    internal fun captureView(name: String): SavedView {
        val state = controller.journal.state.value
        val headerBytes = tableView.horizontalHeader()?.saveState()?.toArray() ?: ByteArray(0)
        return SavedView(
            name,
            headerBytes.toHeaderHex(),
            columns.pinnedColumns.map { it.name },
            encodeSortCompact(state.sort),
            state.reductionCurrencyId,
            JournalFilterJson.encodeToString(controller.filter.state.value.filter),
        )
    }

    internal fun applyView(view: SavedView) {
        tableView.horizontalHeader()?.restoreState(view.headerStateHex.fromHeaderHex())
        columns.pinnedColumns.clear()
        view.pinnedColumns.mapNotNullTo(
            columns.pinnedColumns,
        ) { name -> runCatching { JournalColumn.valueOf(name) }.getOrNull() }
        columns.refreshColumnVisibility()
        controller.journal.setSort(decodeSortCompact(view.sortEncoded))
        if (view.reductionCurrencyId != null) controller.journal.setReductionCurrency(view.reductionCurrencyId)
        runCatching { JournalFilterJson.decodeFromString(view.filterJson) }.getOrNull()?.let(controller::applyFilter)
        refreshData()
        onViewApplied?.invoke()
    }

    /** Wires the «Показывать панель информации» checkable entry in the «Вид» toolbar menu. */
    fun bindInformationPanel(
        isVisible: () -> Boolean,
        onToggle: (Boolean) -> Unit,
    ) {
        isInformationPanelVisible = isVisible
        onInformationPanelToggled = onToggle
        refreshJournalViewMenu(this)
    }

    /** Called from [MainWindow.closeEvent], alongside the window's own geometry/dock state. */
    fun persistState() {
        val qs = QSettings()
        columns.persistHeaderAndPins(qs)
        val state = controller.journal.state.value
        qs.setValue("$settingsGroup/sort", encodeSortCompact(state.sort))
        qs.setValue("$settingsGroup/reductionCurrencyId", state.reductionCurrencyId?.toString().orEmpty())
        qs.setValue("$settingsGroup/filter", JournalFilterJson.encodeToString(controller.filter.state.value.filter))
        qs.setValue("$settingsGroup/toolbarState", toolbarHost.saveState())
        qs.setValue("$settingsGroup/toolbar/quickFilters", quickFiltersToolbarEnabled)
    }
}

private fun restoreJournalToolbarState(grid: JournalGrid) {
    val qs = QSettings()
    val rawQuick = qs.value("journal/incomeExpense/toolbar/quickFilters")
    grid.quickFiltersToolbarEnabled =
        when (rawQuick) {
            is Boolean -> rawQuick
            is String -> rawQuick.toBooleanStrictOrNull() ?: true
            else -> true
        }
    (qs.value("journal/incomeExpense/toolbarState") as? QByteArray)?.let(grid.toolbarHost::restoreState)
    grid.viewToolbar.setVisible(true)
    grid.quickFiltersToolbar.setVisible(
        grid.quickFiltersToolbarEnabled && grid.quickFilterBar.buttonsByName.isNotEmpty(),
    )
}
