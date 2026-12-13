// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QModelIndex
import io.qt.core.QSettings
import io.qt.gui.QAction
import io.qt.gui.QKeySequence
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QInputDialog
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QMessageBox
import io.qt.widgets.QToolBar
import io.qt.widgets.QTreeView
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.BudgetItem
import kalita.presentation.DesktopStrings
import kalita.presentation.DictKind
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult

/**
 * Browser for the budget item tree (dev_plan.md §5.4, FR-11): tree view with add, add sublevel,
 * edit, delete/restore, move up/down, cut/paste operations.
 */
class BudgetTreeBrowser(
    private val controller: AppController,
    parent: QWidget? = null,
) : QWidget(parent) {
    private val treeModel = BudgetTreeModel()
    private val treeView = QTreeView()
    private val searchField = QLineEdit()
    private val showDeletedAction: QAction
    private val infoLabel = QLabel()
    private var cutItemId: Long? = null

    init {
        val layout = QVBoxLayout(this)
        layout.setContentsMargins(0, 0, 0, 0)

        val toolbar = QToolBar()
        toolbar.addToolbarAction(Strings.ADD, QKeySequence(QKeySequence.StandardKey.InsertLineSeparator).toString()) {
            onAdd()
        }
        toolbar.addToolbarAction(Strings.ADD_SUBLEVEL) { onAddSublevel() }
        toolbar.addSeparator()
        toolbar.addToolbarAction(Strings.MOVE_UP, "Ctrl+Up") {
            selectedItem()?.let { handleResult(controller.moveBudgetItemUp(it.id)) }
        }
        toolbar.addToolbarAction(Strings.MOVE_DOWN, "Ctrl+Down") {
            selectedItem()?.let { handleResult(controller.moveBudgetItemDown(it.id)) }
        }
        toolbar.addSeparator()
        toolbar.addToolbarAction(Strings.EDIT, "Ctrl+Return") { onEdit() }
        toolbar.addToolbarAction(Strings.DELETE, "Ctrl+Delete") { onDelete() }
        toolbar.addToolbarAction(Strings.RESTORE) {
            selectedItem()?.takeIf { it.deleted }?.let { handleResult(controller.restoreBudgetItem(it.id)) }
        }
        toolbar.addSeparator()
        toolbar.addToolbarAction(Strings.CUT, "Ctrl+X") { cutItemId = selectedItem()?.id }
        toolbar.addToolbarAction(Strings.PASTE, "Ctrl+V") { pasteCut(selectedItem()?.id) }
        toolbar.addToolbarAction(Strings.PASTE_TO_ROOT, "Ctrl+Alt+V") { pasteCut(null) }
        toolbar.addSeparator()

        showDeletedAction =
            requireNotNull(toolbar.addAction(Strings.SHOW_DELETED)).also { action ->
                action.setCheckable(true)
                action.setShortcut(QKeySequence("Ctrl+Shift+D"))
                action.toggled.connect(
                    QMetaObject.Slot1 { show: Boolean ->
                        controller.dictionary.setShowDeleted(show)
                        refreshData()
                    },
                )
            }
        layout.addWidget(toolbar)

        searchField.setPlaceholderText(Strings.SEARCH)
        searchField.setClearButtonEnabled(true)
        searchField.textChanged.connect(
            QMetaObject.Slot1 { text: String ->
                controller.dictionary.setSearchQuery(text)
                refreshData()
            },
        )
        layout.addWidget(searchField)

        treeView.setModel(treeModel)
        treeView.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        treeView.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        treeView.setAlternatingRowColors(true)
        treeView.header()?.setStretchLastSection(true)
        treeView.doubleClicked.connect(QMetaObject.Slot1 { _: QModelIndex -> onEdit() })
        treeView.selectionModel()?.currentChanged?.connect(
            QMetaObject.Slot2 { _: QModelIndex, _: QModelIndex -> updateInfo() },
        )
        layout.addWidget(treeView, 1)

        infoLabel.setWordWrap(true)
        layout.addWidget(infoLabel)

        treeView.header()?.restoreFrom(QSettings(), "dictionary/BudgetItems/header")
        refreshData()
    }

    /** Column order/width persistence (FR-42), called from [MainWindow.closeEvent]. */
    fun persistHeaderState() {
        treeView.header()?.persistTo(QSettings(), "dictionary/BudgetItems/header")
    }

    fun refreshData() {
        val dict = controller.dictionary.state.value
        treeModel.setTree(dict.budgetTree, operationTypes = dict.operationTypes)
        treeView.expandAll()
        updateInfo()
    }

    private fun selectedItem(): BudgetItem? {
        val index = treeView.currentIndex()
        return if (index.isValid) treeModel.itemAt(index) else null
    }

    private fun onAdd() {
        val parentId = selectedItem()?.parentId
        val name = QInputDialog.getText(this, Strings.ADD, "${Strings.NAME}:")
        if (name.isNullOrBlank()) return
        handleResult(controller.addBudgetItem(parentId, name.trim()))
    }

    private fun onAddSublevel() {
        val selected = selectedItem() ?: return
        val name = QInputDialog.getText(this, Strings.ADD_SUBLEVEL, "${Strings.NAME}:")
        if (name.isNullOrBlank()) return
        handleResult(controller.addBudgetItem(selected.id, name.trim()))
    }

    private fun onEdit() {
        val item = selectedItem() ?: return
        val name =
            QInputDialog.getText(
                this,
                Strings.EDIT,
                "${Strings.NAME}:",
                QLineEdit.EchoMode.Normal,
                item.name.orEmpty(),
            )
        if (name.isNullOrBlank()) return
        handleResult(controller.updateBudgetItem(item.id, name.trim()))
    }

    private fun onDelete() {
        val item = selectedItem()?.takeIf { !it.deleted } ?: return
        val refCount = controller.dictionary.operationReferenceCount(DictKind.BudgetItem, item.id)
        val message =
            if (refCount > 0) {
                Strings.confirmDeleteWithRefs(item.name ?: "?", refCount)
            } else {
                Strings.confirmDelete(item.name ?: "?")
            }
        val answer = QMessageBox.question(this, Strings.CONFIRM_DELETE_TITLE, message)
        if (answer != QMessageBox.StandardButton.Yes) return
        handleResult(controller.softDeleteBudgetItem(item.id))
    }

    private fun pasteCut(targetId: Long?) {
        val srcId = cutItemId ?: return
        cutItemId = null
        handleResult(controller.moveBudgetItem(srcId, targetId))
    }

    private fun updateInfo() {
        val item = selectedItem()
        if (item == null) {
            infoLabel.setText("")
            return
        }
        val tree = controller.dictionary.state.value.budgetTree
        val path = tree.path(item.id).mapNotNull { it.name }.joinToString(" → ")
        val deleted = if (item.deleted) DesktopStrings.DELETED_BADGE else ""
        infoLabel.setText("$path$deleted (id: ${item.id})")
    }

    private fun handleResult(result: SubmitResult) {
        showSubmitOutcome(this, result, ::refreshData)
    }
}
