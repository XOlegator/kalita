// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QModelIndex
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QPushButton
import io.qt.widgets.QTreeView
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.BudgetTree
import kalita.presentation.Strings

/**
 * Budget item tree field. In [OperationFormDialog] (the approved mockups of 2026-12-08) it shows
 * every branch — «Приход», «Расход», «Перемещение» — from the moment the dialog opens, with
 * "＋"/"−" expand boxes ([PlusMinusTreeStyle], the original X-Cash look), so a статья is picked
 * first and the operation type follows it: picking a статья invokes [onTypeSuggested] with the
 * type bound to the picked item's root branch (`TypeOper.GroupBudget_ID`), and the dialog
 * switches its type combo — the mockups' "тип подставился автоматически по выбранной статье".
 *
 * [ReceiptReviewSupport]'s receipt-line picker passes [restrictToBranch] instead: a receipt line
 * is always an expense, so there the tree stays scoped to the one branch it was narrowed to
 * (the behavior this field had everywhere before 2026-12-08), with no type suggestions.
 *
 * Shared by both: single-selection semantics (one статья per operation), the «Без статьи» clear
 * button, and the fixed статья of the transfer type ([setTypeRoot]'s [fixedId],
 * `TypeOper.GroupBudget_ID` of a transfer — X-Cash stores it on the row itself).
 */
class BudgetItemPicker(
    private val controller: AppController,
    private val restrictToBranch: Boolean = false,
) : QWidget() {
    private val treeModel = BudgetTreeModel()
    internal val treeView = QTreeView()
    private val clearButton = QPushButton(Strings.BUDGET_ITEM_CLEAR)
    private val expandStyle = PlusMinusTreeStyle()
    private var typeRootId: Long? = null
    private var fixedItemId: Long? = null

    /** Suggests the operation type bound to the branch of the just-picked статья. */
    var onTypeSuggested: ((Long) -> Unit)? = null

    /** While true, programmatic selection changes must not count as the person's own pick. */
    private var suppressSuggest = false

    var selectedId: Long?
        get() {
            fixedItemId?.let { return it }
            val index = treeView.currentIndex()
            return if (index.isValid) treeModel.itemAt(index)?.id else null
        }
        set(value) {
            suppressSuggest = true
            try {
                val itemId = fixedItemId ?: value
                if (itemId == null) {
                    treeView.clearSelection()
                    treeView.setCurrentIndex(QModelIndex())
                    return
                }
                val path = treeModel.indexPath(itemId)
                if (path.isEmpty()) return
                for (index in path.dropLast(1)) treeView.expand(index)
                treeView.setCurrentIndex(path.last())
                treeView.scrollTo(path.last())
            } finally {
                suppressSuggest = false
            }
        }

    init {
        val layout = QVBoxLayout(this)
        layout.setContentsMargins(0, 0, 0, 0)

        treeView.setModel(treeModel)
        treeView.setHeaderHidden(true)
        treeView.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        treeView.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        treeView.setStyle(expandStyle)
        layout.addWidget(treeView, 1)

        clearButton.clicked.connect(QMetaObject.Slot1 { selectedId = null })
        layout.addWidget(clearButton)

        treeView.selectionModel()?.currentChanged?.connect(
            QMetaObject.Slot2 { current: QModelIndex, _: QModelIndex ->
                if (!suppressSuggest && current.isValid) suggestTypeFor(current)
            },
        )

        val dict = controller.dictionary.state.value
        treeModel.setTree(dict.budgetTree, typeRootId, dict.operationTypes)
    }

    /**
     * The transfer type pins its own budget item ([fixedId]) — the field then shows and picks
     * just that item, exactly as before. Otherwise, in the operation form's own mode the whole
     * tree stays on screen and the picked статья survives a type switch, since branches are no
     * longer hidden; with [restrictToBranch] the tree follows [rootId]'s subtree, resetting the
     * pick when it falls outside the new branch, same as the original X-Cash dialog.
     */
    fun setTypeRoot(
        rootId: Long?,
        fixedId: Long? = null,
    ) {
        when {
            fixedId != null -> pinFixedItem(fixedId)
            restrictToBranch -> rescopeBranch(rootId)
            fixedItemId != null -> unpinFixedItem()
        }
    }

    /** The transfer type: the whole field collapses to its single pinned статья. */
    private fun pinFixedItem(fixedId: Long) {
        if (fixedId == fixedItemId) return
        val dict = controller.dictionary.state.value
        fixedItemId = fixedId
        treeModel.setTree(
            BudgetTree(listOfNotNull(dict.budgetTree.item(fixedId))),
            operationTypes = dict.operationTypes,
        )
        clearButton.setVisible(false)
        selectedId = fixedId
    }

    /** [restrictToBranch] mode: the tree follows the type's branch, keeping a pick that survives it. */
    private fun rescopeBranch(rootId: Long?) {
        if (rootId == typeRootId && fixedItemId == null) return
        val previous = selectedId.takeIf { fixedItemId == null }
        val dict = controller.dictionary.state.value
        typeRootId = rootId
        fixedItemId = null
        treeModel.setTree(dict.budgetTree, rootId, dict.operationTypes)
        clearButton.setVisible(true)
        selectedId = previous
    }

    /** Leaving the transfer type: back to the full tree, nothing picked. */
    private fun unpinFixedItem() {
        val dict = controller.dictionary.state.value
        typeRootId = null
        fixedItemId = null
        clearButton.setVisible(true)
        treeModel.setTree(dict.budgetTree, operationTypes = dict.operationTypes)
        selectedId = null
    }

    /** The mockups' rule: a picked статья carries its branch's operation type with it. */
    private fun suggestTypeFor(index: QModelIndex) {
        val suggestedTypeId =
            treeModel.itemAt(index)?.let { item ->
                val tree = controller.dictionary.state.value.budgetTree
                val rootId = tree.path(item.id).firstOrNull()?.id
                val type =
                    controller.dictionary.state.value.operationTypes
                        .firstOrNull { !it.deleted && it.budgetRootId == rootId }
                type?.id
            }
        if (suggestedTypeId != null) onTypeSuggested?.invoke(suggestedTypeId)
    }
}
