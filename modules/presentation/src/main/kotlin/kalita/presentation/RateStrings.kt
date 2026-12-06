// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

/** Currency-rate and base-currency UI message formatters. */
object RateStrings {
    fun ratesPeriodSinceLast(date: String): String = "С последнего курса ($date)"

    fun baseCurrencyMark(explicit: Boolean): String =
        if (explicit) Strings.BASE_CURRENCY_MARK else Strings.BASE_CURRENCY_MARK_AUTO

    fun currencyCodeSuggested(code: String): String = "по названию: $code"

    fun currencyRateFound(
        source: String,
        date: String,
    ): String = "$source, курс на $date"

    fun rateLoadDone(
        added: Int,
        updated: Int,
        unchanged: Int,
    ): String = "Загружено: новых $added, изменённых $updated, без изменений $unchanged"

    fun rateLoadFailed(
        source: String,
        reason: String,
    ): String = "Не удалось получить курсы ($source): $reason"
}
