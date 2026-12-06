// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.statement

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

private const val THOUSANDS_TAIL_DIGITS = 3
private const val YEAR_DIGITS = 4
private const val SHORT_YEAR_MAX_LEN = 2
private const val CENTURY_BASE = 2000
private const val MAX_MONTH = 12
private const val GROUP_HOUR = 4
private const val GROUP_MINUTE = 5
private const val GROUP_SECOND = 6

/**
 * Parses a bank amount written in any common style: "-1 234,56", "1,234.56", "(12.50)",
 * "12.50-", "RSD 1.234,56", "1'234.56". Returns null for blank/unparseable text.
 * A lone separator followed by exactly three digits is read as a thousands separator
 * ("1,234" = 1234), anything else as the decimal point.
 */
internal fun parseAmount(raw: String): BigDecimal? {
    val cleaned = extractSignedAmountTokens(raw)
    val digits = cleaned?.let { normalizeAmountDigits(it.second) }
    val value = digits?.takeIf { it.isNotEmpty() && it != "." }?.toBigDecimalOrNull()
    return when {
        cleaned == null || value == null -> null
        cleaned.first -> value.negate()
        else -> value
    }
}

private fun extractSignedAmountTokens(raw: String): Pair<Boolean, String>? {
    var s =
        raw
            .trim()
            .replace('−', '-')
            .replace("\u00A0", "")
            .replace("\u202F", "")
    var negative = s.startsWith("(") && s.endsWith(")")
    if (negative) s = s.substring(1, s.length - 1)
    s = s.filter { it.isDigit() || it in ".,-+'" }
    if (s.endsWith("-")) {
        negative = !negative
        s = s.dropLast(1)
    }
    when {
        s.startsWith("-") -> {
            negative = !negative
            s = s.drop(1)
        }
        s.startsWith("+") -> s = s.drop(1)
    }
    val body = s.replace("'", "")
    return if (body.isEmpty() || body.any { it == '-' || it == '+' }) null else negative to body
}

private fun normalizeAmountDigits(s: String): String {
    val lastDot = s.lastIndexOf('.')
    val lastComma = s.lastIndexOf(',')
    val decimalAt =
        when {
            lastDot >= 0 && lastComma >= 0 -> maxOf(lastDot, lastComma)
            lastDot >= 0 -> singleSeparator(s, '.', lastDot)
            lastComma >= 0 -> singleSeparator(s, ',', lastComma)
            else -> -1
        }
    return if (decimalAt < 0) {
        s.filter { it.isDigit() }
    } else {
        s.substring(0, decimalAt).filter { it.isDigit() } + "." + s.substring(decimalAt + 1).filter { it.isDigit() }
    }
}

private fun singleSeparator(
    s: String,
    sep: Char,
    last: Int,
): Int {
    val count = s.count { it == sep }
    val tail = s.length - last - 1
    return if (count > 1 || tail == THOUSANDS_TAIL_DIGITS) -1 else last
}

private val numericDate =
    Regex("""^\s*(\d{1,4})[./\-](\d{1,2})[./\-](\d{1,4})\.?(?:[ T,]+(\d{1,2}):(\d{2})(?::(\d{2}))?)?.*$""")
private val compactDate = Regex("""^\s*(\d{4})(\d{2})(\d{2})(?:(\d{2})(\d{2})(\d{2})?)?.*$""")

/** Reads a date(-time) in yyyy-MM-dd, dd.MM.yyyy, dd/MM/yy, MM/dd/yyyy or yyyyMMdd[HHmmss] form. */
internal fun parseDateTime(
    raw: String,
    order: DateOrder,
): LocalDateTime? {
    val compact = compactDate.matchEntire(raw)
    if (compact != null && !raw.trim().contains(Regex("[./:-]"))) {
        val (y, m, d) = compact.destructured
        return buildDateTime(
            y.toInt(),
            m.toInt(),
            d.toInt(),
            listOf(
                compact.groupValues[GROUP_HOUR],
                compact.groupValues[GROUP_MINUTE],
                compact.groupValues[GROUP_SECOND],
            ),
        )
    }
    val m = numericDate.matchEntire(raw)
    return m?.let {
        val (a, b, c) = it.destructured
        val (year, month, day) =
            when {
                a.length == YEAR_DIGITS -> Triple(a.toInt(), b.toInt(), c.toInt())
                order == DateOrder.DayFirst -> Triple(fullYear(c), b.toInt(), a.toInt())
                else -> Triple(fullYear(c), a.toInt(), b.toInt())
            }
        buildDateTime(
            year,
            month,
            day,
            listOf(it.groupValues[GROUP_HOUR], it.groupValues[GROUP_MINUTE], it.groupValues[GROUP_SECOND]),
        )
    }
}

private fun fullYear(text: String): Int =
    text.toInt().let { if (text.length <= SHORT_YEAR_MAX_LEN) CENTURY_BASE + it else it }

private fun buildDateTime(
    y: Int,
    mo: Int,
    d: Int,
    hms: List<String>,
): LocalDateTime? =
    runCatching {
        LocalDate
            .of(y, mo, d)
            .atTime(hms[0].toIntOrNull() ?: 0, hms[1].toIntOrNull() ?: 0, hms[2].toIntOrNull() ?: 0)
    }.getOrNull()

/** Decides day/month order from the file's own dates: a field > 12 gives it away; default is day first. */
internal fun detectDateOrder(samples: List<String>): DateOrder =
    samples
        .asSequence()
        .mapNotNull { numericDate.matchEntire(it) }
        .filter { it.groupValues[1].length != YEAR_DIGITS }
        .firstNotNullOfOrNull { match ->
            when {
                match.groupValues[1].toInt() > MAX_MONTH -> DateOrder.DayFirst
                match.groupValues[2].toInt() > MAX_MONTH -> DateOrder.MonthFirst
                else -> null
            }
        } ?: DateOrder.DayFirst
