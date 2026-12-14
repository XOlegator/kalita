// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.Qt
import io.qt.gui.QHideEvent
import io.qt.gui.QKeyEvent
import io.qt.widgets.QFrame
import io.qt.widgets.QGridLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QPushButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.CalculatorOp
import kalita.presentation.CalculatorState
import kalita.presentation.Strings
import java.math.BigDecimal

/**
 * The amount field's quick calculator (dev_plan.md §6.4, the approved "improved, compact"
 * mockup of 2026-12-08): a compact 4-column grid of equal square buttons — without √ and 1/x —
 * with "C ← % Ok" as the bottom row and a two-line display showing both the entered expression
 * ([expressionDisplay]) and the live calculated result ([display]).
 *
 * While it is open, the keyboard works too: digits, `.`/`,`, the four operators, `%`, clear,
 * backspace, Enter as "Ok", Esc as cancel. [onDisplay] mirrors the current expression into the
 * amount field; [onDismiss] fires when the popup closes without "Ok", so the dialog can restore
 * the field's original text.
 */
class CalculatorPopup(
    parent: QWidget?,
    initial: BigDecimal?,
    private val onAccept: (BigDecimal) -> Unit,
    private val onDisplay: (String) -> Unit = {},
    private val onDismiss: () -> Unit = {},
) : QFrame(parent, Qt.WindowType.Popup) {
    private var state = CalculatorState.seeded(initial)
    internal val expressionDisplay = QLineEdit()
    internal val display = QLabel()
    private var accepted = false

    init {
        setFrameShape(Shape.Panel)
        setFrameShadow(Shadow.Raised)
        val outer = QVBoxLayout(this)
        outer.setContentsMargins(MARGIN, MARGIN, MARGIN, MARGIN)
        outer.setSpacing(GAP)

        expressionDisplay.setReadOnly(true)
        expressionDisplay.setFrame(false)
        expressionDisplay.setFocusPolicy(Qt.FocusPolicy.NoFocus)
        expressionDisplay.setAlignment(Qt.AlignmentFlag.AlignRight)
        expressionDisplay.setStyleSheet(
            "background: transparent; font-size: ${EXPR_FONT_PT}pt; padding: 0px $PADDING px;",
        )
        expressionDisplay.setFixedHeight(EXPR_HEIGHT)
        outer.addWidget(expressionDisplay)

        display.setAlignment(Qt.AlignmentFlag.AlignRight, Qt.AlignmentFlag.AlignVCenter)
        display.setStyleSheet("font-size: ${DISPLAY_FONT_PT}pt; padding: 0px $PADDING px;")
        display.setFixedHeight(DISPLAY_HEIGHT)
        outer.addWidget(display)

        val grid = QGridLayout()
        grid.setSpacing(GAP)
        val rows: List<List<Pair<String, () -> CalculatorState>>> =
            listOf(
                listOf(
                    "7" to { state.digit('7') },
                    "8" to { state.digit('8') },
                    "9" to { state.digit('9') },
                    "÷" to { state.operator(CalculatorOp.Divide) },
                ),
                listOf(
                    "4" to { state.digit('4') },
                    "5" to { state.digit('5') },
                    "6" to { state.digit('6') },
                    "×" to { state.operator(CalculatorOp.Multiply) },
                ),
                listOf(
                    "1" to { state.digit('1') },
                    "2" to { state.digit('2') },
                    "3" to { state.digit('3') },
                    "−" to { state.operator(CalculatorOp.Subtract) },
                ),
                listOf(
                    "0" to { state.digit('0') },
                    "±" to { state.toggleSign() },
                    "." to { state.decimalPoint() },
                    "+" to { state.operator(CalculatorOp.Add) },
                ),
                listOf(
                    "C" to { state.clear() },
                    "←" to { state.backspace() },
                    "%" to { state.percent() },
                ),
            )
        rows.forEachIndexed { rowIndex, specs ->
            specs.forEachIndexed { colIndex, (label, transform) ->
                grid.addWidget(button(label, transform), rowIndex, colIndex)
            }
        }
        val okButton = QPushButton(Strings.CALCULATOR_OK)
        okButton.setStyleSheet("color: ${accentTextColor()}; border: 1px solid ${accentBorderColor()};")
        okButton.setFixedSize(BUTTON_SIZE, BUTTON_SIZE)
        okButton.clicked.connect(QMetaObject.Slot1 { onOk() })
        grid.addWidget(okButton, rows.size - 1, rows.last().size)
        outer.addLayout(grid)

        updateDisplays()
    }

    /** The keyboard half of the mockup behavior: a key press is the same as a button press. */
    override fun keyPressEvent(event: QKeyEvent?) {
        val key = checkNotNull(event).key()
        when (key) {
            Qt.Key.Key_Escape.value() -> close()
            Qt.Key.Key_Return.value(), Qt.Key.Key_Enter.value() -> onOk()
            else ->
                keyState(key, event.text())?.let(::apply) ?: run {
                    super.keyPressEvent(event)
                }
        }
    }

    /** The state transition [key] stands for, or null when the calculator does not handle it. */
    private fun keyState(
        key: Int,
        text: String?,
    ): CalculatorState? =
        when (key) {
            Qt.Key.Key_Backspace.value() -> state.backspace()
            Qt.Key.Key_Delete.value() -> state.clear()
            else -> text?.takeIf { it.length == 1 }?.get(0)?.let(::charState)
        }

    private fun charState(c: Char): CalculatorState? =
        when (c) {
            in '0'..'9' -> state.digit(c)
            '.', ',' -> state.decimalPoint()
            '+' -> state.operator(CalculatorOp.Add)
            '-' -> state.operator(CalculatorOp.Subtract)
            '*' -> state.operator(CalculatorOp.Multiply)
            '/' -> state.operator(CalculatorOp.Divide)
            '%' -> state.percent()
            'c', 'C' -> state.clear()
            else -> null
        }

    /** A close without "Ok" — an outside click or Esc — lets the dialog restore the field. */
    override fun hideEvent(event: QHideEvent?) {
        super.hideEvent(event)
        if (!accepted) onDismiss()
    }

    private fun button(
        label: String,
        transform: () -> CalculatorState,
    ): QPushButton {
        val btn = QPushButton(label)
        if (label == CLEAR_LABEL) btn.setStyleSheet("color: ${dangerTextColor()};")
        btn.setFixedSize(BUTTON_SIZE, BUTTON_SIZE)
        btn.clicked.connect(QMetaObject.Slot1 { apply(transform()) })
        return btn
    }

    private fun apply(next: CalculatorState) {
        state = next
        updateDisplays()
        onDisplay(state.expression)
    }

    private fun updateDisplays() {
        expressionDisplay.setText(state.expression)
        expressionDisplay.end(false)
        display.setText(if (state.hasOperation) "= ${state.previewDisplay}" else state.previewDisplay)
    }

    private fun onOk() {
        accepted = true
        onAccept(state.evaluate().value)
        close()
    }

    private companion object {
        const val MARGIN = 8
        const val GAP = 4
        const val BUTTON_SIZE = 28
        const val EXPR_HEIGHT = 18
        const val EXPR_FONT_PT = 9
        const val DISPLAY_HEIGHT = 24
        const val DISPLAY_FONT_PT = 12
        const val PADDING = 2
        const val CLEAR_LABEL = "C"
    }
}
