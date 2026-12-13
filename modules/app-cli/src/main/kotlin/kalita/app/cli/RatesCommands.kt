// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import kalita.agent.api.AgentSession
import kalita.core.Dataset
import kalita.plugin.api.Plugin
import kalita.plugin.api.PluginHttpClient
import kalita.plugin.api.PluginLogger
import kalita.plugin.api.RateSource
import kalita.plugin.host.PluginHostServices
import kalita.plugin.host.RateLoadResult
import kalita.plugin.host.RateLoader
import kalita.presentation.AgentHistoryStrings
import kalita.storage.api.SubmitResult
import kotlinx.coroutines.runBlocking
import java.io.PrintStream
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.ServiceLoader

/** `kalita rates` — parent of `load` (dev_plan.md FR-R12, the original's «Сервис → Курсы из Интернета»). */
internal class RatesCommand : CliktCommand(name = "rates") {
    override fun run() = Unit
}

/**
 * `kalita rates load --db <path> [--from yyyy-MM-dd] [--to yyyy-MM-dd] [--currency <name>]…`
 * `[--source <plugin id>] [--dry-run]` — fetches exchange rates from a [RateSource] plugin and
 * writes the new and changed ones to `Course` as one change set. Both dates default to today;
 * a day without a quote yields the rate in force on it.
 */
internal class RatesLoadCommand(
    private val out: PrintStream,
    private val err: PrintStream,
    private val plugins: () -> List<Plugin> = { ServiceLoader.load(Plugin::class.java).toList() },
    private val httpClient: () -> PluginHttpClient = { JdkPluginHttpClient() },
    private val today: () -> LocalDate = { LocalDate.now() },
) : CliktCommand(name = "load") {
    private val dbPath by option("--db").required()
    private val fromArg by option("--from")
    private val toArg by option("--to")
    private val sourceId by option("--source")
    private val currencyNames by option("--currency").multiple()
    private val dryRun by option("--dry-run").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val to = parseDate(toArg, "--to") ?: today()
        val from = parseDate(fromArg, "--from") ?: to
        val source = findRateSourceOrExit()
        val host =
            PluginHostServices(
                httpClient(),
                NoPluginSecrets,
                PluginLogger { _, _ -> },
                database = { null },
            ).forPlugin((source as Plugin).descriptor.id)

        AgentSession.open(file).use { session ->
            val dataset = session.dataset
            val plan = fetchPlanOrExit(source, host, dataset, from, to).let { only(it, dataset) }
            printPlanSummary(source, plan, dataset)
            if (!dryRun && !plan.isEmpty) {
                commitPlanOrExit(session, source, plan)
            }
        }
    }

    private fun findRateSourceOrExit(): RateSource {
        val sources = plugins().filter { it is RateSource && (sourceId == null || it.descriptor.id == sourceId) }
        return sources.firstOrNull() as? RateSource ?: run {
            err.println(
                if (sourceId == null) "no rate source plugin is available" else "no such rate source: $sourceId",
            )
            throw ProgramResult(2)
        }
    }

    private fun fetchPlanOrExit(
        source: RateSource,
        host: kalita.plugin.api.PluginHost,
        dataset: Dataset,
        from: LocalDate,
        to: LocalDate,
    ): RateLoadResult.Plan {
        val result =
            try {
                runBlocking { RateLoader.plan(source, host, dataset, from, to) }
            } catch (e: java.io.IOException) {
                failFetch(source, e)
            } catch (e: kotlinx.serialization.SerializationException) {
                failFetch(source, e)
            } catch (e: IllegalArgumentException) {
                failFetch(source, e)
            } catch (e: IllegalStateException) {
                failFetch(source, e)
            }
        return when (result) {
            is RateLoadResult.Refused -> {
                err.println(result.reason)
                throw ProgramResult(1)
            }
            is RateLoadResult.Plan -> result
        }
    }

    private fun failFetch(
        source: RateSource,
        e: Throwable,
    ): Nothing {
        err.println("Could not fetch rates (${source.sourceName}): ${e.message ?: e}")
        throw ProgramResult(1)
    }

    private fun printPlanSummary(
        source: RateSource,
        plan: RateLoadResult.Plan,
        dataset: Dataset,
    ) {
        val names = dataset.currencies.associate { it.id to (it.name ?: "id:${it.id}") }
        plan.quotes.groupBy { it.currencyId }.forEach { (currencyId, quotes) ->
            val last = quotes.maxBy { it.date }
            out.println(
                "${names[currencyId]}: ${quotes.size} rate(s), latest ${last.date} = " +
                    last.value.toPlainString(),
            )
        }
        if (plan.unmatched.isNotEmpty()) {
            out.println(
                "Missing from source (check currency code): " +
                    plan.unmatched.joinToString { it.name ?: "id:${it.id}" },
            )
        }
        out.println(
            "${source.sourceName}: new ${plan.inserts.size}, updated ${plan.updates.size}, " +
                "unchanged ${plan.unchanged}.",
        )
    }

    private fun commitPlanOrExit(
        session: AgentSession,
        source: RateSource,
        plan: RateLoadResult.Plan,
    ) {
        val submitted =
            session
                .submit(AgentHistoryStrings.loadRates(source.sourceName), RATES_DEVICE) {
                    plan.applyTo(it)
                }.result
        when (submitted) {
            is SubmitResult.Applied -> out.println("Saved to database.")
            is SubmitResult.Conflicts -> {
                err.println(
                    "Not saved: database changed while downloading " +
                        "(${submitted.conflicts.size}). Retry the command.",
                )
                throw ProgramResult(1)
            }
            is SubmitResult.Failed -> {
                err.println("Not saved: ${submitted.reason}")
                throw ProgramResult(1)
            }
        }
    }

    /** Narrows [plan] to the currencies named with `--currency` (all of them when the option is absent). */
    private fun only(
        plan: RateLoadResult.Plan,
        dataset: Dataset,
    ): RateLoadResult.Plan {
        if (currencyNames.isEmpty()) return plan
        val ids =
            currencyNames
                .map { name ->
                    dataset.currencies.firstOrNull { !it.deleted && it.name.equals(name, ignoreCase = true) }?.id
                        ?: run {
                            err.println("no such currency: $name")
                            throw ProgramResult(2)
                        }
                }.toSet()
        return plan.copy(
            inserts = plan.inserts.filter { it.currencyId in ids },
            updates = plan.updates.filter { it.second.currencyId in ids },
            unmatched = plan.unmatched.filter { it.id in ids },
        )
    }

    private fun parseDate(
        text: String?,
        option: String,
    ): LocalDate? =
        text?.let {
            try {
                LocalDate.parse(it)
            } catch (_: DateTimeParseException) {
                err.println("$option: expected yyyy-MM-dd, got $it")
                throw ProgramResult(2)
            }
        }

    private companion object {
        const val RATES_DEVICE = "cli:rates"
    }
}
