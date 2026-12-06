// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QAbstractTableModel
import io.qt.core.QModelIndex
import io.qt.core.Qt
import io.qt.gui.QBrush
import io.qt.gui.QColor
import io.qt.gui.QGuiApplication
import kalita.core.Aggregate
import kalita.core.JournalColumn
import kalita.core.JournalRow
import kalita.core.OperationKind
import kalita.core.SortKey
import kalita.core.aggregate
import kalita.presentation.Formatter
import kalita.presentation.JournalRowFormatter
import kalita.presentation.Strings

internal val JOURNAL_COLUMNS = JournalColumn.entries.toTypedArray()

// Row background by operation kind (dev_plan.md §5.2/§6.2) — light tint in light theme,
// deep desaturated hue in dark theme. Expense keeps the view's default alternating colors.
private val INCOME_BG_LIGHT = QColor(214, 245, 214)
private val INCOME_BG_DARK = QColor(38, 69, 38)
private val TRANSFER_BG_LIGHT = QColor(230, 220, 250)
private val TRANSFER_BG_DARK = QColor(62, 48, 82)
private const val DELETED_GRAY = 160

private fun isDarkColorScheme(): Boolean = QGuiApplication.styleHints()?.colorScheme() == Qt.ColorScheme.Dark

/** Table model for the journal grid — one row per [JournalRow]. */
internal class JournalTableModel : QAbstractTableModel() {
    private var rows: List<JournalRow> = emptyList()
    private var dataset: kalita.core.Dataset = kalita.core.Dataset.EMPTY
    private var sort: List<SortKey> = emptyList()

    fun setRows(
        data: List<JournalRow>,
        controller: AppController,
    ) {
        beginResetModel()
        rows = data
        dataset = (controller.state.value as? AppState.Ready)?.dataset ?: kalita.core.Dataset.EMPTY
        sort = controller.journal.state.value.sort
        endResetModel()
    }

    fun rowAt(row: Int): JournalRow? = rows.getOrNull(row)

    override fun rowCount(parent: QModelIndex): Int = rows.size

    override fun columnCount(parent: QModelIndex): Int = JOURNAL_COLUMNS.size

    override fun data(
        index: QModelIndex,
        role: Int,
    ): Any? {
        val row = rows.getOrNull(index.row())
        val col = JOURNAL_COLUMNS.getOrNull(index.column())
        return if (row == null || col == null) {
            null
        } else {
            when (role) {
                Qt.ItemDataRole.DisplayRole -> JournalRowFormatter.cellText(dataset, row, col)
                Qt.ItemDataRole.BackgroundRole -> backgroundBrush(row)
                Qt.ItemDataRole.ForegroundRole ->
                    if (row.operation.deleted) QBrush(QColor(DELETED_GRAY, DELETED_GRAY, DELETED_GRAY)) else null
                else -> null
            }
        }
    }

    private fun backgroundBrush(row: JournalRow): QBrush? {
        val dark = isDarkColorScheme()
        return when (dataset.operationType(row.operation.typeId)?.kind) {
            OperationKind.Income -> QBrush(if (dark) INCOME_BG_DARK else INCOME_BG_LIGHT)
            OperationKind.Transfer -> QBrush(if (dark) TRANSFER_BG_DARK else TRANSFER_BG_LIGHT)
            else -> null
        }
    }

    override fun headerData(
        section: Int,
        orientation: Qt.Orientation,
        role: Int,
    ): Any? {
        val column =
            if (role == Qt.ItemDataRole.DisplayRole && orientation == Qt.Orientation.Horizontal) {
                JOURNAL_COLUMNS.getOrNull(section)
            } else {
                null
            }
        return column?.let {
            val base = Strings.columnName(it)
            val level = sort.indexOfFirst { key -> key.column == it }
            if (level < 0) base else "$base ${if (sort[level].descending) "▼" else "▲"}${level + 1}"
        }
    }
}

internal fun formatSelectedSummary(rows: List<JournalRow>): String {
    if (rows.isEmpty()) return ""
    val sumAmount = aggregate(rows.map { it.values.signedAmount }, Aggregate.Sum)?.let { Formatter.amount(it) } ?: "—"
    val sumConverted =
        aggregate(rows.map { it.values.convertedAmount }, Aggregate.Sum)?.let { Formatter.amount(it) } ?: "—"
    return "${Strings.SELECTED_SUM_PREFIX}${rows.size} · ${Strings.AMOUNT}: $sumAmount  |  " +
        "${Strings.columnName(JournalColumn.ConvertedAmount)}: $sumConverted  |"
}
