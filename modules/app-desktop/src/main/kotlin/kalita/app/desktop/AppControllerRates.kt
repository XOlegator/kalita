// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.plugin.api.PluginDescriptor
import kalita.plugin.api.RateSource
import kalita.plugin.host.RateLoadResult
import kalita.plugin.host.RateLoader
import kalita.presentation.AppStrings
import kalita.presentation.HistoryStrings
import kalita.presentation.RateStrings
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.time.LocalDate

fun AppController.addRate(
    currencyId: Long,
    date: LocalDate,
    value: Double,
): SubmitResult =
    submitChange(HistoryStrings.HIST_ADD_RATE) { builder ->
        builder.insert(
            Table.Rates,
            builder.nextTempKey(),
            mapOf(
                "Currency_ID" to currencyId,
                "Date" to date.atStartOfDay(),
                "Course" to value,
            ),
        )
    }

fun AppController.updateRate(
    id: Long,
    currencyId: Long,
    date: LocalDate,
    value: Double,
): SubmitResult =
    submitChange(HistoryStrings.HIST_EDIT_RATE) { builder ->
        builder.update(
            Table.Rates,
            id,
            mapOf(
                "Currency_ID" to currencyId,
                "Date" to date.atStartOfDay(),
                "Course" to value,
            ),
        )
    }

fun AppController.hardDeleteRate(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_DELETE_RATE) { builder ->
        builder.hardDelete(Table.Rates, id)
    }

/** Rate sources among the active plugins, for «Курсы из Интернета…». */
fun AppController.rateSources(): List<Pair<PluginDescriptor, RateSource>> = plugins.extensions<RateSource>()

/** Asks [sourceId] for rates of the period and compares them with the database; nothing is written yet. */
fun AppController.planRateLoad(
    sourceId: String,
    from: LocalDate,
    to: LocalDate,
): RateLoadResult {
    val source = rateSources().firstOrNull { it.first.id == sourceId }?.second
    val dataset = currentDataset()
    return when {
        source == null -> RateLoadResult.Refused(Strings.RATE_LOAD_NO_SOURCE)
        dataset == null -> RateLoadResult.Refused(AppStrings.NO_DATABASE_OPEN)
        else ->
            try {
                runBlocking { RateLoader.plan(source, plugins.hostFor(sourceId), dataset, from, to) }
            } catch (e: IOException) {
                RateLoadResult.Refused(RateStrings.rateLoadFailed(source.sourceName, e.message ?: e.toString()))
            } catch (e: IllegalStateException) {
                RateLoadResult.Refused(RateStrings.rateLoadFailed(source.sourceName, e.message ?: e.toString()))
            } catch (e: IllegalArgumentException) {
                RateLoadResult.Refused(RateStrings.rateLoadFailed(source.sourceName, e.message ?: e.toString()))
            }
    }
}

/** Writes a [planRateLoad] result as one change set — one entry in the history, undoable as one. */
fun AppController.applyRateLoad(plan: RateLoadResult.Plan): SubmitResult =
    submitChange(HistoryStrings.HIST_LOAD_RATES) { plan.applyTo(it) }
