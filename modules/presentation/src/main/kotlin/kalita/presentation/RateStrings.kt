// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.tpl

/** Currency-rate and base-currency UI message formatters. */
object RateStrings {
    private val tplSinceLast by tpl("rates.since_last", "Since last rate ({date})")
    private val tplCodeSuggested by tpl("currency.code_suggested", "from name: {code}")
    private val tplRateFound by tpl("currency.rate_found", "{source}, rate on {date}")
    private val tplLoadDone by tpl(
        "rates.load_done",
        "Downloaded: {added} new, {updated} updated, {unchanged} unchanged",
    )
    private val tplLoadFailed by tpl("rates.load_failed", "Failed to fetch rates ({source}): {reason}")

    fun ratesPeriodSinceLast(date: String): String = tplSinceLast.format("date" to date)

    fun baseCurrencyMark(explicit: Boolean): String =
        if (explicit) Strings.BASE_CURRENCY_MARK else Strings.BASE_CURRENCY_MARK_AUTO

    fun currencyCodeSuggested(code: String): String = tplCodeSuggested.format("code" to code)

    fun currencyRateFound(
        source: String,
        date: String,
    ): String = tplRateFound.format("source" to source, "date" to date)

    fun rateLoadDone(
        added: Int,
        updated: Int,
        unchanged: Int,
    ): String = tplLoadDone.format("added" to added, "updated" to updated, "unchanged" to unchanged)

    fun rateLoadFailed(
        source: String,
        reason: String,
    ): String = tplLoadFailed.format("source" to source, "reason" to reason)
}
