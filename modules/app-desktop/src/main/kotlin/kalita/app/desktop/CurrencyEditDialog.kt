// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.gui.QCursor
import io.qt.widgets.QApplication
import io.qt.widgets.QDialog
import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QFormLayout
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QWidget
import kalita.core.CurrencyCatalog
import kalita.plugin.host.RateLookup
import kalita.presentation.Formatter
import kalita.presentation.RateStrings
import kalita.presentation.Strings

/**
 * Add or edit a currency. The code field shows what the name suggests ([CurrencyCatalog]) as its
 * placeholder, and that suggestion is what gets stored when the field is left empty. With
 * [lookupRate] (adding) there is also «Курс на сегодня», typed or fetched with «Из Интернета»;
 * leaving it empty asks once before the currency is added without a rate.
 */
class CurrencyEditDialog(
    parent: QWidget?,
    name: String,
    cbId: String,
    private val lookupRate: ((name: String, cbId: String?) -> RateLookup)? = null,
) : QDialog(parent) {
    private val nameField = QLineEdit(name)
    private val cbIdField = QLineEdit(cbId)
    private val rateField = QLineEdit()
    private val rateNote = QLabel(Strings.CURRENCY_RATE_HINT)

    init {
        setWindowTitle(if (lookupRate != null) Strings.ADD else Strings.EDIT)
        setMinimumWidth(CURRENCY_DIALOG_MIN_WIDTH)
        val layout = QFormLayout(this)
        layout.addRow(Strings.NAME, nameField)
        layout.addRow(Strings.CURRENCY_CODE, cbIdField)
        nameField.textChanged.connect(this::onNameChanged)
        onNameChanged(name)
        if (lookupRate != null) {
            val row = QHBoxLayout()
            row.addWidget(rateField, 1)
            val fetch = QPushButton(Strings.CURRENCY_RATE_FROM_INTERNET)
            fetch.setAutoDefault(false)
            fetch.clicked.connect(QMetaObject.Slot0 { onFetchRate() })
            row.addWidget(fetch)
            layout.addRow(Strings.CURRENCY_RATE_TODAY, row)
            rateNote.setWordWrap(true)
            layout.addRow(rateNote)
        }
        val buttons =
            QDialogButtonBox(
                QDialogButtonBox.StandardButtons(
                    QDialogButtonBox.StandardButton.Ok,
                    QDialogButtonBox.StandardButton.Cancel,
                ),
            ).localizeStandardButtons()
        buttons.accepted.connect(this::onAccept)
        buttons.rejected.connect(this::reject)
        layout.addWidget(buttons)
    }

    private fun onNameChanged(text: String) {
        cbIdField.setPlaceholderText(CurrencyCatalog.codeFor(text)?.let(RateStrings::currencyCodeSuggested).orEmpty())
    }

    private fun onFetchRate() {
        val lookup = lookupRate ?: return
        if (nameField.text().isBlank()) {
            rateNote.setText(Strings.NAME_REQUIRED)
            return
        }
        QApplication.setOverrideCursor(QCursor(io.qt.core.Qt.CursorShape.WaitCursor))
        val result =
            try {
                lookup(nameField.text().trim(), cbIdField.text().trim().ifEmpty { null })
            } finally {
                QApplication.restoreOverrideCursor()
            }
        when (result) {
            is RateLookup.Found -> {
                rateField.setText(result.value.toPlainString())
                rateNote.setText(RateStrings.currencyRateFound(result.sourceName, Formatter.date(result.date)))
            }
            is RateLookup.Unavailable -> rateNote.setText(result.reason)
        }
    }

    private fun onAccept() {
        val nameOk =
            if (nameField.text().isBlank()) {
                QMessageBox.warning(this, windowTitle(), Strings.NAME_REQUIRED)
                false
            } else {
                true
            }
        if (nameOk && rateConfirmed()) accept()
    }

    private fun rateConfirmed(): Boolean {
        if (lookupRate == null) return true
        val text = rateField.text().trim()
        return when {
            text.isNotEmpty() && rateValue() == null -> {
                QMessageBox.warning(this, windowTitle(), Strings.CURRENCY_RATE_INVALID)
                false
            }
            text.isEmpty() ->
                QMessageBox.question(this, windowTitle(), Strings.CURRENCY_NO_RATE_QUESTION) ==
                    QMessageBox.StandardButton.Yes
            else -> true
        }
    }

    fun nameValue(): String = nameField.text()

    fun cbIdValue(): String = cbIdField.text()

    /** The typed or fetched rate, `null` when the field is empty or not a positive number. */
    fun rateValue(): Double? =
        rateField
            .text()
            .trim()
            .replace(',', '.')
            .replace(" ", "")
            .toDoubleOrNull()
            ?.takeIf { it > 0.0 }

    private companion object {
        const val CURRENCY_DIALOG_MIN_WIDTH = 420
    }
}
