// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QSize
import io.qt.core.Qt
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QListWidget
import io.qt.widgets.QListWidgetItem
import io.qt.widgets.QMenu
import io.qt.widgets.QToolButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.JournalFilterJson
import kalita.presentation.AppStrings
import kalita.presentation.Strings

private const val QUICK_ICON_SIZE = 18

/** Item descriptor rendered in [JournalGrid]'s quick-filter icon strip. */
data class QuickFilterBarItem(
    val name: String,
    val iconId: String,
    val active: Boolean,
)

/**
 * Quick-filter dock panel (Penpot «Desktop · Док «Быстрый фильтр»») synced with
 * [AppSettings.savedFilters] (`quickFilter == true`) and [JournalGrid]'s icon strip.
 */
class QuickFilterPanel(
    private val controller: AppController,
    private val settings: AppSettings,
    parent: QWidget? = null,
) : QWidget(parent) {
    /** Set by [MainWindow] to repaint [JournalGrid] and [SaldoPanel] when filters change. */
    var onFilterApplied: (() -> Unit)? = null

    /** Set by [MainWindow] to refresh [JournalGrid]'s quick-filter icon strip. */
    var onQuickFiltersChanged: (() -> Unit)? = null

    internal val listWidget = QListWidget(this)
    internal val removeButton = QToolButton(this)
    internal val showInJournalButton = QToolButton(this)
    internal val iconPickerButton = QToolButton(this)
    internal val iconMenu = QMenu(this)

    private val activeNames = LinkedHashSet<String>()
    private var filters: List<SavedFilter> = emptyList()
    private var syncing = false

    init {
        val layout = QVBoxLayout(this)
        listWidget.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        listWidget.itemChanged.connect(
            QMetaObject.Slot1 { item: QListWidgetItem? -> if (!syncing && item != null) onItemToggled(item) },
        )
        listWidget.currentRowChanged.connect(QMetaObject.Slot0 { updateActionButtons() })
        layout.addWidget(listWidget, 1)

        val actionsRow = QHBoxLayout()
        configureActions(actionsRow)
        layout.addLayout(actionsRow)

        syncFromSettings()
    }

    /** Reloads quick filters from [AppSettings] while keeping any active check states still present. */
    fun syncFromSettings() {
        val selectedName = currentFilter()?.name
        filters = settings.savedFilters.filter { it.quickFilter }
        val availableNames = filters.mapTo(HashSet()) { it.name }
        val activeRemoved = activeNames.retainAll(availableNames)

        syncing = true
        listWidget.clear()
        for (filter in filters) {
            val suffix = if (filter.showInJournal) AppStrings.QUICK_FILTER_IN_JOURNAL else ""
            val item = QListWidgetItem(MaterialIcons.icon(filter.iconId), "${filter.name}$suffix")
            item.setFlags(Qt.ItemFlag.ItemIsSelectable, Qt.ItemFlag.ItemIsEnabled, Qt.ItemFlag.ItemIsUserCheckable)
            item.setCheckState(if (filter.name in activeNames) Qt.CheckState.Checked else Qt.CheckState.Unchecked)
            listWidget.addItem(item)
        }
        if (filters.isNotEmpty()) {
            val row = selectedName?.let { n -> filters.indexOfFirst { it.name == n } }?.takeIf { it >= 0 } ?: 0
            listWidget.setCurrentRow(row.coerceAtMost(filters.lastIndex))
        }
        syncing = false

        updateActionButtons()
        if (activeRemoved) applyActiveConditions()
        onQuickFiltersChanged?.invoke()
    }

    /** Toggles whether the named quick filter is active (invoked from [JournalGrid]'s icon strip). */
    fun toggleFilterActive(name: String) {
        if (filters.none { it.name == name }) return
        if (!activeNames.add(name)) activeNames.remove(name)
        syncCheckedStates()
        applyActiveConditions()
        onQuickFiltersChanged?.invoke()
    }

    /** Returns the quick filters configured to show as icons in the «Доходы/Расходы» bar. */
    fun journalBarFilters(): List<QuickFilterBarItem> =
        filters
            .filter { it.showInJournal }
            .map { QuickFilterBarItem(name = it.name, iconId = it.iconId, active = it.name in activeNames) }

    private fun configureActions(actionsRow: QHBoxLayout) {
        val iconSize = QSize(QUICK_ICON_SIZE, QUICK_ICON_SIZE)

        removeButton.setIcon(MaterialIcons.icon("delete"))
        removeButton.setIconSize(iconSize)
        removeButton.setAutoRaise(true)
        removeButton.setToolTip(Strings.QUICK_FILTER_REMOVE)
        removeButton.clicked.connect(QMetaObject.Slot0 { updateSelectedFilter { it.copy(quickFilter = false) } })
        actionsRow.addWidget(removeButton)

        showInJournalButton.setIcon(MaterialIcons.icon("dock_to_bottom"))
        showInJournalButton.setIconSize(iconSize)
        showInJournalButton.setCheckable(true)
        showInJournalButton.setAutoRaise(true)
        showInJournalButton.setToolTip(Strings.QUICK_FILTER_SHOW_IN_JOURNAL)
        showInJournalButton.clicked.connect(
            QMetaObject.Slot0 { updateSelectedFilter { it.copy(showInJournal = !it.showInJournal) } },
        )
        actionsRow.addWidget(showInJournalButton)

        iconPickerButton.setIcon(MaterialIcons.icon("palette"))
        iconPickerButton.setIconSize(iconSize)
        iconPickerButton.setAutoRaise(true)
        iconPickerButton.setToolTip(Strings.QUICK_FILTER_PICK_ICON)
        iconPickerButton.setPopupMode(QToolButton.ToolButtonPopupMode.InstantPopup)
        iconPickerButton.setMenu(iconMenu)
        for (option in MaterialIconData.filterOptions) {
            val action = iconMenu.addAction(MaterialIcons.icon(option.id), option.label)
            action?.triggered?.connect(QMetaObject.Slot0 { updateSelectedFilter { it.copy(iconId = option.id) } })
        }
        actionsRow.addWidget(iconPickerButton)
        actionsRow.addStretch(1)
    }

    private fun currentFilter(): SavedFilter? = filters.getOrNull(listWidget.currentRow())

    private fun onItemToggled(item: QListWidgetItem) {
        val filter = filters.getOrNull(listWidget.row(item)) ?: return
        if (item.checkState() == Qt.CheckState.Checked) {
            activeNames.add(filter.name)
        } else {
            activeNames.remove(filter.name)
        }
        applyActiveConditions()
        onQuickFiltersChanged?.invoke()
    }

    private fun syncCheckedStates() {
        syncing = true
        for ((row, filter) in filters.withIndex()) {
            listWidget.item(row)?.setCheckState(
                if (filter.name in activeNames) Qt.CheckState.Checked else Qt.CheckState.Unchecked,
            )
        }
        syncing = false
    }

    private fun applyActiveConditions() {
        val activeConditions =
            filters
                .filter { it.name in activeNames }
                .flatMap { JournalFilterJson.decodeFromString(it.filterJson).conditions }
        controller.setQuickFilterConditions(activeConditions)
        onFilterApplied?.invoke()
    }

    private fun updateActionButtons() {
        val current = currentFilter()
        val hasSelection = current != null
        removeButton.setEnabled(hasSelection)
        showInJournalButton.setEnabled(hasSelection)
        iconPickerButton.setEnabled(hasSelection)
        showInJournalButton.setChecked(current?.showInJournal == true)
    }

    private fun updateSelectedFilter(transform: (SavedFilter) -> SavedFilter) {
        val current = currentFilter() ?: return
        settings.updateSavedFilter(current.name, transform)
        syncFromSettings()
    }
}
