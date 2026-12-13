// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.CurrencyCatalog
import kalita.presentation.AgentHistoryStrings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

/** Which flat dictionary [AddDictionaryItemTool] creates a row in. Operation types are not here —
 * they are fixed system data (dev_plan.md §4.3), never agent- or user-created. */
enum class DictionaryKind { Account, BudgetItem, Counterparty, Currency }

/**
 * The value of one unit of a new currency in the database's base currency on [date] —
 * stored with it as its first `Course` row.
 */
data class CurrencyRate(
    val date: LocalDate,
    val value: Double,
)

data class AddDictionaryItemRequest(
    val kind: DictionaryKind,
    val name: String,
    val parentId: Long? = null,
    val cbId: String? = null,
    val mode: WriteMode,
    val clientRequestId: String,
    val device: String,
    val rate: CurrencyRate? = null,
)

/**
 * `add_dictionary_item` (dev_plan.md §12.13-§12.14): a new account/budget item/counterparty/
 * currency — "only by an explicit call, never 'along the way'" of `add_operations`, and write mode
 * only (no `draft` fallback, same as [UpdateOperationTool] and friends).
 */
class AddDictionaryItemTool(
    private val session: AgentSession,
) {
    fun execute(request: AddDictionaryItemRequest): JsonObject {
        val idempotency = IdempotencyLog(session.dataDirectory)
        val preFailure = idempotency.find(request.clientRequestId) ?: validateRequest(request)
        if (preFailure != null) return preFailure

        // A currency without a code silently gets no rates from any source (FR-R12): fill it from
        // the name when the caller gave none.
        val code =
            if (request.kind == DictionaryKind.Currency) {
                CurrencyCatalog.codeOrSuggestion(request.name, request.cbId)
            } else {
                request.cbId
            }
        var tempKey: TempKey? = null
        val outcome =
            session.submit(
                AgentHistoryStrings.addedDictionaryItem(request.device, nounFor(request.kind), request.name),
                request.device,
            ) { builder ->
                val createdKey = builder.nextTempKey()
                tempKey = createdKey
                builder.insert(
                    tableFor(request.kind),
                    createdKey,
                    valuesFor(request.kind, request.name, request.parentId, code),
                )
                request.rate?.let { r ->
                    builder.insert(
                        Table.Rates,
                        builder.nextTempKey(),
                        mapOf("Currency_ID" to createdKey, "Date" to r.date.atStartOfDay(), "Course" to r.value),
                    )
                }
            }
        return formatOutcome(outcome, checkNotNull(tempKey), request, code, idempotency)
    }

    private fun validateRequest(request: AddDictionaryItemRequest): JsonObject? {
        val dataset = session.dataset
        val modeFailure = requireWriteMode(request.mode)
        return when {
            modeFailure != null -> modeFailure
            request.name.isBlank() -> errorResult("missing name")
            request.kind == DictionaryKind.BudgetItem &&
                request.parentId != null &&
                dataset.budgetItem(request.parentId)?.takeIf { !it.deleted } == null ->
                errorResult("no such parent budget item: ${request.parentId}")
            request.rate != null && request.kind != DictionaryKind.Currency ->
                errorResult("rate is only for a currency")
            request.rate != null && !(request.rate.value > 0.0) ->
                errorResult("rate must be greater than zero")
            else -> null
        }
    }

    private fun formatOutcome(
        outcome: SubmitOutcome,
        tempKey: TempKey,
        request: AddDictionaryItemRequest,
        code: String?,
        idempotency: IdempotencyLog,
    ): JsonObject =
        when (val result = outcome.result) {
            is SubmitResult.Applied -> {
                val id = result.tempKeys.getValue(tempKey)
                val json =
                    buildJsonObject {
                        put("ok", true)
                        put("kind", request.kind.name)
                        put("id", id)
                        put("name", request.name)
                        if (request.kind == DictionaryKind.Currency) {
                            put("cbId", code)
                            val r = request.rate
                            if (r != null) {
                                put(
                                    "rate",
                                    buildJsonObject {
                                        put("date", r.date.toString())
                                        put("value", r.value)
                                    },
                                )
                            } else {
                                put("rateHint", NO_RATE_HINT)
                            }
                        }
                        put("changeSetId", outcome.changeSetId.toString())
                    }
                idempotency.record(request.clientRequestId, json)
                json
            }
            is SubmitResult.Conflicts -> errorResult("conflicts: ${result.conflicts.size} field(s) changed since read")
            is SubmitResult.Failed -> errorResult(result.reason)
        }

    private companion object {
        const val NO_RATE_HINT =
            "No exchange rate was stored for this currency: amounts in it will have no converted value " +
                "until a rate is added (pass `rate`, or run `kalita rates load`)."
    }

    private fun tableFor(kind: DictionaryKind): Table =
        when (kind) {
            DictionaryKind.Account -> Table.Accounts
            DictionaryKind.BudgetItem -> Table.BudgetItems
            DictionaryKind.Counterparty -> Table.People
            DictionaryKind.Currency -> Table.Currencies
        }

    private fun valuesFor(
        kind: DictionaryKind,
        name: String,
        parentId: Long?,
        cbId: String?,
    ): Map<String, Any?> =
        when (kind) {
            DictionaryKind.Account -> mapOf("Name" to name)
            DictionaryKind.BudgetItem -> mapOf("Name" to name, "Parent_ID" to parentId)
            DictionaryKind.Counterparty -> mapOf("Name" to name)
            DictionaryKind.Currency -> mapOf("Name" to name, "CB_ID" to cbId)
        }

    private fun nounFor(kind: DictionaryKind): String =
        when (kind) {
            DictionaryKind.Account -> AgentHistoryStrings.NOUN_ACCOUNT
            DictionaryKind.BudgetItem -> AgentHistoryStrings.NOUN_CATEGORY
            DictionaryKind.Counterparty -> AgentHistoryStrings.NOUN_COUNTERPARTY
            DictionaryKind.Currency -> AgentHistoryStrings.NOUN_CURRENCY
        }
}
