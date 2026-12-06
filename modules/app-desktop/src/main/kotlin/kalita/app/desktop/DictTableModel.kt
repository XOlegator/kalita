// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QAbstractTableModel
import io.qt.core.QModelIndex
import io.qt.core.Qt
import kalita.presentation.Strings

/** Table model for flat dictionary items, with an optional extra metadata column (e.g. closing date). */
internal class DictTableModel(
    private val extraColumnHeader: String? = null,
) : QAbstractTableModel() {
    private var entries: List<DictEntry> = emptyList()

    fun setData(data: List<DictEntry>) {
        beginResetModel()
        entries = data
        endResetModel()
    }

    fun entryAt(row: Int): DictEntry? = entries.getOrNull(row)

    override fun rowCount(parent: QModelIndex): Int = entries.size

    override fun columnCount(parent: QModelIndex): Int =
        if (extraColumnHeader != null) COLUMNS_WITH_EXTRA else COLUMNS_PLAIN

    override fun data(
        index: QModelIndex,
        role: Int,
    ): Any? {
        val entry = entries.getOrNull(index.row())?.takeIf { role == Qt.ItemDataRole.DisplayRole }
        return entry?.let {
            val statusCol = if (extraColumnHeader != null) 2 else 1
            when (index.column()) {
                0 -> it.name.orEmpty()
                1 -> if (extraColumnHeader != null) it.extra else deletedMark(it.deleted)
                statusCol -> deletedMark(it.deleted)
                else -> null
            }
        }
    }

    override fun headerData(
        section: Int,
        orientation: Qt.Orientation,
        role: Int,
    ): Any? {
        val isHorizontalDisplay = role == Qt.ItemDataRole.DisplayRole && orientation == Qt.Orientation.Horizontal
        return if (!isHorizontalDisplay) {
            null
        } else {
            val statusCol = if (extraColumnHeader != null) 2 else 1
            when (section) {
                0 -> Strings.NAME
                1 -> extraColumnHeader.orEmpty()
                statusCol -> ""
                else -> null
            }
        }
    }

    private fun deletedMark(deleted: Boolean): String = if (deleted) "✗" else ""

    private companion object {
        const val COLUMNS_PLAIN = 2
        const val COLUMNS_WITH_EXTRA = 3
    }
}
