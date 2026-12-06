// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QItemSelectionModel
import io.qt.core.Qt
import io.qt.gui.QGuiApplication
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QComboBox
import io.qt.widgets.QInputDialog
import io.qt.widgets.QLineEdit
import io.qt.widgets.QMessageBox
import io.qt.widgets.QWidget
import kalita.core.Aggregate
import kalita.core.Currency
import kalita.core.JournalRow
import kalita.core.Operation
import kalita.core.OperationDraft
import kalita.core.SortKey
import kalita.presentation.JournalRowFormatter
import kalita.presentation.Strings

internal fun Operation.toOperationDraft(): OperationDraft =
    OperationDraft(
        date = date,
        amount = amount,
        currencyId = currencyId,
        budgetItemId = budgetItemId,
        typeId = typeId,
        comment = comment,
        counterpartyId = counterpartyId,
        accountFrom = accountFrom,
        accountTo = accountTo,
    )

internal fun openEditOrCopyDialog(
    parent: QWidget,
    controller: AppController,
    selectedRow: JournalRow?,
    isCopy: Boolean,
    onSaved: (Long?) -> Unit,
) {
    val op = selectedRow?.operation ?: return
    controller.operationForm.editOperation(op.toOperationDraft())
    val title = if (isCopy) Strings.COPY_OPERATION else Strings.EDIT_OPERATION
    val editId = if (isCopy) null else op.id
    val dialog = OperationFormDialog(parent, controller, title, editId = editId)
    if (dialog.exec() != 0) onSaved(dialog.savedOperationId)
}

/**
 * Selects [operationId] in [grid] and scrolls it into the vertical center of the visible area,
 * preserving the current horizontal scroll position. Returns `false` if the row is filtered out.
 */
internal fun selectAndCenterJournalOperation(
    grid: JournalGrid,
    operationId: Long,
    savedHScroll: Int? = null,
): Boolean {
    val rowIndex =
        grid.controller.journal.state.value.rows
            .indexOfFirst { it.operation.id == operationId }
    if (rowIndex < 0) return false
    val visibleCol = JOURNAL_COLUMNS.indices.firstOrNull { !grid.tableView.isColumnHidden(it) } ?: 0
    val index = grid.tableModel.index(rowIndex, visibleCol)
    val flags =
        QItemSelectionModel.SelectionFlags(
            QItemSelectionModel.SelectionFlag.ClearAndSelect.value() or
                QItemSelectionModel.SelectionFlag.Rows.value(),
        )
    grid.tableView.selectionModel()?.setCurrentIndex(index, flags)
    grid.tableView.scrollTo(index, QAbstractItemView.ScrollHint.PositionAtCenter)
    val hBar = grid.tableView.horizontalScrollBar()
    if (savedHScroll != null && hBar != null && hBar.value() != savedHScroll) {
        hBar.setValue(savedHScroll)
    }
    return true
}

internal fun deleteOrRestoreSelectedRows(
    parent: QWidget,
    controller: AppController,
    rows: List<JournalRow>,
    delete: Boolean,
    onDone: () -> Unit,
) {
    val targets = rows.filter { it.operation.deleted != delete }
    val confirmed =
        targets.isNotEmpty() &&
            (
                !delete ||
                    QMessageBox.question(
                        parent,
                        Strings.CONFIRM_DELETE_TITLE,
                        Strings.confirmDeleteOperations(targets.size),
                    ) == QMessageBox.StandardButton.Yes
            )
    if (!confirmed) return
    val ids = targets.map { it.operation.id }
    val result = if (delete) controller.softDeleteOperations(ids) else controller.restoreOperations(ids)
    showSubmitOutcome(parent, result, onDone)
}

internal fun toggleJournalColumnSort(
    controller: AppController,
    section: Int,
) {
    val column = JOURNAL_COLUMNS.getOrNull(section) ?: return
    val shift = QGuiApplication.keyboardModifiers().testFlag(Qt.KeyboardModifier.ShiftModifier)
    val current = controller.journal.state.value.sort
    val existingIndex = current.indexOfFirst { it.column == column }
    val newSort =
        when {
            shift && existingIndex >= 0 ->
                current.toMutableList().also {
                    it[existingIndex] = it[existingIndex].copy(descending = !it[existingIndex].descending)
                }
            shift -> current + SortKey(column)
            existingIndex == 0 && current.size == 1 -> listOf(SortKey(column, descending = !current[0].descending))
            else -> listOf(SortKey(column))
        }
    controller.journal.setSort(newSort)
}

internal fun findNextJournalMatch(
    grid: JournalGrid,
    lastSearchTerm: String?,
    promptNewTerm: Boolean,
): String? {
    val term =
        if (promptNewTerm) {
            QInputDialog
                .getText(
                    grid,
                    Strings.FIND,
                    Strings.FIND_PROMPT,
                    QLineEdit.EchoMode.Normal,
                    lastSearchTerm.orEmpty(),
                )?.takeIf { it.isNotBlank() }
        } else {
            lastSearchTerm
        }
    val rows = grid.controller.journal.state.value.rows
    val dataset = (grid.controller.state.value as? AppState.Ready)?.dataset
    if (term != null && rows.isNotEmpty() && dataset != null) {
        val fromRow = grid.tableView.currentIndex().row() + 1
        val n = rows.size
        val matched =
            (0 until n)
                .map { ((fromRow + it) % n + n) % n }
                .firstOrNull { JournalRowFormatter.allText(dataset, rows[it]).contains(term, ignoreCase = true) }
        if (matched != null) {
            grid.tableView.selectRow(matched)
            grid.tableView.scrollTo(grid.tableModel.index(matched, 0))
        } else {
            QMessageBox.information(grid, Strings.FIND, Strings.FIND_NOT_FOUND)
        }
    }
    return term ?: lastSearchTerm
}

internal fun rebuildJournalCurrencyCombo(
    combo: QComboBox,
    currencies: List<Currency>,
    reductionCurrencyId: Long?,
) {
    val current = combo.currentIndex()
    combo.blockSignals(true)
    combo.clear()
    for (c in currencies) {
        combo.addItem(c.name ?: "id:${c.id}")
    }
    val idx = currencies.indexOfFirst { it.id == reductionCurrencyId }
    if (idx >= 0) {
        combo.setCurrentIndex(idx)
    } else if (current in 0 until combo.count()) {
        combo.setCurrentIndex(current)
    }
    combo.blockSignals(false)
}

internal fun aggregateAtIndex(index: Int): Aggregate =
    listOf(Aggregate.Sum, Aggregate.Min, Aggregate.Max, Aggregate.Average, Aggregate.Count)
        .getOrElse(index) { Aggregate.Sum }
