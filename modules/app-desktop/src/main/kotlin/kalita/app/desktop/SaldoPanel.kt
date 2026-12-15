// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QAbstractTableModel
import io.qt.core.QModelIndex
import io.qt.core.Qt
import io.qt.gui.QBrush
import io.qt.gui.QColor
import io.qt.gui.QFont
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QHeaderView
import io.qt.widgets.QTableView
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.SaldoLine
import kalita.core.SaldoTotal
import kalita.presentation.Formatter
import kalita.presentation.Strings
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * «Остатки» dock panel (dev_plan.md §5.3, FR-29): per-account balances with a
 * «ИТОГО» footer row in the reduction currency.
 */
class SaldoPanel(
    private val controller: AppController,
    parent: QWidget? = null,
) : QWidget(parent) {
    private val tableModel = SaldoTableModel()
    internal val tableView = QTableView()

    init {
        val layout = QVBoxLayout(this)
        layout.setContentsMargins(0, 0, 0, 0)
        tableView.setModel(tableModel)
        tableView.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        tableView.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        tableView.setAlternatingRowColors(true)
        tableView.verticalHeader()?.setVisible(false)
        tableView.horizontalHeader()?.setSectionResizeMode(QHeaderView.ResizeMode.Stretch)
        tableView.setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
        layout.addWidget(tableView)
    }

    fun refreshData() {
        val state = controller.saldo.state.value
        val dataset = (controller.state.value as? AppState.Ready)?.dataset ?: return
        tableModel.setData(state.saldo.lines, state.saldo.total, dataset)
    }
}

private enum class SaldoCol { Account, Currency, Received, Spent, Balance }

private val SALDO_COLS = SaldoCol.entries.toTypedArray()

private class SaldoTableModel : QAbstractTableModel() {
    private var lines: List<SaldoLine> = emptyList()
    private var total: SaldoTotal = SaldoTotal(BigDecimal.ZERO, BigDecimal.ZERO, emptySet())
    private var dataset: kalita.core.Dataset = kalita.core.Dataset.EMPTY

    fun setData(
        lines: List<SaldoLine>,
        total: SaldoTotal,
        dataset: kalita.core.Dataset,
    ) {
        beginResetModel()
        this.lines = lines
        this.total = total
        this.dataset = dataset
        endResetModel()
    }

    override fun rowCount(parent: QModelIndex): Int = lines.size + 1

    override fun columnCount(parent: QModelIndex): Int = SALDO_COLS.size

    override fun data(
        index: QModelIndex,
        role: Int,
    ): Any? {
        val col = SALDO_COLS.getOrNull(index.column()) ?: return null
        val isTotalRow = index.row() == lines.size
        return when (role) {
            Qt.ItemDataRole.DisplayRole ->
                if (isTotalRow) {
                    totalText(col)
                } else {
                    lines.getOrNull(index.row())?.let { lineText(it, col) }
                }
            Qt.ItemDataRole.FontRole ->
                if (isTotalRow) QFont().apply { setBold(true) } else null
            Qt.ItemDataRole.ForegroundRole -> {
                val balance = if (isTotalRow) total.balance else lines.getOrNull(index.row())?.balance
                if (col == SaldoCol.Balance && balance != null && balance < BigDecimal.ZERO) {
                    QBrush(QColor(NEGATIVE_RED, 0, 0))
                } else {
                    null
                }
            }
            else -> null
        }
    }

    override fun headerData(
        section: Int,
        orientation: Qt.Orientation,
        role: Int,
    ): Any? {
        val col = SALDO_COLS.getOrNull(section)
        return when {
            orientation != Qt.Orientation.Horizontal -> null
            // The «Концепция 01 · Итоги за период включены» mockup: the income/expense column
            // headers carry the operation-kind colors.
            role == Qt.ItemDataRole.ForegroundRole ->
                when (col) {
                    SaldoCol.Received -> QBrush(QColor(successTextColor()))
                    SaldoCol.Spent -> QBrush(QColor(dangerTextColor()))
                    else -> null
                }
            role == Qt.ItemDataRole.DisplayRole ->
                when (col) {
                    SaldoCol.Account -> Strings.ACCOUNTS_TITLE
                    SaldoCol.Currency -> Strings.CURRENCY
                    SaldoCol.Received -> Strings.RECEIVED
                    SaldoCol.Spent -> Strings.SPENT
                    SaldoCol.Balance -> Strings.BALANCE
                    null -> null
                }
            else -> null
        }
    }

    private fun lineText(
        line: SaldoLine,
        col: SaldoCol,
    ): String =
        when (col) {
            SaldoCol.Account -> dataset.account(line.accountId)?.name.orEmpty()
            SaldoCol.Currency -> line.currencyId?.let { dataset.currency(it)?.name }.orEmpty()
            SaldoCol.Received -> formatWhole(line.received)
            SaldoCol.Spent -> formatWhole(line.spent)
            SaldoCol.Balance -> formatWhole(line.balance)
        }

    private fun totalText(col: SaldoCol): String =
        when (col) {
            SaldoCol.Account -> Strings.TOTAL
            SaldoCol.Currency -> ""
            SaldoCol.Received -> formatWhole(total.received)
            SaldoCol.Spent -> formatWhole(total.spent)
            SaldoCol.Balance -> formatWhole(total.balance)
        }

    private fun formatWhole(value: BigDecimal): String =
        Formatter.amount(value, scale = 0, roundingMode = RoundingMode.UP)

    private companion object {
        const val NEGATIVE_RED = 200
    }
}
