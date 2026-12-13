// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QSize
import io.qt.core.Qt
import io.qt.gui.QFont
import io.qt.gui.QKeySequence
import io.qt.widgets.QCheckBox
import io.qt.widgets.QDialog
import io.qt.widgets.QDoubleSpinBox
import io.qt.widgets.QFormLayout
import io.qt.widgets.QFrame
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QInputDialog
import io.qt.widgets.QLineEdit
import io.qt.widgets.QListWidget
import io.qt.widgets.QListWidgetItem
import io.qt.widgets.QMenu
import io.qt.widgets.QPushButton
import io.qt.widgets.QScrollArea
import io.qt.widgets.QStackedWidget
import io.qt.widgets.QToolButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.AmountCondition
import kalita.core.DateCondition
import kalita.core.FilterCondition
import kalita.core.JournalFilter
import kalita.core.JournalFilterJson
import kalita.core.RefCondition
import kalita.core.RefField
import kalita.core.TextCondition
import kalita.core.TextField
import kalita.presentation.Strings
import java.math.BigDecimal

/** One field of the panel (dev_plan.md §6.3) — bold ones are "справочные" (reference fields). */
private enum class FilterField(
    val label: String,
    val bold: Boolean,
) {
    Date(Strings.DATE, false),
    OperationType(Strings.OPERATION_TYPE, true),
    BudgetItem(Strings.BUDGET_ITEM, true),
    Amount(Strings.AMOUNT, false),
    Currency(Strings.CURRENCY, true),
    Comment(Strings.COMMENT, false),
    Counterparty(Strings.COUNTERPARTY, true),
    AccountFrom(Strings.ACCOUNT_FROM, true),
    AccountTo(Strings.ACCOUNT_TO, true),
    Account(Strings.ACCOUNT, true),
}

private fun fieldOf(condition: FilterCondition): FilterField =
    when (condition) {
        is DateCondition -> FilterField.Date
        is AmountCondition -> FilterField.Amount
        is TextCondition -> FilterField.Comment
        is RefCondition ->
            when (condition.field) {
                RefField.OperationType -> FilterField.OperationType
                RefField.BudgetItem -> FilterField.BudgetItem
                RefField.Currency -> FilterField.Currency
                RefField.Counterparty -> FilterField.Counterparty
                RefField.AccountFrom -> FilterField.AccountFrom
                RefField.AccountTo -> FilterField.AccountTo
                RefField.Account -> FilterField.Account
            }
    }

/** One field's editor page in the panel's `QStackedWidget`. */
internal interface FieldEditor {
    val widget: QWidget

    fun buildCondition(): FilterCondition

    fun loadCondition(condition: FilterCondition)

    fun reset()
}

/** Reference field editor: a checkable list of the dictionary's live entries. */
private class RefFieldEditor(
    private val refField: RefField,
    private val withSublevels: Boolean,
) : QWidget(),
    FieldEditor {
    override val widget: QWidget get() = this
    private val list = QListWidget()
    private val sublevelsCheck = QCheckBox(Strings.SHOW_SUBLEVELS)
    private val emptyCheck = QCheckBox(Strings.FLAG_EMPTY)
    private val invertedCheck = QCheckBox(Strings.FLAG_INVERTED)

    init {
        val layout = QVBoxLayout(this)
        layout.addWidget(list, 1)
        if (withSublevels) layout.addWidget(sublevelsCheck)
        layout.addWidget(emptyCheck)
        layout.addWidget(invertedCheck)
    }

    /** Rebuilds the list from (id, display label) pairs, keeping whatever ids were already checked. */
    fun setEntries(entries: List<Pair<Long, String>>) {
        val checked = checkedIds()
        list.clear()
        for ((id, label) in entries) {
            val item = QListWidgetItem(label)
            item.setFlags(Qt.ItemFlag.ItemIsSelectable, Qt.ItemFlag.ItemIsEnabled, Qt.ItemFlag.ItemIsUserCheckable)
            item.setCheckState(if (id in checked) Qt.CheckState.Checked else Qt.CheckState.Unchecked)
            item.setData(Qt.ItemDataRole.UserRole, id)
            list.addItem(item)
        }
    }

    private fun checkedIds(): Set<Long> =
        (0 until list.count()).mapNotNullTo(LinkedHashSet()) { i ->
            val item = list.item(i) ?: return@mapNotNullTo null
            if (item.checkState() == Qt.CheckState.Checked) item.data(Qt.ItemDataRole.UserRole) as? Long else null
        }

    override fun buildCondition(): FilterCondition =
        RefCondition(
            refField,
            checkedIds(),
            withSublevels && sublevelsCheck.isChecked(),
            emptyCheck.isChecked(),
            invertedCheck.isChecked(),
        )

    override fun loadCondition(condition: FilterCondition) {
        condition as RefCondition
        emptyCheck.setChecked(condition.includeEmpty)
        invertedCheck.setChecked(condition.inverted)
        if (withSublevels) sublevelsCheck.setChecked(condition.withDescendants)
        for (i in 0 until list.count()) {
            val item = list.item(i) ?: continue
            val id = item.data(Qt.ItemDataRole.UserRole) as? Long
            item.setCheckState(
                if (id != null &&
                    id in condition.ids
                ) {
                    Qt.CheckState.Checked
                } else {
                    Qt.CheckState.Unchecked
                },
            )
        }
    }

    override fun reset() {
        emptyCheck.setChecked(false)
        invertedCheck.setChecked(false)
        sublevelsCheck.setChecked(false)
        for (i in 0 until list.count()) list.item(i)?.setCheckState(Qt.CheckState.Unchecked)
    }
}

/** Amount field editor: от/до, 0 meaning unbounded (`Summa` is always positive — dev_plan.md §5.1). */
private class AmountFieldEditor :
    QWidget(),
    FieldEditor {
    override val widget: QWidget get() = this
    private val fromSpin = QDoubleSpinBox()
    private val toSpin = QDoubleSpinBox()
    private val emptyCheck = QCheckBox(Strings.FLAG_EMPTY)
    private val invertedCheck = QCheckBox(Strings.FLAG_INVERTED)

    init {
        val layout = QFormLayout(this)
        for (spin in listOf(fromSpin, toSpin)) {
            spin.setDecimals(2)
            spin.setMinimum(0.0)
            spin.setMaximum(MAX_FILTER_AMOUNT)
            spin.setSpecialValueText(" ")
        }
        layout.addRow("${Strings.FROM_DATE}:", fromSpin)
        layout.addRow("${Strings.TO_DATE}:", toSpin)
        layout.addRow(emptyCheck)
        layout.addRow(invertedCheck)
    }

    override fun buildCondition(): FilterCondition =
        AmountCondition(
            fromSpin.value().takeIf { it > 0.0 }?.let(BigDecimal::valueOf),
            toSpin.value().takeIf { it > 0.0 }?.let(BigDecimal::valueOf),
            emptyCheck.isChecked(),
            invertedCheck.isChecked(),
        )

    override fun loadCondition(condition: FilterCondition) {
        condition as AmountCondition
        fromSpin.setValue(condition.min?.toDouble() ?: 0.0)
        toSpin.setValue(condition.max?.toDouble() ?: 0.0)
        emptyCheck.setChecked(condition.includeEmpty)
        invertedCheck.setChecked(condition.inverted)
    }

    override fun reset() {
        fromSpin.setValue(0.0)
        toSpin.setValue(0.0)
        emptyCheck.setChecked(false)
        invertedCheck.setChecked(false)
    }
}

/** Comment field editor: one substring box (always `TextField.Comment` — the panel's only text field). */
private class TextFieldEditor :
    QWidget(),
    FieldEditor {
    override val widget: QWidget get() = this
    private val lineEdit = QLineEdit()
    private val emptyCheck = QCheckBox(Strings.FLAG_EMPTY)
    private val invertedCheck = QCheckBox(Strings.FLAG_INVERTED)

    init {
        val layout = QVBoxLayout(this)
        layout.addWidget(lineEdit)
        layout.addWidget(emptyCheck)
        layout.addWidget(invertedCheck)
        layout.addStretch()
    }

    override fun buildCondition(): FilterCondition =
        TextCondition(TextField.Comment, lineEdit.text(), emptyCheck.isChecked(), invertedCheck.isChecked())

    override fun loadCondition(condition: FilterCondition) {
        condition as TextCondition
        lineEdit.setText(condition.substring)
        emptyCheck.setChecked(condition.includeEmpty)
        invertedCheck.setChecked(condition.inverted)
    }

    override fun reset() {
        lineEdit.setText("")
        emptyCheck.setChecked(false)
        invertedCheck.setChecked(false)
    }
}

/**
 * The «Фильтр» panel (dev_plan.md §6.3, FR-26…FR-28): a checkable field list on the left, one
 * editor page per field on the right, and buttons to apply, clear, save/load/favorite filters, and
 * promote the current field into the [QuickFilterPanel].
 */
class FilterPanel(
    private val controller: AppController,
    private val settings: AppSettings,
    parent: QWidget? = null,
) : QWidget(parent) {
    var quickFilterPanel: QuickFilterPanel? = null

    /** Set by [MainWindow] to repaint [JournalGrid] — applying/clearing/loading a filter here
     * only updates [AppController.journal]'s own state; nothing repaints the grid without this. */
    var onFilterApplied: (() -> Unit)? = null

    private val fieldList = QListWidget()
    private val stack = QStackedWidget()
    private val fieldItems = LinkedHashMap<FilterField, QListWidgetItem>()

    private val editors: Map<FilterField, FieldEditor> =
        mapOf(
            FilterField.Date to DateFieldEditor(),
            FilterField.OperationType to RefFieldEditor(RefField.OperationType, withSublevels = false),
            FilterField.BudgetItem to RefFieldEditor(RefField.BudgetItem, withSublevels = true),
            FilterField.Amount to AmountFieldEditor(),
            FilterField.Currency to RefFieldEditor(RefField.Currency, withSublevels = false),
            FilterField.Comment to TextFieldEditor(),
            FilterField.Counterparty to RefFieldEditor(RefField.Counterparty, withSublevels = false),
            FilterField.AccountFrom to RefFieldEditor(RefField.AccountFrom, withSublevels = false),
            FilterField.AccountTo to RefFieldEditor(RefField.AccountTo, withSublevels = false),
            FilterField.Account to RefFieldEditor(RefField.Account, withSublevels = false),
        )

    internal val clearButton = QToolButton()
    internal val saveButton = QToolButton()
    internal val loadButton = QToolButton()
    private val favoritesButton = QToolButton()
    private val favoritesMenu = QMenu(this)

    init {
        // The dock holding this panel could only ever grow, never shrink much below its natural
        // size — Qt won't let a QMainWindow dock go under its content's minimumSizeHint, and a
        // QStackedWidget's is the tallest of all its pages (e.g. the multi-interval list), not
        // just the current one. Scrolling the whole thing decouples the dock's own minimum size
        // from the editor pages' — content that doesn't fit scrolls instead of setting a floor.
        val content = QWidget()
        val layout = QHBoxLayout(content)

        for (field in FilterField.entries) {
            val item = QListWidgetItem(field.label)
            item.setFlags(Qt.ItemFlag.ItemIsSelectable, Qt.ItemFlag.ItemIsEnabled, Qt.ItemFlag.ItemIsUserCheckable)
            item.setCheckState(Qt.CheckState.Unchecked)
            if (field.bold) item.setFont(QFont().apply { setBold(true) })
            fieldList.addItem(item)
            fieldItems[field] = item
            stack.addWidget(editors.getValue(field).widget)
        }
        fieldList.currentRowChanged.connect(
            QMetaObject.Slot1 { row: Int ->
                if (row in FilterField.entries.indices) stack.setCurrentIndex(row)
            },
        )
        fieldList.setCurrentRow(0)
        layout.addWidget(fieldList)

        val rightLayout = QVBoxLayout()
        rightLayout.addWidget(stack, 1)
        rightLayout.addLayout(buildButtonsRow())
        layout.addLayout(rightLayout, 1)

        val scrollArea = QScrollArea()
        scrollArea.setWidget(content)
        scrollArea.setWidgetResizable(true)
        scrollArea.setFrameShape(QFrame.Shape.NoFrame)
        // A floor low enough to free up most of the dock's space, but still tall enough to show
        // part of the field list and the button row — not the "shrink to nothing" the dock's
        // close (×) button already does.
        scrollArea.setMinimumHeight(MIN_FILTER_SCROLL_HEIGHT)

        val outer = QVBoxLayout(this)
        outer.setContentsMargins(0, 0, 0, 0)
        outer.addWidget(scrollArea)
    }

    /** Repopulates every reference field's live entries from the currently open database. */
    fun refreshData() {
        val dict = controller.dictionary.state.value
        (editors.getValue(FilterField.OperationType) as RefFieldEditor).setEntries(
            dict.operationTypes.filter { !it.deleted }.map {
                it.id to Strings.operationTypeName(it).ifEmpty { "id:${it.id}" }
            },
        )
        val tree = dict.budgetTree
        (editors.getValue(FilterField.BudgetItem) as RefFieldEditor).setEntries(
            tree.preorder().filter { !it.deleted }.map { item ->
                val depth = (tree.path(item.id).size - 1).coerceAtLeast(0)
                val name = Strings.budgetItemName(dict.operationTypes, item).ifEmpty { "id:${item.id}" }
                item.id to ("  ".repeat(depth) + name)
            },
        )
        (editors.getValue(FilterField.Currency) as RefFieldEditor).setEntries(
            dict.currencies.filter { !it.deleted }.map { it.id to (it.name ?: "id:${it.id}") },
        )
        (editors.getValue(FilterField.Counterparty) as RefFieldEditor).setEntries(
            dict.counterparties.filter { !it.deleted }.map { it.id to (it.name ?: "id:${it.id}") },
        )
        val accounts = dict.accounts.filter { !it.deleted }.map { it.id to (it.name ?: "id:${it.id}") }
        (editors.getValue(FilterField.AccountFrom) as RefFieldEditor).setEntries(accounts)
        (editors.getValue(FilterField.AccountTo) as RefFieldEditor).setEntries(accounts)
        (editors.getValue(FilterField.Account) as RefFieldEditor).setEntries(accounts)
    }

    @Suppress("UNUSED_PARAMETER")
    fun applyFilterPanel(checked: Boolean = false) {
        val conditions =
            FilterField.entries
                .filter { fieldItems.getValue(it).checkState() == Qt.CheckState.Checked }
                .map { editors.getValue(it).buildCondition() }
        controller.applyFilter(JournalFilter(conditions))
        onFilterApplied?.invoke()
    }

    @Suppress("UNUSED_PARAMETER")
    fun clearFilterPanel(checked: Boolean = false) {
        FilterField.entries.forEach {
            fieldItems.getValue(it).setCheckState(Qt.CheckState.Unchecked)
            editors.getValue(it).reset()
        }
        controller.applyFilter(JournalFilter.NONE)
        onFilterApplied?.invoke()
    }

    private fun buildButtonsRow(): QHBoxLayout {
        val buttonsRow = QHBoxLayout()
        val applyButton = QPushButton(Strings.APPLY)
        applyButton.clicked.connect(this::applyFilterPanel)
        buttonsRow.addWidget(applyButton)

        clearButton.setIcon(MaterialIcons.icon("filter_alt_off"))
        clearButton.setIconSize(QSize(BUTTON_ICON_SIZE, BUTTON_ICON_SIZE))
        clearButton.setAutoRaise(true)
        clearButton.setToolTip("${Strings.CLEAR_FILTER} (F8)")
        clearButton.setShortcut(QKeySequence("F8"))
        clearButton.clicked.connect(this::clearFilterPanel)
        buttonsRow.addWidget(clearButton)

        saveButton.setIcon(MaterialIcons.icon("save"))
        saveButton.setIconSize(QSize(BUTTON_ICON_SIZE, BUTTON_ICON_SIZE))
        saveButton.setAutoRaise(true)
        saveButton.setToolTip(Strings.SAVE_FILTER)
        saveButton.clicked.connect(this::saveCurrentFilter)
        buttonsRow.addWidget(saveButton)

        loadButton.setIcon(MaterialIcons.icon("folder_open"))
        loadButton.setIconSize(QSize(BUTTON_ICON_SIZE, BUTTON_ICON_SIZE))
        loadButton.setAutoRaise(true)
        loadButton.setToolTip(Strings.LOAD_FILTER)
        loadButton.clicked.connect(this::showLoadFilterDialog)
        buttonsRow.addWidget(loadButton)

        favoritesButton.setText(Strings.FAVORITES)
        favoritesButton.setPopupMode(QToolButton.ToolButtonPopupMode.InstantPopup)
        favoritesButton.setMenu(favoritesMenu)
        refreshFavoritesMenu()
        buttonsRow.addWidget(favoritesButton)
        buttonsRow.addStretch(1)
        return buttonsRow
    }

    @Suppress("UNUSED_PARAMETER")
    fun saveCurrentFilter(checked: Boolean = false) {
        val name = QInputDialog.getText(this, Strings.SAVE_FILTER, Strings.SAVE_FILTER_PROMPT)
        if (name.isNullOrBlank()) return
        val conditions =
            FilterField.entries
                .filter { fieldItems.getValue(it).checkState() == Qt.CheckState.Checked }
                .map { editors.getValue(it).buildCondition() }
        val json = JournalFilterJson.encodeToString(JournalFilter(conditions))
        settings.addOrReplaceSavedFilter(SavedFilter(name.trim(), json))
        refreshFavoritesMenu()
        quickFilterPanel?.syncFromSettings()
    }

    @Suppress("UNUSED_PARAMETER")
    fun showLoadFilterDialog(checked: Boolean = false) {
        val dialog = LoadFilterDialog(this, settings)
        if (dialog.exec() == QDialog.DialogCode.Accepted.value()) {
            dialog.selectedFilter()?.let { loadFilter(JournalFilterJson.decodeFromString(it.filterJson)) }
        }
        refreshFavoritesMenu()
        quickFilterPanel?.syncFromSettings()
    }

    private fun loadFilter(filter: JournalFilter) {
        FilterField.entries.forEach { fieldItems.getValue(it).setCheckState(Qt.CheckState.Unchecked) }
        for (condition in filter.conditions) {
            val field = fieldOf(condition)
            editors.getValue(field).loadCondition(condition)
            fieldItems.getValue(field).setCheckState(Qt.CheckState.Checked)
        }
        controller.applyFilter(filter)
        onFilterApplied?.invoke()
    }

    private companion object {
        const val MIN_FILTER_SCROLL_HEIGHT = 70
        const val BUTTON_ICON_SIZE = 18
    }

    private fun refreshFavoritesMenu() {
        favoritesMenu.clear()
        val favorites = settings.savedFilters.filter { it.favorite }
        if (favorites.isEmpty()) {
            favoritesMenu.addAction(Strings.NO_SAVED_FILTERS)?.setEnabled(false)
            return
        }
        for (f in favorites) {
            val action = favoritesMenu.addAction(f.name)
            action?.triggered?.connect(
                QMetaObject.Slot0 { loadFilter(JournalFilterJson.decodeFromString(f.filterJson)) },
            )
        }
    }
}

private const val MAX_FILTER_AMOUNT = 999_999_999.0
