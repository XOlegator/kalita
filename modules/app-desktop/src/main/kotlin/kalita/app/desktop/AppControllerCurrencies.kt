// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.core.CurrencyCatalog
import kalita.plugin.host.NewCurrencyQuery
import kalita.plugin.host.RateLoader
import kalita.plugin.host.RateLookup
import kalita.presentation.AppStrings
import kalita.presentation.HistoryStrings
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kalita.storage.local.DatabaseSettings
import kalita.storage.local.toDataset
import kotlinx.coroutines.runBlocking
import java.time.LocalDate

/**
 * Adds a currency with its ISO/CB code ([CurrencyCatalog]) and optional initial rate on [rateDate]
 * in one change set.
 */
fun AppController.addCurrency(
    name: String,
    cbId: String?,
    rate: Double? = null,
    rateDate: LocalDate = LocalDate.now(),
): SubmitResult =
    submitChange(HistoryStrings.histAddCurrency(name)) { builder ->
        val key = builder.nextTempKey()
        builder.insert(
            Table.Currencies,
            key,
            buildMap {
                put("Name", name)
                put("CB_ID", CurrencyCatalog.codeOrSuggestion(name, cbId))
            },
        )
        if (rate != null && rate > 0.0) {
            builder.insert(
                Table.Rates,
                builder.nextTempKey(),
                mapOf(
                    "Currency_ID" to key,
                    "Date" to rateDate.atStartOfDay(),
                    "Course" to rate,
                ),
            )
        }
    }

/**
 * The rate in force on [date] for a currency not added yet, from the first active rate source.
 */
fun AppController.lookupNewCurrencyRate(
    name: String,
    cbId: String?,
    date: LocalDate = LocalDate.now(),
): RateLookup {
    val pair = rateSources().firstOrNull()
    val dataset = currentDataset()
    return when {
        pair == null -> RateLookup.Unavailable(Strings.RATE_LOAD_NO_SOURCE)
        dataset == null -> RateLookup.Unavailable(AppStrings.NO_DATABASE_OPEN)
        else ->
            runBlocking {
                RateLoader.quoteForNewCurrency(
                    pair.second,
                    plugins.hostFor(pair.first.id),
                    dataset,
                    NewCurrencyQuery(name, cbId, date),
                )
            }
    }
}

fun AppController.updateCurrency(
    id: Long,
    name: String,
    cbId: String?,
): SubmitResult =
    submitChange(HistoryStrings.HIST_EDIT_CURRENCY) { builder ->
        builder.update(Table.Currencies, id, mapOf("Name" to name, "CB_ID" to cbId))
    }

fun AppController.softDeleteCurrency(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_DELETE_CURRENCY) { builder ->
        builder.softDelete(Table.Currencies, id)
    }

fun AppController.restoreCurrency(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_RESTORE_CURRENCY) { builder ->
        builder.restore(Table.Currencies, id)
    }

/** The base currency in effect, and whether the user set it (`true`) or it was detected. */
fun AppController.baseCurrency(): Pair<Long?, Boolean> {
    val dataset = currentDataset()
    return if (dataset ==
        null
    ) {
        null to false
    } else {
        dataset.detectBaseCurrency() to (dataset.explicitBaseCurrency() != null)
    }
}

/** Sets the base currency for this database ([currencyId]) or returns it to automatic detection (`null`). */
fun AppController.setBaseCurrency(currencyId: Long?): Unit =
    synchronized(this) {
        val sess = session
        val dir = currentDataDirectory
        val current = mutableState.value as? AppState.Ready
        if (sess != null && dir != null && current != null) {
            DatabaseSettings(dir).baseCurrencyId = currencyId
            val dataset = sess.snapshot.toDataset(dir)
            feedPresenters(dataset)
            mutableState.value = current.copy(dataset = dataset)
        }
    }
