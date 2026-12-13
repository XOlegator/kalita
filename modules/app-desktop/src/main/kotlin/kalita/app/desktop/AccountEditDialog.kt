// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QDate
import io.qt.core.QMetaObject
import io.qt.widgets.QCheckBox
import io.qt.widgets.QDateEdit
import io.qt.widgets.QDialog
import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QFormLayout
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QMessageBox
import io.qt.widgets.QWidget
import kalita.presentation.Strings
import java.time.LocalDate

/** Add or edit an account, including its optional local closing date (stored in `DatabaseSettings`). */
class AccountEditDialog(
    parent: QWidget?,
    name: String,
    closedOn: LocalDate?,
    isNew: Boolean = name.isEmpty(),
) : QDialog(parent) {
    internal val nameField = QLineEdit(name)
    internal val closedCheck = QCheckBox(Strings.ACCOUNT_CLOSED_CHECK)
    internal val closedDateEdit = QDateEdit()

    init {
        setWindowTitle(if (isNew) Strings.ADD else Strings.EDIT)
        setMinimumWidth(ACCOUNT_DIALOG_MIN_WIDTH)
        val layout = QFormLayout(this)
        layout.addRow(Strings.NAME, nameField)

        val dateRow = QHBoxLayout()
        val initial = closedOn ?: LocalDate.now()
        closedDateEdit.setCalendarPopup(true)
        closedDateEdit.setDisplayFormat("dd.MM.yyyy")
        closedDateEdit.setDate(QDate(initial.year, initial.monthValue, initial.dayOfMonth))
        closedCheck.setChecked(closedOn != null)
        closedDateEdit.setEnabled(closedOn != null)
        closedCheck.toggled.connect(QMetaObject.Slot1 { checked: Boolean -> closedDateEdit.setEnabled(checked) })
        dateRow.addWidget(closedCheck)
        dateRow.addWidget(closedDateEdit, 1)
        layout.addRow(Strings.ACCOUNT_CLOSED_ON, dateRow)

        val hint = QLabel(Strings.ACCOUNT_CLOSED_HINT)
        hint.setWordWrap(true)
        layout.addRow(hint)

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

    private fun onAccept() {
        if (nameField.text().isBlank()) {
            QMessageBox.warning(this, windowTitle(), Strings.NAME_REQUIRED)
            return
        }
        accept()
    }

    fun nameValue(): String = nameField.text()

    fun closedOnValue(): LocalDate? =
        if (!closedCheck.isChecked) {
            null
        } else {
            closedDateEdit.date().let { LocalDate.of(it.year(), it.month(), it.day()) }
        }

    private companion object {
        const val ACCOUNT_DIALOG_MIN_WIDTH = 420
    }
}
