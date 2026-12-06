// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.Qt
import io.qt.widgets.QFrame
import io.qt.widgets.QGridLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QPushButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.CalculatorOp
import kalita.presentation.CalculatorState
import kalita.presentation.Strings
import java.math.BigDecimal

/**
 * The amount field's quick calculator (dev_plan.md §6.4), the same popup X-Cash's own
 * "Добавление" dialog opens from a small button next to the amount — digits, the four basic
 * operators (chained), √, 1/x, %, clear/backspace, and "Ok" to write the result back.
 *
 * A [Qt.WindowType.Popup] top-level widget, the same mechanism `QComboBox`'s own dropdown uses:
 * it grabs the pointer and closes itself on an outside click, with no extra wiring needed here.
 */
class CalculatorPopup(
    parent: QWidget?,
    initial: BigDecimal?,
    private val onAccept: (BigDecimal) -> Unit,
) : QFrame(parent, Qt.WindowType.Popup) {
    private var state = CalculatorState.seeded(initial)
    private val display = QLabel()

    init {
        setFrameShape(Shape.Panel)
        setFrameShadow(Shadow.Raised)
        val outer = QVBoxLayout(this)

        display.setAlignment(Qt.AlignmentFlag.AlignRight)
        display.setStyleSheet("font-size: 16pt; padding: 4px;")
        outer.addWidget(display)

        val grid = QGridLayout()
        grid.setSpacing(2)
        val rows: List<List<Pair<String, () -> CalculatorState>>> =
            listOf(
                listOf(
                    "7" to { state.digit('7') },
                    "8" to { state.digit('8') },
                    "9" to { state.digit('9') },
                    "/" to { state.operator(CalculatorOp.Divide) },
                    "sqrt" to { state.sqrt() },
                ),
                listOf(
                    "4" to { state.digit('4') },
                    "5" to { state.digit('5') },
                    "6" to { state.digit('6') },
                    "*" to { state.operator(CalculatorOp.Multiply) },
                    "%" to { state.percent() },
                ),
                listOf(
                    "1" to { state.digit('1') },
                    "2" to { state.digit('2') },
                    "3" to { state.digit('3') },
                    "-" to { state.operator(CalculatorOp.Subtract) },
                    "1/x" to { state.reciprocal() },
                ),
                listOf(
                    "0" to { state.digit('0') },
                    "+/-" to { state.toggleSign() },
                    "." to { state.decimalPoint() },
                    "+" to { state.operator(CalculatorOp.Add) },
                    "C" to { state.clear() },
                ),
            )
        rows.forEachIndexed { rowIndex, specs ->
            specs.forEachIndexed { colIndex, (label, op) ->
                button(grid, rowIndex, colIndex, label, op)
            }
        }

        val backButton = QPushButton("<-")
        backButton.clicked.connect(QMetaObject.Slot1 { apply(state.backspace()) })
        grid.addWidget(backButton, rows.size, 0, 1, BACK_COLUMN_SPAN)

        val okButton = QPushButton(Strings.CALCULATOR_OK)
        okButton.clicked.connect(QMetaObject.Slot1 { onOk() })
        grid.addWidget(okButton, rows.size, BACK_COLUMN_SPAN, 1, OK_COLUMN_SPAN)

        outer.addLayout(grid)
        refreshDisplay()
    }

    private fun button(
        grid: QGridLayout,
        row: Int,
        col: Int,
        label: String,
        transform: () -> CalculatorState,
    ) {
        val btn = QPushButton(label)
        btn.clicked.connect(QMetaObject.Slot1 { apply(transform()) })
        grid.addWidget(btn, row, col)
    }

    private fun apply(next: CalculatorState) {
        state = next
        refreshDisplay()
    }

    private fun refreshDisplay() {
        display.setText(state.display)
    }

    private fun onOk() {
        onAccept(state.evaluate().value)
        close()
    }

    private companion object {
        const val BACK_COLUMN_SPAN = 3
        const val OK_COLUMN_SPAN = 2
    }
}
