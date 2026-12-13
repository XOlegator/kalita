// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QMessageBox
import io.qt.widgets.QWidget
import kalita.presentation.AppStrings
import kalita.presentation.Strings

/**
 * Sets localized labels on Qt standard buttons so dialogs never fall back to unbundled Qt `.qm` strings
 * when the user switches to a custom or non-OS language.
 */
internal fun QDialogButtonBox.localizeStandardButtons(okText: String? = null): QDialogButtonBox {
    button(QDialogButtonBox.StandardButton.Ok)?.setText(okText ?: AppStrings.OK)
    button(QDialogButtonBox.StandardButton.Save)?.setText(Strings.SAVE)
    button(QDialogButtonBox.StandardButton.Apply)?.setText(Strings.APPLY)
    button(QDialogButtonBox.StandardButton.Cancel)?.setText(Strings.CANCEL)
    button(QDialogButtonBox.StandardButton.Close)?.setText(Strings.CLOSE)
    button(QDialogButtonBox.StandardButton.Yes)?.setText(AppStrings.YES)
    button(QDialogButtonBox.StandardButton.No)?.setText(AppStrings.NO)
    return this
}

/** Displays a Yes/No confirmation box with localized button labels. */
internal fun askLocalizedYesNo(
    parent: QWidget?,
    title: String,
    text: String,
): Boolean {
    val box =
        QMessageBox(
            QMessageBox.Icon.Question,
            title,
            text,
            QMessageBox.StandardButtons(QMessageBox.StandardButton.Yes, QMessageBox.StandardButton.No),
            parent,
        )
    box.button(QMessageBox.StandardButton.Yes)?.setText(AppStrings.YES)
    box.button(QMessageBox.StandardButton.No)?.setText(AppStrings.NO)
    box.setDefaultButton(QMessageBox.StandardButton.No)
    return box.exec() == QMessageBox.StandardButton.Yes.value()
}
