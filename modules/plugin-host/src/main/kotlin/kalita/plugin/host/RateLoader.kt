// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.host

import kalita.core.Currency
import kalita.core.CurrencyCatalog
import kalita.core.Dataset
import kalita.i18n.I18n
import kalita.plugin.api.PluginHost
import kalita.plugin.api.RateFetchResult
import kalita.plugin.api.RateQuote
import kalita.plugin.api.RateSource
import kalita.storage.api.ChangeSetBuilder
import kalita.storage.api.Table
import java.math.BigDecimal
import java.time.LocalDate

/** Outcome of asking a [RateSource] for rates: either a reason nothing can be loaded, or what would be written. */
sealed interface RateLoadResult {
    data class Refused(
        val reason: String,
    ) : RateLoadResult

    /**
     * [inserts] are quotes the database has no rate for on that day, [updates] pair an existing
     * `Course.id` with a quote whose value differs, [unchanged] counts quotes already stored as
     * they are. [unmatched] are currencies the source did not recognise.
     */
    data class Plan(
        val inserts: List<RateQuote>,
        val updates: List<Pair<Long, RateQuote>>,
        val unchanged: Int,
        val unmatched: List<Currency>,
    ) : RateLoadResult {
        val isEmpty: Boolean get() = inserts.isEmpty() && updates.isEmpty()

        /** Every quote that changes the database. */
        val quotes: List<RateQuote> get() = inserts + updates.map { it.second }

        /** Adds the plan to [builder] — the caller submits it as one change set, undoable as one. */
        fun applyTo(builder: ChangeSetBuilder) {
            for (q in inserts) builder.insert(Table.Rates, builder.nextTempKey(), values(q))
            for ((id, q) in updates) builder.update(Table.Rates, id, values(q))
        }

        private fun values(q: RateQuote): Map<String, Any?> =
            mapOf(
                "Currency_ID" to q.currencyId,
                "Date" to q.date.atStartOfDay(),
                "Course" to q.value.toDouble(),
            )
    }
}

/** Query parameters for looking up a quote for a newly added currency ([RateLoader.quoteForNewCurrency]). */
data class NewCurrencyQuery(
    val name: String,
    val cbId: String? = null,
    val date: LocalDate,
)

/**
 * The host side of "Download rates" (dev_plan.md FR-R12), shared by every shell: checks that
 * the source's quote currency is this database's base currency, fetches, and compares with the
 * rates already stored. Nothing is written here (§9.11) — see [RateLoadResult.Plan.applyTo].
 */
object RateLoader {
    suspend fun plan(
        source: RateSource,
        host: PluginHost,
        dataset: Dataset,
        from: LocalDate,
        to: LocalDate,
    ): RateLoadResult {
        val refusalReason =
            if (from.isAfter(to)) {
                I18n.t("rates.loader.range_invalid", "Start date is after end date.")
            } else {
                refusal(source, dataset)
            }
        return if (refusalReason != null) {
            RateLoadResult.Refused(refusalReason)
        } else {
            planForValidRange(source, host, dataset, from, to)
        }
    }

    private suspend fun planForValidRange(
        source: RateSource,
        host: PluginHost,
        dataset: Dataset,
        from: LocalDate,
        to: LocalDate,
    ): RateLoadResult.Plan {
        val live = dataset.currencies.filter { !it.deleted }
        val quoteIds = live.filter(source::isQuoteCurrency).mapTo(HashSet()) { it.id }
        val targets =
            live
                .filter { it.id !in quoteIds }
                .map { if (it.cbId.isNullOrBlank()) it.copy(cbId = CurrencyCatalog.codeFor(it.name)) else it }
        if (targets.isEmpty()) return RateLoadResult.Plan(emptyList(), emptyList(), 0, emptyList())

        val fetched = source.fetch(host, targets, from, to)
        return reconcileFetchedQuotes(fetched, targets, dataset.rates.filter { !it.deleted }, to)
    }

    private fun reconcileFetchedQuotes(
        fetched: RateFetchResult,
        targets: List<Currency>,
        liveRates: List<kalita.core.Rate>,
        to: LocalDate,
    ): RateLoadResult.Plan {
        val targetIds = targets.mapTo(HashSet()) { it.id }
        val stored =
            liveRates
                .mapNotNull { r ->
                    val cid = r.currencyId
                    val date = r.date
                    if (cid != null && date != null) (cid to date) to r else null
                }.groupBy({ it.first }, { it.second })
                .mapValues { (_, rows) -> rows.maxBy { it.id } }

        val inserts = mutableListOf<RateQuote>()
        val updates = mutableListOf<Pair<Long, RateQuote>>()
        var unchanged = 0
        val seen = HashSet<Pair<Long, LocalDate>>()
        for (q in fetched.quotes) {
            if (!isAcceptableQuote(q, targetIds, to, seen)) continue
            val existing = stored[q.currencyId to q.date]
            val existingValue = existing?.value
            when {
                existing == null -> inserts += q
                existingValue != null &&
                    BigDecimal.valueOf(existingValue).compareTo(BigDecimal.valueOf(q.value.toDouble())) == 0 ->
                    unchanged++
                else -> updates += existing.id to q
            }
        }
        return RateLoadResult.Plan(inserts, updates, unchanged, fetched.unmatched)
    }

    private fun isAcceptableQuote(
        q: RateQuote,
        targetIds: Set<Long>,
        to: LocalDate,
        seen: MutableSet<Pair<Long, LocalDate>>,
    ): Boolean {
        val inScope = q.currencyId in targetIds && q.value.signum() > 0 && !q.date.isAfter(to)
        return inScope && seen.add(q.currencyId to q.date)
    }

    /** Why [source]'s rates do not belong in [dataset], `null` when they do. */
    private fun refusal(
        source: RateSource,
        dataset: Dataset,
    ): String? {
        val live = dataset.currencies.filter { !it.deleted }
        val quoteIds = live.filter(source::isQuoteCurrency).mapTo(HashSet()) { it.id }
        val base = dataset.detectBaseCurrency()
        val hasRatesInQuoteCurrency = dataset.rates.any { !it.deleted && it.currencyId in quoteIds }
        val incompatibleBase = hasRatesInQuoteCurrency || (base != null && base !in quoteIds)
        return when {
            quoteIds.isEmpty() ->
                I18n.t(
                    "rates.loader.quote_missing",
                    "{source} quotes rates in \"{currency}\", which is not in the Currencies dictionary.",
                    mapOf("source" to source.sourceName, "currency" to source.quoteCurrencyName),
                )
            incompatibleBase ->
                I18n.t(
                    "rates.loader.base_mismatch",
                    "{source} quotes rates in \"{currency}\", while this database uses another base currency — " +
                        "these rates cannot be imported.",
                    mapOf("source" to source.sourceName, "currency" to source.quoteCurrencyName),
                )
            else -> null
        }
    }

    /**
     * The rate in force on [NewCurrencyQuery.date] for a currency that is not in the database yet —
     * what "Add currency" offers to store with it, so the new currency is usable at once.
     * Never throws: a source that does not know the currency, the wrong base currency and a
     * network failure all come back as [RateLookup.Unavailable] with a reason the user can read.
     */
    suspend fun quoteForNewCurrency(
        source: RateSource,
        host: PluginHost,
        dataset: Dataset,
        query: NewCurrencyQuery,
    ): RateLookup {
        val candidate = Currency(NEW_CURRENCY_ID, query.name, CurrencyCatalog.codeOrSuggestion(query.name, query.cbId))
        val preRefusal =
            refusal(source, dataset)
                ?: if (source.isQuoteCurrency(candidate)) {
                    I18n.t(
                        "rates.loader.is_quote",
                        "This is the currency {source} quotes rates in — it does not need a rate.",
                        mapOf("source" to source.sourceName),
                    )
                } else {
                    null
                }
        return if (preRefusal != null) {
            RateLookup.Unavailable(preRefusal)
        } else {
            fetchQuoteForCandidate(source, host, candidate, query)
        }
    }

    private suspend fun fetchQuoteForCandidate(
        source: RateSource,
        host: PluginHost,
        candidate: Currency,
        query: NewCurrencyQuery,
    ): RateLookup =
        try {
            val fetched = source.fetch(host, listOf(candidate), query.date, query.date)
            val quote =
                fetched.quotes
                    .filter { it.value.signum() > 0 && !it.date.isAfter(query.date) }
                    .maxByOrNull { it.date }
            when {
                quote != null -> RateLookup.Found(quote.date, quote.value, source.sourceName)
                fetched.unmatched.isNotEmpty() ->
                    RateLookup.Unavailable(
                        I18n.t(
                            "rates.loader.unknown_currency",
                            "{source} does not recognize currency \"{currency}\" — enter its code (e.g. USD).",
                            mapOf("source" to source.sourceName, "currency" to query.name),
                        ),
                    )
                else ->
                    RateLookup.Unavailable(
                        I18n.t(
                            "rates.loader.no_rate_on_date",
                            "{source}: no rate available for this date.",
                            mapOf("source" to source.sourceName),
                        ),
                    )
            }
        } catch (e: java.io.IOException) {
            RateLookup.Unavailable(fetchError(source, e))
        } catch (e: IllegalStateException) {
            RateLookup.Unavailable(fetchError(source, e))
        } catch (e: IllegalArgumentException) {
            RateLookup.Unavailable(fetchError(source, e))
        }

    private fun fetchError(
        source: RateSource,
        e: Throwable,
    ): String =
        I18n.t(
            "rates.loader.fetch_error",
            "Failed to fetch rate ({source}): {reason}",
            mapOf("source" to source.sourceName, "reason" to (e.message ?: e)),
        )

    private const val NEW_CURRENCY_ID = Long.MIN_VALUE
}

/** Outcome of [RateLoader.quoteForNewCurrency]. */
sealed interface RateLookup {
    data class Found(
        val date: LocalDate,
        val value: BigDecimal,
        val sourceName: String,
    ) : RateLookup

    data class Unavailable(
        val reason: String,
    ) : RateLookup
}
