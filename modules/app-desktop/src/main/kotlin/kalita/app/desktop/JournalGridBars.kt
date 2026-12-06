// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.gui.QAction
import io.qt.gui.QKeySequence
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QSizePolicy
import io.qt.widgets.QToolBar
import kalita.core.JournalColumn
import kalita.core.JournalRow
import kalita.presentation.Formatter
import kalita.presentation.Strings

internal fun buildJournalFooterRow(grid: JournalGrid): QHBoxLayout {
    val footerRow = QHBoxLayout()
    footerRow.addWidget(QLabel("${Strings.AGG_SUM}: "))
    listOf(Strings.AGG_SUM, Strings.AGG_MIN, Strings.AGG_MAX, Strings.AGG_AVG, Strings.AGG_COUNT)
        .forEach(grid.aggCombo::addItem)
    grid.aggCombo.currentIndexChanged.connect(
        QMetaObject.Slot1<Int> { idx ->
            grid.controller.journal.setAggregateFunction(aggregateAtIndex(idx))
            updateJournalFooter(grid)
        },
    )
    footerRow.addWidget(grid.aggCombo)
    grid.footerLabel.setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Preferred)
    footerRow.addWidget(grid.footerLabel, 1)
    grid.selectedLabel.setVisible(false)
    grid.selectedLabel.setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Preferred)
    footerRow.addWidget(grid.selectedLabel, 1)
    footerRow.addWidget(grid.rowCountLabel)
    return footerRow
}

internal fun refreshJournalViewMenu(grid: JournalGrid) {
    grid.viewMenu.clear()
    grid.infoPanelAction = null
    grid.toolbarVisibilityActions.clear()
    if (grid.onInformationPanelToggled != null) {
        val toggleAction = grid.viewMenu.addAction(Strings.INFORMATION_PANEL_VISIBLE)
        toggleAction?.setCheckable(true)
        toggleAction?.setChecked(grid.isInformationPanelVisible?.invoke() ?: false)
        toggleAction?.toggled?.connect(QMetaObject.Slot1<Boolean> { grid.onInformationPanelToggled?.invoke(it) })
        grid.infoPanelAction = toggleAction
        grid.viewMenu.addSeparator()
    }
    addToolbarVisibilityMenuSection(grid)
    grid.viewMenu.addSeparator()
    grid.viewMenu.addAction(grid.columnVisibilityAction)
    grid.viewMenu.addSeparator()
    grid.viewMenu.addAction(Strings.SAVE_VIEW)?.also {
        it.setShortcut(QKeySequence("Alt+S"))
        it.triggered.connect(QMetaObject.Slot0 { grid.saveNamedView() })
    }
    grid.viewMenu.addAction(Strings.LOAD_VIEW)?.also {
        it.setShortcut(QKeySequence("Alt+L"))
        it.triggered.connect(QMetaObject.Slot0 { grid.showLoadViewDialog() })
    }
    val views = grid.settings.savedViews
    if (views.isNotEmpty()) {
        grid.viewMenu.addSeparator()
        for (v in views) {
            grid.viewMenu
                .addAction(v.name)
                ?.triggered
                ?.connect(QMetaObject.Slot0 { grid.applyView(v) })
        }
    }
}

private fun addToolbarVisibilityMenuSection(grid: JournalGrid) {
    grid.viewMenu.addAction(Strings.TOOLBARS_SECTION)?.setEnabled(false)
    addToolbarCheckAction(grid, grid.opsToolbar, Strings.TOOLBAR_OPS) { checked ->
        grid.opsToolbar.setVisible(checked)
    }
    addToolbarCheckAction(grid, grid.currencyToolbar, Strings.TOOLBAR_CURRENCY) { checked ->
        grid.currencyToolbar.setVisible(checked)
    }
    addToolbarCheckAction(grid, grid.searchToolbar, Strings.TOOLBAR_SEARCH) { checked ->
        grid.searchToolbar.setVisible(checked)
    }
    addToolbarCheckAction(grid, grid.quickFiltersToolbar, Strings.TOOLBAR_QUICK_FILTERS) { checked ->
        grid.quickFiltersToolbarEnabled = checked
        grid.quickFiltersToolbar.setVisible(checked && grid.quickFilterBar.buttonsByName.isNotEmpty())
    }
    grid.viewMenu.addAction(Strings.TOOLBAR_VIEW_LOCKED)?.apply {
        setCheckable(true)
        setChecked(true)
        setEnabled(false)
    }
}

private fun addToolbarCheckAction(
    grid: JournalGrid,
    toolbar: QToolBar,
    label: String,
    onToggle: (Boolean) -> Unit,
) {
    val action = grid.viewMenu.addAction(label) ?: return
    action.setCheckable(true)
    val initialChecked =
        if (toolbar === grid.quickFiltersToolbar) grid.quickFiltersToolbarEnabled else !toolbar.isHidden
    action.setChecked(initialChecked)
    action.toggled.connect(QMetaObject.Slot1<Boolean> { checked -> onToggle(checked) })
    grid.toolbarVisibilityActions[toolbar.objectName()] = action
}

internal fun syncJournalViewMenuChecks(grid: JournalGrid) {
    val infoAction = grid.infoPanelAction
    val infoVisible = grid.isInformationPanelVisible?.invoke()
    if (infoAction != null && infoVisible != null) {
        setCheckedSilently(infoAction, infoVisible)
    }
    grid.toolbarVisibilityActions[grid.opsToolbar.objectName()]?.let {
        setCheckedSilently(it, !grid.opsToolbar.isHidden)
    }
    grid.toolbarVisibilityActions[grid.currencyToolbar.objectName()]?.let {
        setCheckedSilently(it, !grid.currencyToolbar.isHidden)
    }
    grid.toolbarVisibilityActions[grid.searchToolbar.objectName()]?.let {
        setCheckedSilently(it, !grid.searchToolbar.isHidden)
    }
    grid.toolbarVisibilityActions[grid.quickFiltersToolbar.objectName()]?.let {
        setCheckedSilently(it, grid.quickFiltersToolbarEnabled)
    }
}

private fun setCheckedSilently(
    action: QAction,
    checked: Boolean,
) {
    action.blockSignals(true)
    action.setChecked(checked)
    action.blockSignals(false)
}

internal fun updateJournalFooter(grid: JournalGrid) {
    val state = grid.controller.journal.state.value
    val amtStr = state.footerAmount?.let { Formatter.amount(it) } ?: "—"
    val convStr = state.footerConvertedAmount?.let { Formatter.amount(it) } ?: "—"
    grid.footerLabel.setText(
        "  ${Strings.AMOUNT}: $amtStr  |  ${Strings.columnName(JournalColumn.ConvertedAmount)}: $convStr",
    )
    grid.rowCountLabel.setText("${Strings.ROW_COUNT_PREFIX}${state.rows.size}")
    updateJournalSelectionSummary(grid)
}

internal fun updateJournalSelectionSummary(grid: JournalGrid) {
    val text = formatSelectedSummary(selectedJournalRows(grid))
    grid.selectedLabel.setText(text)
    grid.selectedLabel.setVisible(text.isNotEmpty())
}

internal fun selectedJournalRows(grid: JournalGrid): List<JournalRow> =
    grid.tableView
        .selectionModel()
        ?.selectedRows()
        ?.mapNotNull { grid.tableModel.rowAt(it.row()) }
        .orEmpty()

internal fun editSelectedJournalRow(
    grid: JournalGrid,
    isCopy: Boolean,
) {
    openEditOrCopyDialog(grid, grid.controller, selectedJournalRows(grid).firstOrNull(), isCopy) { opId ->
        grid.refreshData(selectOperationId = opId)
    }
}
