// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QPoint
import io.qt.gui.QColor
import io.qt.widgets.QLineEdit
import kalita.presentation.Formatter
import kalita.presentation.Strings
import java.math.BigDecimal

/**
 * The operation form's amount field with the calculator button inside it — a trailing [QLineEdit]
 * action, the same in-field button arrangement as the original X-Cash and the approved mockups
 * of 2026-12-08, not a separate button outside the field.
 *
 * The button opens [CalculatorPopup] right below the field, aligned to the field's own left edge;
 * a close without "Ok" (outside click, Esc) restores the text the field had before the popup was
 * opened, so an abandoned calculation leaves no half-typed expression behind.
 */
internal class AmountField : QLineEdit() {
    private var popup: CalculatorPopup? = null
    private var textBeforePopup: String? = null

    init {
        setPlaceholderText("0,00")
        val action =
            checkNotNull(
                addAction(
                    MaterialIcons.icon("calculate", QColor(accentTextColor())),
                    ActionPosition.TrailingPosition,
                ),
            )
        action.setToolTip(Strings.CALCULATOR)
        action.triggered.connect(QMetaObject.Slot0 { openCalculator() })
    }

    /** Opens the calculator below the field, its left edge on this field's left edge. */
    fun openCalculator() {
        if (popup != null) return
        textBeforePopup = text()
        val initial = parseAmount(text())
        var opened: CalculatorPopup? = null

        // A closed popup stays a child widget until detached; detaching lets a reopen start clean.
        fun release() {
            opened?.setParent(null)
            popup = null
        }
        val fresh =
            CalculatorPopup(
                this,
                initial,
                onAccept = { result ->
                    setText(Formatter.amount(result))
                    release()
                },
                onDisplay = { shown ->
                    // The live mirror of the popup's display — keyboard entry lands in the field too.
                    setText(shown.replace('.', ','))
                },
                onDismiss = {
                    textBeforePopup?.let(::setText)
                    release()
                },
            )
        opened = fresh
        popup = fresh
        fresh.move(mapToGlobal(QPoint(0, height())))
        fresh.show()
    }

    private fun parseAmount(text: String): BigDecimal? =
        text
            .replace(" ", "")
            .replace(",", ".")
            .trim()
            .toBigDecimalOrNull()
}
