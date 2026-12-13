// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.plugin.api.PluginHost
import kalita.plugin.api.PluginLogger
import kalita.plugin.api.PluginSecretStore
import kalita.plugin.host.NewCurrencyQuery
import kalita.plugin.host.PluginHostServices
import kalita.plugin.host.RateLoadResult
import kalita.plugin.host.RateLoader
import kalita.plugin.host.RateLookup
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AppStrings
import kalita.presentation.HistoryStrings
import kalita.presentation.RateStrings
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kalita.storage.local.defaultDataDirectory
import kalita.storage.local.toDataset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.time.LocalDate

private object NoPluginSecrets : PluginSecretStore {
    override fun get(key: String): String? = null

    override fun put(
        key: String,
        value: String,
    ) = Unit

    override fun remove(key: String) = Unit
}

private fun AndroidAppController.rateHost(): PluginHost =
    PluginHostServices(
        rateHttpClient,
        NoPluginSecrets,
        PluginLogger { _, _ -> },
        database = { null },
    ).forPlugin(rateSource.descriptor.id)

/** The rate in force on [date] for a currency not added yet («Из Интернета» in the add form). Never throws. */
suspend fun AndroidAppController.lookupNewCurrencyRate(
    name: String,
    cbId: String?,
    date: LocalDate = LocalDate.now(),
): RateLookup {
    val dataset =
        session?.snapshot?.toDataset(defaultDataDirectory(databaseFile))
            ?: return RateLookup.Unavailable(AppStrings.NO_DATABASE_OPEN)
    return withContext(ioDispatcher) {
        RateLoader.quoteForNewCurrency(rateSource, rateHost(), dataset, NewCurrencyQuery(name, cbId, date))
    }
}

/**
 * «Курсы из Интернета»: fetches the rates of [from]..[to] for every currency and writes the new
 * and changed ones as one change set. Returns a line for the user either way.
 */
suspend fun AndroidAppController.loadRates(
    from: LocalDate = LocalDate.now(),
    to: LocalDate = from,
): String {
    val dataset = session?.snapshot?.toDataset(defaultDataDirectory(databaseFile)) ?: return AppStrings.NO_DATABASE_OPEN
    val loaded =
        runCatching {
            withContext(ioDispatcher) { RateLoader.plan(rateSource, rateHost(), dataset, from, to) }
        }
    val err = loaded.exceptionOrNull()
    if (err is CancellationException) throw err
    return if (err != null) {
        RateStrings.rateLoadFailed(rateSource.sourceName, err.message ?: err.toString())
    } else {
        when (val result = loaded.getOrThrow()) {
            is RateLoadResult.Refused -> result.reason
            is RateLoadResult.Plan -> applyRatePlan(result)
        }
    }
}

private fun AndroidAppController.applyRatePlan(plan: RateLoadResult.Plan): String {
    val unmatched =
        if (plan.unmatched.isEmpty()) {
            ""
        } else {
            val names = plan.unmatched.joinToString { it.name ?: "id:${it.id}" }
            "\n${Strings.RATE_LOAD_UNMATCHED}: $names"
        }
    if (plan.isEmpty) return "${Strings.RATE_LOAD_NOTHING_NEW}$unmatched"
    return when (val submitted = submitChange(HistoryStrings.HIST_LOAD_RATES) { plan.applyTo(it) }) {
        is SubmitResult.Applied ->
            RateStrings.rateLoadDone(plan.inserts.size, plan.updates.size, plan.unchanged) + unmatched
        is SubmitResult.Conflicts -> AndroidUiStrings.ratesWriteFailed(null)
        is SubmitResult.Failed -> AndroidUiStrings.ratesWriteFailed(submitted.reason)
    }
}
