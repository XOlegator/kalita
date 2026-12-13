// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QAbstractTableModel
import io.qt.core.QDate
import io.qt.core.QModelIndex
import io.qt.core.Qt
import io.qt.widgets.QComboBox
import io.qt.widgets.QDateEdit
import io.qt.widgets.QDialog
import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QDoubleSpinBox
import io.qt.widgets.QFormLayout
import io.qt.widgets.QWidget
import kalita.core.Currency
import kalita.core.Rate
import kalita.presentation.Formatter
import kalita.presentation.Strings
import java.math.BigDecimal
import java.time.LocalDate

/** Table model for exchange rates: Date, Currency, Rate. */
internal class RateTableModel : QAbstractTableModel() {
    private var rates: List<Rate> = emptyList()
    private var currencyNames: Map<Long, String> = emptyMap()

    fun setData(
        data: List<Rate>,
        currencies: List<Currency>,
    ) {
        beginResetModel()
        rates = data
        currencyNames = currencies.associate { it.id to (it.name ?: "id:${it.id}") }
        endResetModel()
    }

    fun rateAt(row: Int): Rate? = rates.getOrNull(row)

    override fun rowCount(parent: QModelIndex): Int = rates.size

    override fun columnCount(parent: QModelIndex): Int = RATE_COLUMN_COUNT

    override fun data(
        index: QModelIndex,
        role: Int,
    ): Any? {
        val rate = rates.getOrNull(index.row())?.takeIf { role == Qt.ItemDataRole.DisplayRole }
        return rate?.let {
            when (index.column()) {
                0 -> it.date?.let { d -> Formatter.date(d) }.orEmpty()
                1 -> it.currencyId?.let { id -> currencyNames[id] }.orEmpty()
                2 ->
                    it.value
                        ?.let(BigDecimal::valueOf)
                        ?.let(Formatter::rate)
                        .orEmpty()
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
            when (section) {
                0 -> Strings.DATE
                1 -> Strings.CURRENCY
                2 -> Strings.RATE
                else -> null
            }
        }
    }

    private companion object {
        const val RATE_COLUMN_COUNT = 3
    }
}

/** Dialog for adding/editing a rate. */
class RateEditDialog(
    parent: QWidget?,
    private val currencies: List<Currency>,
    currencyId: Long?,
    date: LocalDate?,
    value: Double?,
) : QDialog(parent) {
    private val currencyCombo = QComboBox()
    private val dateEdit = QDateEdit()
    private val valueSpinner = QDoubleSpinBox()

    init {
        setWindowTitle(if (value == null) Strings.ADD else Strings.EDIT)
        val layout = QFormLayout(this)

        for (c in currencies) {
            currencyCombo.addItem(c.name ?: "id:${c.id}")
        }
        val idx = currencies.indexOfFirst { it.id == currencyId }
        if (idx >= 0) currencyCombo.setCurrentIndex(idx)
        layout.addRow(Strings.CURRENCY, currencyCombo)

        dateEdit.setCalendarPopup(true)
        val d = date ?: LocalDate.now()
        dateEdit.setDate(QDate(d.year, d.monthValue, d.dayOfMonth))
        layout.addRow(Strings.DATE, dateEdit)

        valueSpinner.setDecimals(RATE_DECIMALS)
        valueSpinner.setMaximum(MAX_RATE_VALUE)
        valueSpinner.setValue(value ?: 1.0)
        layout.addRow(Strings.RATE, valueSpinner)

        val buttons =
            QDialogButtonBox(
                QDialogButtonBox.StandardButtons(
                    QDialogButtonBox.StandardButton.Ok,
                    QDialogButtonBox.StandardButton.Cancel,
                ),
            ).localizeStandardButtons()
        buttons.accepted.connect(this::accept)
        buttons.rejected.connect(this::reject)
        layout.addWidget(buttons)
    }

    fun selectedCurrencyId(): Long? = currencies.getOrNull(currencyCombo.currentIndex())?.id

    fun selectedDate(): LocalDate? = dateEdit.date().let { LocalDate.of(it.year(), it.month(), it.day()) }

    fun selectedValue(): Double = valueSpinner.value()

    private companion object {
        const val RATE_DECIMALS = 6
        const val MAX_RATE_VALUE = 999_999_999.0
    }
}
