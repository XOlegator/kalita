// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.widgets.QComboBox
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QPushButton
import io.qt.widgets.QTableWidget
import kalita.agent.api.ReceiptCategoryRule
import kalita.agent.api.ReceiptDictionaryEntry
import kalita.agent.api.budgetPath
import kalita.core.BudgetItem
import kalita.core.Dataset
import kalita.presentation.ReceiptStrings
import kalita.presentation.Strings

internal fun configureCategorizationTable(
    table: QTableWidget,
    headers: List<String>,
) {
    table.setHorizontalHeaderLabels(headers)
    table.verticalHeader()?.setVisible(false)
    table.horizontalHeader()?.setStretchLastSection(true)
}

internal fun addCategorizationButton(
    layout: QHBoxLayout,
    text: String,
    action: () -> Unit,
) {
    val button = QPushButton(text)
    button.clicked.connect(QMetaObject.Slot0 { action() })
    layout.addWidget(button)
}

internal fun buildReceiptBudgetItemCombo(
    dataset: Dataset,
    expenseItems: List<BudgetItem>,
    expenseIds: Set<Long>,
    selectedId: Long?,
): Pair<QComboBox, List<Long?>> {
    val combo = QComboBox()
    val ids = ArrayList<Long?>()
    combo.addItem(Strings.RECEIPT_NO_ITEM)
    ids += null
    for (item in expenseItems) {
        combo.addItem(budgetPath(dataset, item.id) ?: item.name ?: "id:${item.id}")
        ids += item.id
    }
    if (selectedId != null && selectedId !in expenseIds) {
        combo.addItem(ReceiptStrings.receiptUnavailableItem(selectedId))
        ids += selectedId
    }
    combo.setCurrentIndex(ids.indexOf(selectedId).coerceAtLeast(0))
    return combo to ids
}

internal fun hasReceiptKey(value: String): Boolean = value.any(Char::isLetterOrDigit)

internal fun findInvalidRuleRows(
    rules: List<ReceiptCategoryRule>,
    expenseIds: Set<Long>,
): List<Int> =
    rules
        .withIndex()
        .filter { (_, rule) ->
            (rule.merchant == null && rule.contains == null) ||
                (rule.merchant?.let { !hasReceiptKey(it) } == true) ||
                (rule.contains?.let { !hasReceiptKey(it) } == true) ||
                rule.budgetItemId !in expenseIds
        }.map { it.index + 1 }

internal fun findInvalidDictionaryRows(
    entries: List<ReceiptDictionaryEntry>,
    expenseIds: Set<Long>,
): List<Int> =
    entries
        .withIndex()
        .filter { (_, entry) ->
            !hasReceiptKey(entry.text) || entry.budgetItemId !in expenseIds
        }.map { it.index + 1 }

internal fun isActiveExpenseBudgetItem(
    dataset: Dataset,
    item: BudgetItem,
    expenseRoots: Set<Long>,
    otherRoots: Set<Long>,
): Boolean {
    val visited = HashSet<Long>()
    var current: BudgetItem? = item
    var inExpense = false
    var inOther = false
    var valid = true
    while (current != null && valid) {
        if (current.deleted || !visited.add(current.id)) {
            valid = false
        } else {
            if (current.id in expenseRoots) inExpense = true
            if (current.id in otherRoots) inOther = true
            val parentId = current.parentId
            current = parentId?.let { id -> dataset.budgetItem(id).also { if (it == null) valid = false } }
        }
    }
    return valid && inExpense && !inOther
}
