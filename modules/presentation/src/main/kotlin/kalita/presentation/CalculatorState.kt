// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import java.math.BigDecimal
import java.math.MathContext

/** The four chainable binary operators of the quick calculator (§6.4's amount-field popup). */
enum class CalculatorOp(
    val symbol: String,
) {
    Add("+"),
    Subtract("−"),
    Multiply("×"),
    Divide("÷"),
}

/**
 * Pure state machine behind the quick calculator popup on the operation form's amount field
 * (dev_plan.md §6.4), mirroring X-Cash's own mini-calculator: digit entry, the four basic
 * operators — chained, so pressing one evaluates any operator already pending first — √, 1/x, %,
 * and a clear/backspace pair.
 *
 * [display] holds the current entry or evaluated number; [expression] holds the full entered
 * sequence (numbers and operators) so the user can see what has been typed and what will be
 * evaluated; [previewDisplay] and [previewValue] show the live result of evaluating the current
 * expression; [value] is [display]'s numeric reading.
 */
data class CalculatorState(
    val display: String = "0",
    private val accumulator: BigDecimal? = null,
    private val pendingOp: CalculatorOp? = null,
    private val justEvaluated: Boolean = false,
    private val prefix: String = "",
    private val currentExpr: String = "",
) {
    val value: BigDecimal get() = display.toBigDecimalOrNull() ?: BigDecimal.ZERO

    val hasOperation: Boolean get() = pendingOp != null || prefix.isNotEmpty()

    val expression: String
        get() =
            when {
                prefix.isEmpty() -> currentExpr.ifEmpty { display }
                pendingOp == null -> prefix
                currentExpr.isEmpty() -> prefix.trimEnd()
                else -> "$prefix$currentExpr"
            }

    val previewValue: BigDecimal get() = previewState.value

    val previewDisplay: String get() = previewState.display

    private val previewState: CalculatorState
        get() = if (pendingOp != null && currentExpr.isEmpty() && justEvaluated) this else evaluate()

    fun digit(d: Char): CalculatorState {
        val fresh = justEvaluated || display == "0"
        val nextDisplay = if (fresh) d.toString() else display + d
        val nextPrefix = if (justEvaluated && pendingOp == null) "" else prefix
        return copy(
            display = nextDisplay,
            justEvaluated = false,
            prefix = nextPrefix,
            currentExpr = nextDisplay,
        )
    }

    fun decimalPoint(): CalculatorState {
        val nextPrefix = if (justEvaluated && pendingOp == null) "" else prefix
        return when {
            justEvaluated ->
                copy(display = "0.", justEvaluated = false, prefix = nextPrefix, currentExpr = "0.")
            '.' in display -> this
            else -> {
                val nextDisplay = "$display."
                copy(display = nextDisplay, prefix = nextPrefix, currentExpr = nextDisplay)
            }
        }
    }

    fun toggleSign(): CalculatorState {
        val nextDisplay =
            when {
                display == "0" -> display
                display.startsWith("-") -> display.substring(1)
                else -> "-$display"
            }
        val nextPrefix = if (pendingOp == null) "" else prefix
        val nextExpr =
            if (nextPrefix.isNotEmpty() && nextDisplay.startsWith("-")) {
                "($nextDisplay)"
            } else {
                nextDisplay
            }
        return copy(display = nextDisplay, prefix = nextPrefix, currentExpr = nextExpr)
    }

    /**
     * Deletes the last character of the display — even after a seeded value, an operator or an
     * evaluation, when [justEvaluated] merely marks "a fresh digit starts a new number": the
     * owner expects "←" to edit the shown text, never to wipe it in one press.
     */
    fun backspace(): CalculatorState {
        val trimmed = display.dropLast(1).ifEmpty { "0" }
        val nextDisplay = if (trimmed == "-") "0" else trimmed
        return if (pendingOp != null && currentExpr.isNotEmpty()) {
            val nextExpr = if (nextDisplay == "0") "" else nextDisplay
            copy(display = nextDisplay, justEvaluated = false, currentExpr = nextExpr)
        } else {
            copy(
                display = nextDisplay,
                accumulator = null,
                pendingOp = null,
                justEvaluated = false,
                prefix = "",
                currentExpr = nextDisplay,
            )
        }
    }

    fun clear(): CalculatorState = CalculatorState()

    fun sqrt(): CalculatorState = unary { it.sqrt(MathContext.DECIMAL64) }

    fun reciprocal(): CalculatorState =
        unary {
            if (it.signum() == 0) {
                it
            } else {
                BigDecimal.ONE.divide(it, MathContext.DECIMAL64)
            }
        }

    /** `accumulator × value ÷ 100` with a pending operator (e.g. "200 + 10%" → 20), else `value ÷ 100`. */
    fun percent(): CalculatorState {
        val base = accumulator
        val result = if (base != null) base.multiply(value) else value
        val nextDisplay = result.divide(PERCENT_DIVISOR, MathContext.DECIMAL64).format()
        val operand = currentExpr.ifEmpty { display }
        val nextPrefix = if (pendingOp == null) "" else prefix
        val nextExpr = if (operand.endsWith("%")) nextDisplay else "$operand%"
        return copy(display = nextDisplay, justEvaluated = true, prefix = nextPrefix, currentExpr = nextExpr)
    }

    fun operator(op: CalculatorOp): CalculatorState {
        if (justEvaluated && pendingOp != null && currentExpr.isEmpty()) {
            return copy(pendingOp = op, prefix = replaceTrailingOperator(prefix, op))
        }
        val basePrefix =
            when {
                pendingOp == null -> currentExpr.ifEmpty { display }
                prefix.isEmpty() -> currentExpr.ifEmpty { display }
                else -> "$prefix${currentExpr.ifEmpty { display }}"
            }
        val resolved = resolvePending()
        return resolved.copy(
            accumulator = resolved.value,
            pendingOp = op,
            justEvaluated = true,
            prefix = "$basePrefix ${op.symbol} ",
            currentExpr = "",
        )
    }

    /** "Ok"/"=": resolves any pending operator and closes the calculation out. */
    fun evaluate(): CalculatorState =
        when {
            pendingOp == null -> copy(accumulator = null, pendingOp = null, justEvaluated = true)
            justEvaluated && currentExpr.isEmpty() ->
                copy(
                    accumulator = null,
                    pendingOp = null,
                    justEvaluated = true,
                    prefix = "${dropTrailingOperator(prefix)} =",
                    currentExpr = "",
                )
            else ->
                resolvePending().copy(
                    accumulator = null,
                    pendingOp = null,
                    justEvaluated = true,
                    prefix = "$prefix${currentExpr.ifEmpty { display }} =",
                    currentExpr = "",
                )
        }

    private fun resolvePending(): CalculatorState {
        val acc = accumulator
        val op = pendingOp
        return if (acc == null || op == null) {
            this
        } else {
            copy(display = applyOp(op, acc, value).format())
        }
    }

    companion object {
        private val PERCENT_DIVISOR = BigDecimal(100)

        /** Seeded with the amount field's current value when the popup opens, if it has one. */
        fun seeded(initial: BigDecimal?): CalculatorState =
            if (initial != null) {
                val formatted = initial.format()
                CalculatorState(display = formatted, currentExpr = formatted)
            } else {
                CalculatorState()
            }
    }
}

private inline fun CalculatorState.unary(fn: (BigDecimal) -> BigDecimal): CalculatorState {
    val nextDisplay = fn(value).format()
    return copy(display = nextDisplay, justEvaluated = true, prefix = "", currentExpr = nextDisplay)
}

private fun replaceTrailingOperator(
    prefix: String,
    op: CalculatorOp,
): String = "${dropTrailingOperator(prefix)} ${op.symbol} "

private fun dropTrailingOperator(prefix: String): String = prefix.trimEnd().dropLast(1).trimEnd()

private fun applyOp(
    op: CalculatorOp,
    a: BigDecimal,
    b: BigDecimal,
): BigDecimal =
    when (op) {
        CalculatorOp.Add -> a.add(b)
        CalculatorOp.Subtract -> a.subtract(b)
        CalculatorOp.Multiply -> a.multiply(b)
        CalculatorOp.Divide -> if (b.signum() == 0) BigDecimal.ZERO else a.divide(b, MathContext.DECIMAL64)
    }

private fun BigDecimal.format(): String = stripTrailingZeros().toPlainString()
