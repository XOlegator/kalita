// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QPoint
import io.qt.core.QSettings
import io.qt.core.Qt
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QDialog
import io.qt.widgets.QFrame
import io.qt.widgets.QMenu
import io.qt.widgets.QTableView
import kalita.core.JournalColumn
import kalita.presentation.Strings

/**
 * Coordinates [JournalGrid]'s pinned-column frozen overlay, column visibility, header context menu,
 * and header state persistence (§6.2/FR-41, FR-42).
 */
internal class JournalGridColumns(
    private val owner: JournalGrid,
    private val settingsGroup: String,
    private val onHeaderClicked: (Int) -> Unit,
    private val onDoubleClicked: () -> Unit,
) {
    private val tableView: QTableView get() = owner.tableView
    internal val frozenView: QTableView get() = owner.frozenView
    private val tableModel: JournalTableModel get() = owner.tableModel
    internal val pinnedColumns = linkedSetOf<JournalColumn>()
    internal val hiddenColumns = mutableSetOf<JournalColumn>()
    private var syncingPinnedWidths = false

    init {
        frozenView.setParent(tableView)
        frozenView.setModel(tableModel)
        frozenView.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        frozenView.setSelectionMode(QAbstractItemView.SelectionMode.ExtendedSelection)
        tableView.selectionModel()?.let { frozenView.setSelectionModel(it) }
        frozenView.doubleClicked.connect(QMetaObject.Slot0 { onDoubleClicked() })
        frozenView.setFocusPolicy(Qt.FocusPolicy.NoFocus)
        frozenView.setAlternatingRowColors(true)
        frozenView.verticalHeader()?.setVisible(false)
        frozenView.horizontalHeader()?.setStretchLastSection(false)
        frozenView.horizontalHeader()?.setSectionsMovable(false)
        frozenView.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        frozenView.setVerticalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        frozenView.setFrameShape(QFrame.Shape.NoFrame)
        frozenView.setVisible(false)

        tableView.horizontalHeader()?.sectionResized?.connect(
            QMetaObject.Slot3<Int, Int, Int> { idx, _, newSize ->
                syncPinnedSectionWidth(frozenView, idx, newSize)
            },
        )
        frozenView.horizontalHeader()?.sectionClicked?.connect(QMetaObject.Slot1(onHeaderClicked))
        frozenView.horizontalHeader()?.sectionResized?.connect(
            QMetaObject.Slot3<Int, Int, Int> { idx, _, newSize ->
                syncPinnedSectionWidth(tableView, idx, newSize)
            },
        )
        tableView.verticalScrollBar()?.valueChanged?.connect(
            QMetaObject.Slot1<Int> { value ->
                if (frozenView.verticalScrollBar()?.value() != value) frozenView.verticalScrollBar()?.setValue(value)
            },
        )
        frozenView.verticalScrollBar()?.valueChanged?.connect(
            QMetaObject.Slot1<Int> { value ->
                if (tableView.verticalScrollBar()?.value() != value) tableView.verticalScrollBar()?.setValue(value)
            },
        )
    }

    internal fun togglePin(column: JournalColumn) {
        if (!pinnedColumns.remove(column)) pinnedColumns.add(column)
        refreshColumnVisibility()
    }

    internal fun hideColumn(column: JournalColumn) {
        hiddenColumns.add(column)
        refreshColumnVisibility()
    }

    internal fun showAllColumns() {
        hiddenColumns.clear()
        refreshColumnVisibility()
    }

    internal fun refreshColumnVisibility() {
        syncingPinnedWidths = true
        try {
            for (column in JOURNAL_COLUMNS) {
                val idx = JOURNAL_COLUMNS.indexOf(column)
                val pinned = column in pinnedColumns
                val hidden = column in hiddenColumns
                if (pinned && !hidden) {
                    val fallback = tableView.horizontalHeader()?.defaultSectionSize() ?: DEFAULT_SECTION_SIZE
                    val width =
                        tableView.columnWidth(idx).takeIf { it > 0 }
                            ?: frozenView.columnWidth(idx).takeIf { it > 0 }
                            ?: fallback
                    tableView.setColumnWidth(idx, width)
                    frozenView.setColumnWidth(idx, width)
                }
                tableView.horizontalHeader()?.setSectionHidden(idx, hidden)
                frozenView.horizontalHeader()?.setSectionHidden(idx, !pinned || hidden)
            }
        } finally {
            syncingPinnedWidths = false
        }
        updateFrozenGeometry()
    }

    internal fun updateFrozenGeometry() {
        val visiblePinned = pinnedColumns.filter { it !in hiddenColumns }
        val width = visiblePinned.sumOf { frozenView.columnWidth(JOURNAL_COLUMNS.indexOf(it)) }
        if (visiblePinned.isEmpty() || width <= 0) {
            frozenView.setVisible(false)
            return
        }
        val scrollBarHeight = tableView.horizontalScrollBar()?.let { if (it.isVisible) it.height() else 0 } ?: 0
        frozenView.setGeometry(
            tableView.frameWidth(),
            tableView.frameWidth(),
            width,
            tableView.height() - tableView.frameWidth() * 2 - scrollBarHeight,
        )
        frozenView.setVisible(true)
        frozenView.raise()
    }

    private fun syncPinnedSectionWidth(
        target: QTableView,
        logicalIndex: Int,
        newSize: Int,
    ) {
        val column = JOURNAL_COLUMNS.getOrNull(logicalIndex)
        val shouldSync = !syncingPinnedWidths && column != null && column in pinnedColumns && column !in hiddenColumns
        if (!shouldSync) return
        syncingPinnedWidths = true
        try {
            if (target.columnWidth(logicalIndex) != newSize) {
                target.setColumnWidth(logicalIndex, newSize)
            }
            updateFrozenGeometry()
        } finally {
            syncingPinnedWidths = false
        }
    }

    internal fun onHeaderContextMenu(pos: QPoint) {
        val header = tableView.horizontalHeader() ?: return
        val column = JOURNAL_COLUMNS.getOrNull(header.logicalIndexAt(pos))
        val menu = QMenu(owner)
        if (column != null) {
            menu.addAction(Strings.HIDE_COLUMN)?.triggered?.connect(QMetaObject.Slot0 { hideColumn(column) })
            val pinLabel = if (column in pinnedColumns) Strings.UNPIN_COLUMN else Strings.PIN_COLUMN
            menu.addAction(pinLabel)?.triggered?.connect(QMetaObject.Slot0 { togglePin(column) })
            menu.addSeparator()
        }
        menu.addAction(Strings.SHOW_ALL_COLUMNS)?.triggered?.connect(QMetaObject.Slot0 { showAllColumns() })
        menu.exec(header.mapToGlobal(pos))
    }

    fun showColumnVisibilityDialog() {
        val dialog = ColumnVisibilityDialog(owner, hiddenColumns)
        if (dialog.exec() == QDialog.DialogCode.Accepted.value()) {
            hiddenColumns.clear()
            hiddenColumns.addAll(dialog.hiddenColumns())
            refreshColumnVisibility()
        }
    }

    internal fun restoreHeaderAndPins() {
        val qs = QSettings()
        tableView.horizontalHeader()?.restoreFrom(qs, "$settingsGroup/header")
        (qs.value("$settingsGroup/pinned") as? String)?.split(",")?.filter { it.isNotEmpty() }?.forEach { name ->
            runCatching { JournalColumn.valueOf(name) }.getOrNull()?.let(pinnedColumns::add)
        }
        (qs.value("$settingsGroup/hidden") as? String)?.split(",")?.filter { it.isNotEmpty() }?.forEach { name ->
            runCatching { JournalColumn.valueOf(name) }.getOrNull()?.let(hiddenColumns::add)
        }
        refreshColumnVisibility()
    }

    internal fun persistHeaderAndPins(qs: QSettings) {
        tableView.horizontalHeader()?.persistTo(qs, "$settingsGroup/header")
        qs.setValue("$settingsGroup/pinned", pinnedColumns.joinToString(",") { it.name })
        qs.setValue("$settingsGroup/hidden", hiddenColumns.joinToString(",") { it.name })
    }

    private companion object {
        const val DEFAULT_SECTION_SIZE = 100
    }
}
