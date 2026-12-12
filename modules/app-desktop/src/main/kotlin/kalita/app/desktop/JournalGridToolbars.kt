// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QSize
import io.qt.core.Qt
import io.qt.gui.QAction
import io.qt.gui.QColor
import io.qt.gui.QKeySequence
import io.qt.widgets.QLabel
import io.qt.widgets.QMainWindow
import io.qt.widgets.QSizePolicy
import io.qt.widgets.QToolBar
import io.qt.widgets.QToolButton
import kalita.presentation.Strings

private const val TOOLBAR_ICON_SIZE = 18
private const val TOOLBAR_MIN_WIDTH = 120

/**
 * Embedded [QMainWindow] hosting the journal's 5 independently movable/multi-row [QToolBar]s
 * above [JournalGrid.tableView], while clamping horizontal minimumSizeHint so narrow docks work.
 */
internal class JournalToolbarHost : QMainWindow() {
    init {
        setAnimated(false)
        setDockNestingEnabled(false)
        setContextMenuPolicy(Qt.ContextMenuPolicy.NoContextMenu)
        setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Expanding)
    }

    override fun minimumSizeHint(): QSize = QSize(TOOLBAR_MIN_WIDTH, super.minimumSizeHint().height())
}

/** Creates and registers the 5 movable toolbars on [JournalGrid.toolbarHost]. */
internal fun installJournalToolbars(grid: JournalGrid) {
    val host = grid.toolbarHost
    val toolbars =
        listOf(
            buildOpsToolbar(grid),
            buildCurrencyToolbar(grid),
            buildSearchToolbar(grid),
            buildQuickFiltersToolbar(grid),
            buildViewToolbar(grid),
        )
    for (toolbar in toolbars) {
        toolbar.setParent(host)
        toolbar.setMovable(true)
        toolbar.setFloatable(false)
        toolbar.setAllowedAreas(Qt.ToolBarArea.TopToolBarArea)
        toolbar.setIconSize(QSize(TOOLBAR_ICON_SIZE, TOOLBAR_ICON_SIZE))
        host.addToolBar(Qt.ToolBarArea.TopToolBarArea, toolbar)
    }
    grid.viewToolbar.toggleViewAction()?.setEnabled(false)
}

private fun buildOpsToolbar(grid: JournalGrid): QToolBar {
    val toolbar = grid.opsToolbar
    toolbar.setObjectName("journal/opsToolbar")
    toolbar.setWindowTitle(Strings.TOOLBAR_OPS)
    toolbar.setToolButtonStyle(Qt.ToolButtonStyle.ToolButtonIconOnly)

    addOpsAction(toolbar, "add_circle", Strings.ADD, "Insert") {
        grid.controller.operationForm.newOperation()
        val dialog = OperationFormDialog(grid, grid.controller, Strings.NEW_OPERATION)
        if (dialog.exec() != 0) grid.refreshData(selectOperationId = dialog.savedOperationId)
    }?.let { addAction ->
        addAction.setIcon(MaterialIcons.icon("add_circle", QColor(accentButtonTextColor())))
        (toolbar.widgetForAction(addAction) as? QToolButton)?.applyAccentButtonStyle()
    }
    addOpsAction(toolbar, "edit_document", Strings.EDIT, "Ctrl+Return") {
        editSelectedJournalRow(grid, isCopy = false)
    }
    addOpsAction(toolbar, "stack", Strings.COPY) {
        editSelectedJournalRow(grid, isCopy = true)
    }
    addOpsAction(toolbar, "delete_forever", Strings.DELETE, "Ctrl+Delete") {
        deleteOrRestoreSelectedRows(grid, grid.controller, selectedJournalRows(grid), delete = true, grid::refreshData)
    }
    addOpsAction(toolbar, "restore_from_trash", Strings.RESTORE) {
        deleteOrRestoreSelectedRows(
            grid,
            grid.controller,
            selectedJournalRows(grid),
            delete = false,
            grid::refreshData,
        )
    }
    toolbar.addAction(MaterialIcons.icon("visibility"), Strings.SHOW_DELETED)?.also { action ->
        action.setCheckable(true)
        action.setShortcut(QKeySequence("Ctrl+Shift+D"))
        action.setToolTip("${Strings.SHOW_DELETED} (Ctrl+Shift+D)")
        action.toggled.connect(
            QMetaObject.Slot1<Boolean> { show ->
                grid.controller.journal.setShowDeleted(show)
                grid.tableModel.setRows(grid.controller.journal.state.value.rows, grid.controller)
                updateJournalFooter(grid)
            },
        )
    }
    return toolbar
}

private fun addOpsAction(
    toolbar: QToolBar,
    iconId: String,
    label: String,
    shortcut: String? = null,
    onTriggered: () -> Unit,
): QAction? =
    toolbar.addAction(MaterialIcons.icon(iconId), label)?.also { action ->
        if (shortcut != null) {
            action.setShortcut(QKeySequence(shortcut))
            action.setToolTip("$label ($shortcut)")
        } else {
            action.setToolTip(label)
        }
        action.triggered.connect(QMetaObject.Slot0 { onTriggered() })
    }

private fun buildCurrencyToolbar(grid: JournalGrid): QToolBar {
    val toolbar = grid.currencyToolbar
    toolbar.setObjectName("journal/currencyToolbar")
    toolbar.setWindowTitle(Strings.TOOLBAR_CURRENCY)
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
    return toolbar
}

private fun buildSearchToolbar(grid: JournalGrid): QToolBar {
    val toolbar = grid.searchToolbar
    toolbar.setObjectName("journal/searchToolbar")
    toolbar.setWindowTitle(Strings.TOOLBAR_SEARCH)
    toolbar.setToolButtonStyle(Qt.ToolButtonStyle.ToolButtonTextOnly)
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
    return toolbar
}

private fun buildQuickFiltersToolbar(grid: JournalGrid): QToolBar {
    val toolbar = grid.quickFiltersToolbar
    toolbar.setObjectName("journal/quickFiltersToolbar")
    toolbar.setWindowTitle(Strings.TOOLBAR_QUICK_FILTERS)
    toolbar.addWidget(grid.quickFilterBar)
    toolbar.setVisible(false)
    return toolbar
}

private fun buildViewToolbar(grid: JournalGrid): QToolBar {
    val toolbar = grid.viewToolbar
    toolbar.setObjectName("journal/viewToolbar")
    toolbar.setWindowTitle(Strings.VIEW)
    grid.viewButton.setText(Strings.VIEW)
    grid.viewButton.setPopupMode(QToolButton.ToolButtonPopupMode.InstantPopup)
    grid.viewButton.setMenu(grid.viewMenu)
    grid.viewMenu.aboutToShow.connect(QMetaObject.Slot0 { syncJournalViewMenuChecks(grid) })
    refreshJournalViewMenu(grid)
    toolbar.addWidget(grid.viewButton)
    return toolbar
}
