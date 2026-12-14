// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.i18n.I18n
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Display formatting shared by both shells (dev_plan.md §9.8). All methods are pure and thread-safe.
 * Number separators track the active [I18n.activeLanguageCode]; dates consistently use `dd.MM.yyyy`
 * to match journal and X-Cash conventions.
 */
object Formatter {
    private const val MIN_EDITABLE_SCALE = 2
    private const val MAX_EDITABLE_SCALE = 4
    private val DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    private fun amountSymbols(): DecimalFormatSymbols {
        val code = I18n.activeLanguageCode
        val base = code.substringBefore('-')
        return when (base) {
            "ru" ->
                DecimalFormatSymbols(Locale.forLanguageTag("ru")).apply {
                    groupingSeparator = '\u00A0'
                    decimalSeparator = ','
                }
            "sr" ->
                DecimalFormatSymbols(Locale.forLanguageTag("sr")).apply {
                    groupingSeparator = '.'
                    decimalSeparator = ','
                }
            "en" ->
                DecimalFormatSymbols(Locale.US).apply {
                    groupingSeparator = ','
                    decimalSeparator = '.'
                }
            else -> DecimalFormatSymbols.getInstance(I18n.currentLocale)
        }
    }

    fun date(value: LocalDate): String = DATE_FMT.format(value)

    fun amount(
        value: BigDecimal,
        scale: Int = 2,
        roundingMode: RoundingMode = RoundingMode.HALF_UP,
    ): String {
        val targetScale = scale.coerceAtLeast(0)
        val pattern = if (targetScale == 0) "#,##0" else "#,##0.${"0".repeat(targetScale)}"
        val fmt = DecimalFormat(pattern, amountSymbols())
        fmt.roundingMode = roundingMode
        // Round via BigDecimal first: DecimalFormat misrounds (-1, 0) under RoundingMode.UP into "-0".
        return fmt.format(value.setScale(targetScale, roundingMode))
    }

    /**
     * Formats [value] for an editable amount input: 2 decimal places by default, preserving up
     * to 4 significant decimal digits when present (matching Jet 4 Currency precision), without
     * grouping separators so cursor editing on mobile stays predictable.
     */
    fun editableAmount(value: BigDecimal): String {
        val targetScale = value.stripTrailingZeros().scale().coerceIn(MIN_EDITABLE_SCALE, MAX_EDITABLE_SCALE)
        val fmt =
            DecimalFormat("0.${"0".repeat(targetScale)}", amountSymbols()).apply {
                isGroupingUsed = false
                roundingMode = RoundingMode.HALF_UP
            }
        return fmt.format(value.setScale(targetScale, RoundingMode.HALF_UP))
    }

    fun rate(value: BigDecimal): String {
        val fmt = DecimalFormat("#,##0.####", amountSymbols())
        fmt.roundingMode = RoundingMode.HALF_UP
        return fmt.format(value)
    }

    /**
     * The inverse of [amount]: accepts what the form fields hold — [amount]'s output with its
     * non-breaking-space, space or dot grouping, and comma or dot as the decimal separator —
     * and returns null when the text is not a number. Both shells must parse through here so the
     * round-trip amount() -> field -> parseAmount() works.
     */
    fun parseAmount(text: String): BigDecimal? {
        val cleaned = text.replace("\u00A0", "").replace(" ", "").trim()
        val hasComma = ',' in cleaned
        val hasDot = '.' in cleaned
        val normalized =
            when {
                hasComma && hasDot ->
                    if (cleaned.lastIndexOf(',') > cleaned.lastIndexOf('.')) {
                        cleaned.replace(".", "").replace(',', '.')
                    } else {
                        cleaned.replace(",", "")
                    }
                hasComma -> cleaned.replace(',', '.')
                else -> cleaned
            }
        return normalized.toBigDecimalOrNull()
    }
}
