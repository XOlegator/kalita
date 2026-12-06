// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QDate
import io.qt.core.QMetaObject
import io.qt.core.QModelIndex
import io.qt.core.QSettings
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QComboBox
import io.qt.widgets.QDateEdit
import io.qt.widgets.QDialog
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QMessageBox
import io.qt.widgets.QTableView
import io.qt.widgets.QToolBar
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.Currency
import kalita.core.Rate
import kalita.presentation.Formatter
import kalita.presentation.Strings
import java.time.LocalDate

/**
 * Browser for exchange rates (dev_plan.md §5.5, FR-12): table with add, edit, delete (hard),
 * filter by currency and date range.
 */
class RateBrowser(
    private val controller: AppController,
    parent: QWidget? = null,
) : QWidget(parent) {
    private val tableModel = RateTableModel()
    private val tableView = QTableView()
    private val currencyCombo = QComboBox()
    private val fromDate = QDateEdit()
    private val toDate = QDateEdit()
    private var currencies: List<Currency> = emptyList()

    init {
        val layout = QVBoxLayout(this)
        layout.setContentsMargins(0, 0, 0, 0)

        val toolbar = QToolBar()
        toolbar.addToolbarAction(Strings.ADD) { editRate(null) }
        toolbar.addToolbarAction(Strings.EDIT, "Ctrl+Return") { selectedRate()?.let(::editRate) }
        toolbar.addToolbarAction(Strings.DELETE, "Ctrl+Delete") { onDelete() }
        layout.addWidget(toolbar)

        val filterRow = QHBoxLayout()
        filterRow.addWidget(QLabel("${Strings.CURRENCY}:"))
        currencyCombo.addItem(Strings.ALL_CURRENCIES)
        currencyCombo.currentIndexChanged.connect(
            QMetaObject.Slot1 { index: Int ->
                controller.rate.setFilterCurrency(if (index <= 0) null else currencies.getOrNull(index - 1)?.id)
                tableModel.setData(controller.rate.state.value.rates, currencies)
            },
        )
        filterRow.addWidget(currencyCombo)

        filterRow.addWidget(QLabel("${Strings.FROM_DATE}:"))
        fromDate.setCalendarPopup(true)
        fromDate.setSpecialValueText(" ")
        fromDate.setDate(QDate(MIN_FILTER_YEAR, 1, 1))
        fromDate.dateChanged.connect(
            QMetaObject.Slot1 { date: QDate ->
                controller.rate.setFilterFrom(LocalDate.of(date.year(), date.month(), date.day()))
                tableModel.setData(controller.rate.state.value.rates, currencies)
            },
        )
        filterRow.addWidget(fromDate)

        filterRow.addWidget(QLabel("${Strings.TO_DATE}:"))
        toDate.setCalendarPopup(true)
        toDate.setSpecialValueText(" ")
        toDate.setDate(QDate(MAX_FILTER_YEAR, MAX_FILTER_MONTH, MAX_FILTER_DAY))
        toDate.dateChanged.connect(
            QMetaObject.Slot1 { date: QDate ->
                controller.rate.setFilterTo(LocalDate.of(date.year(), date.month(), date.day()))
                tableModel.setData(controller.rate.state.value.rates, currencies)
            },
        )
        filterRow.addWidget(toDate)

        filterRow.addStretch()
        layout.addLayout(filterRow)

        tableView.setModel(tableModel)
        tableView.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        tableView.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        tableView.setAlternatingRowColors(true)
        tableView.horizontalHeader()?.setStretchLastSection(true)
        tableView.verticalHeader()?.setVisible(false)
        tableView.doubleClicked.connect(QMetaObject.Slot1 { _: QModelIndex -> selectedRate()?.let(::editRate) })
        layout.addWidget(tableView, 1)

        tableView.horizontalHeader()?.restoreFrom(QSettings(), "dictionary/Rates/header")
        refreshData()
    }

    /** Column order/width persistence (FR-42), called from [MainWindow.closeEvent]. */
    fun persistHeaderState() {
        tableView.horizontalHeader()?.persistTo(QSettings(), "dictionary/Rates/header")
    }

    fun refreshData() {
        currencies =
            controller.dictionary.state.value.currencies
                .filter { !it.deleted }
        rebuildCurrencyCombo()
        tableModel.setData(controller.rate.state.value.rates, currencies)
    }

    private fun rebuildCurrencyCombo() {
        val current = currencyCombo.currentIndex()
        currencyCombo.blockSignals(true)
        currencyCombo.clear()
        currencyCombo.addItem(Strings.ALL_CURRENCIES)
        for (c in currencies) {
            currencyCombo.addItem(c.name ?: "id:${c.id}")
        }
        if (current in 0 until currencyCombo.count()) {
            currencyCombo.setCurrentIndex(current)
        }
        currencyCombo.blockSignals(false)
    }

    private fun selectedRate(): Rate? {
        val row = tableView.currentIndex().row()
        return if (row >= 0) tableModel.rateAt(row) else null
    }

    private fun editRate(existing: Rate?) {
        val dialog = RateEditDialog(this, currencies, existing?.currencyId, existing?.date, existing?.value)
        if (dialog.exec() != QDialog.DialogCode.Accepted.value()) return
        val currencyId = dialog.selectedCurrencyId()
        val date = dialog.selectedDate()
        val value = dialog.selectedValue()
        if (currencyId == null || date == null || value <= 0.0) return
        val result =
            if (existing == null) {
                controller.addRate(currencyId, date, value)
            } else {
                controller.updateRate(existing.id, currencyId, date, value)
            }
        showSubmitOutcome(this, result, ::refreshData)
    }

    private fun onDelete() {
        val rate = selectedRate() ?: return
        val currencyName = currencies.firstOrNull { it.id == rate.currencyId }?.name ?: "?"
        val dateStr = rate.date?.let { Formatter.date(it) } ?: "?"
        val answer =
            QMessageBox.question(
                this,
                Strings.CONFIRM_DELETE_TITLE,
                Strings.confirmDeleteRate(currencyName, dateStr),
            )
        if (answer != QMessageBox.StandardButton.Yes) return
        showSubmitOutcome(this, controller.hardDeleteRate(rate.id), ::refreshData)
    }

    private companion object {
        const val MIN_FILTER_YEAR = 2000
        const val MAX_FILTER_YEAR = 2099
        const val MAX_FILTER_MONTH = 12
        const val MAX_FILTER_DAY = 31
    }
}
