// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.gui.QKeySequence
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QSizePolicy
import io.qt.widgets.QToolBar
import io.qt.widgets.QToolButton
import kalita.core.JournalColumn
import kalita.core.JournalRow
import kalita.presentation.Formatter
import kalita.presentation.Strings

internal fun buildJournalToolbar(grid: JournalGrid): QToolBar {
    val toolbar = QToolBar()
    toolbar.addToolbarAction(Strings.ADD, "Insert") {
        grid.controller.operationForm.newOperation()
        val dialog = OperationFormDialog(grid, grid.controller, Strings.NEW_OPERATION)
        if (dialog.exec() != 0) grid.refreshData(selectOperationId = dialog.savedOperationId)
    }
    toolbar.addToolbarAction(Strings.EDIT, "Ctrl+Return") { editSelectedJournalRow(grid, isCopy = false) }
    toolbar.addToolbarAction(Strings.COPY) { editSelectedJournalRow(grid, isCopy = true) }
    toolbar.addToolbarAction(Strings.DELETE, "Ctrl+Delete") {
        deleteOrRestoreSelectedRows(grid, grid.controller, selectedJournalRows(grid), delete = true, grid::refreshData)
    }
    toolbar.addToolbarAction(Strings.RESTORE) {
        deleteOrRestoreSelectedRows(
            grid,
            grid.controller,
            selectedJournalRows(grid),
            delete = false,
            grid::refreshData,
        )
    }
    toolbar.addSeparator()
    toolbar.addAction(Strings.SHOW_DELETED)?.also { action ->
        action.setCheckable(true)
        action.setShortcut(QKeySequence("Ctrl+Shift+D"))
        action.toggled.connect(
            QMetaObject.Slot1<Boolean> { show ->
                grid.controller.journal.setShowDeleted(show)
                grid.tableModel.setRows(grid.controller.journal.state.value.rows, grid.controller)
                updateJournalFooter(grid)
            },
        )
    }
    toolbar.addSeparator()
    addJournalCurrencySelector(grid, toolbar)
    addJournalSearchAndViewItems(grid, toolbar)
    return toolbar
}

private fun addJournalCurrencySelector(
    grid: JournalGrid,
    toolbar: QToolBar,
) {
    toolbar.addWidget(QLabel("${Strings.REDUCTION_CURRENCY}: "))
    grid.currencyCombo.currentIndexChanged.connect(
        QMetaObject.Slot1<Int> { index ->
            val currencyId =
                grid.controller.dictionary.state.value.currencies
                    .getOrNull(index)
                    ?.id
            if (currencyId != null) {
                grid.controller.journal.setReductionCurrency(currencyId)
                grid.controller.saldo.setReductionCurrency(currencyId)
                grid.tableModel.setRows(grid.controller.journal.state.value.rows, grid.controller)
                updateJournalFooter(grid)
            }
        },
    )
    toolbar.addWidget(grid.currencyCombo)
    toolbar.addSeparator()
}

private fun addJournalSearchAndViewItems(
    grid: JournalGrid,
    toolbar: QToolBar,
) {
    toolbar.addToolbarAction(Strings.FIND, "Ctrl+F") {
        grid.lastSearchTerm = findNextJournalMatch(grid, grid.lastSearchTerm, promptNewTerm = true)
    }
    toolbar.addToolbarAction(Strings.FIND_NEXT, "F3") {
        grid.lastSearchTerm = findNextJournalMatch(grid, grid.lastSearchTerm, promptNewTerm = false)
    }
    grid.textFilterField.setPlaceholderText(Strings.SUBSTRING_FILTER_PLACEHOLDER)
    grid.textFilterField.setClearButtonEnabled(true)
    grid.textFilterField.textChanged.connect(
        QMetaObject.Slot1<String> { text ->
            grid.controller.journal.setTextFilter(text)
            grid.tableModel.setRows(grid.controller.journal.state.value.rows, grid.controller)
            updateJournalFooter(grid)
        },
    )
    toolbar.addWidget(grid.textFilterField)
    toolbar.addSeparator()
    toolbar.addToolbarAction(Strings.COLUMN_VISIBILITY, "Ctrl+D") { grid.columns.showColumnVisibilityDialog() }
    grid.viewButton.setText(Strings.VIEW)
    grid.viewButton.setPopupMode(QToolButton.ToolButtonPopupMode.InstantPopup)
    grid.viewButton.setMenu(grid.viewMenu)
    grid.viewMenu.aboutToShow.connect(
        QMetaObject.Slot0 {
            val action = grid.infoPanelAction
            val visible = grid.isInformationPanelVisible?.invoke()
            if (action != null && visible != null) {
                action.blockSignals(true)
                action.setChecked(visible)
                action.blockSignals(false)
            }
        },
    )
    refreshJournalViewMenu(grid)
    toolbar.addWidget(grid.viewButton)
}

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
    if (grid.onInformationPanelToggled != null) {
        val toggleAction = grid.viewMenu.addAction(Strings.INFORMATION_PANEL_VISIBLE)
        toggleAction?.setCheckable(true)
        toggleAction?.setChecked(grid.isInformationPanelVisible?.invoke() ?: false)
        toggleAction?.toggled?.connect(QMetaObject.Slot1<Boolean> { grid.onInformationPanelToggled?.invoke(it) })
        grid.infoPanelAction = toggleAction
        grid.viewMenu.addSeparator()
    }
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
