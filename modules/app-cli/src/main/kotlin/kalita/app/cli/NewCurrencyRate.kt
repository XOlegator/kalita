// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import kalita.agent.api.AddDictionaryItemRequest
import kalita.agent.api.AddDictionaryItemTool
import kalita.agent.api.AgentSession
import kalita.agent.api.CurrencyRate
import kalita.agent.api.DictionaryKind
import kalita.agent.api.WriteMode
import kalita.core.Dataset
import kalita.plugin.api.Plugin
import kalita.plugin.api.PluginLogger
import kalita.plugin.api.PluginSecretStore
import kalita.plugin.api.RateSource
import kalita.plugin.host.NewCurrencyQuery
import kalita.plugin.host.PluginHostServices
import kalita.plugin.host.RateLoader
import kalita.plugin.host.RateLookup
import kalita.presentation.AgentHistoryStrings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.util.ServiceLoader

/** Finds the rate in force on a date for a currency about to be added; `null` when no rate source is installed. */
internal typealias NewCurrencyRateLookup = (
    dataset: Dataset,
    name: String,
    cbId: String?,
    date: LocalDate,
) -> RateLookup?

internal object NoPluginSecrets : PluginSecretStore {
    override fun get(key: String): String? = null

    override fun put(
        key: String,
        value: String,
    ) = Unit

    override fun remove(key: String) = Unit
}

/** The real lookup: the first built-in [RateSource] plugin over the JDK HTTP client. */
internal val internetRateLookup: NewCurrencyRateLookup = { dataset, name, cbId, date ->
    ServiceLoader.load(Plugin::class.java).firstOrNull { it is RateSource }?.let { plugin ->
        val host =
            PluginHostServices(
                JdkPluginHttpClient(),
                NoPluginSecrets,
                PluginLogger {
                    _,
                    _,
                    ->
                },
                database = { null },
            ).forPlugin(plugin.descriptor.id)
        runBlocking {
            RateLoader.quoteForNewCurrency(
                plugin as RateSource,
                host,
                dataset,
                NewCurrencyQuery(name, cbId, date),
            )
        }
    }
}

internal data class NewDictionaryItemSpec(
    val kind: DictionaryKind,
    val name: String,
    val parentId: Long?,
    val cbId: String?,
    val explicitRate: Double?,
    val date: LocalDate,
    val clientRequestId: String,
    val device: String,
)

/**
 * `add_dictionary_item` / `kalita dict add` with what a new **currency** needs to be usable at once
 * (dev_plan.md FR-R12): unless the caller gives a rate, the one in force on [NewDictionaryItemSpec.date]
 * is looked up and stored with the currency in the same change set. A failed lookup never blocks the add —
 * the result then says why there is no rate (`rateNote`), so the agent can tell the person.
 */
internal fun addDictionaryItemWithRate(
    session: AgentSession,
    spec: NewDictionaryItemSpec,
    lookup: NewCurrencyRateLookup?,
): JsonObject {
    var rate = spec.explicitRate?.let { CurrencyRate(spec.date, it) }
    var note: String? = null
    if (spec.kind == DictionaryKind.Currency && rate == null && lookup != null) {
        when (val found = lookup(session.dataset, spec.name, spec.cbId, spec.date)) {
            is RateLookup.Found -> {
                rate = CurrencyRate(found.date, found.value.toDouble())
                note = AgentHistoryStrings.rateNote(found.sourceName, found.date.toString())
            }
            is RateLookup.Unavailable -> note = found.reason
            null -> Unit
        }
    }
    val result =
        AddDictionaryItemTool(session).execute(
            AddDictionaryItemRequest(
                kind = spec.kind,
                name = spec.name,
                parentId = spec.parentId,
                cbId = spec.cbId,
                mode = WriteMode.Write,
                clientRequestId = spec.clientRequestId,
                device = spec.device,
                rate = rate,
            ),
        )
    return if (note != null && result["rateNote"] == null) {
        JsonObject(result + ("rateNote" to JsonPrimitive(note)))
    } else {
        result
    }
}
