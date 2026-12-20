// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kalita.agent.api.AgentSession
import kalita.agent.api.GetBalancesTool
import kalita.agent.api.GetContextTool
import kalita.agent.api.GetSpendingSummaryTool
import kalita.agent.api.ListInboxTool
import kalita.agent.api.ListOperationsQuery
import kalita.agent.api.ListOperationsTool
import kalita.agent.api.ResolveKind
import kalita.agent.api.ResolveTool
import kalita.core.RateService
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import java.math.BigDecimal
import java.time.LocalDate

private const val DEFAULT_RESOLVE_LIMIT = 10
private const val DEFAULT_LIST_LIMIT = 50

private val RESOLVE_KIND_WORDS = listOf("account", "budget_item", "currency", "counterparty", "operation_type")

/**
 * Snake_case MCP wire spelling for [ResolveKind] — distinct from `parseResolveKind` in
 * Commands.kt (the CLI's own `--kind` flag spelling), because this is the model-facing MCP tool
 * contract, not a CLI flag.
 */
private fun parseResolveKindMcp(s: String): ResolveKind =
    when (s) {
        "account" -> ResolveKind.Account
        "budget_item" -> ResolveKind.BudgetItem
        "currency" -> ResolveKind.Currency
        "counterparty" -> ResolveKind.Counterparty
        "operation_type" -> ResolveKind.OperationType
        else -> error("unknown kind: $s")
    }

internal fun registerReadTools(
    server: Server,
    session: AgentSession,
) {
    registerGetContextAndResolveTools(server, session)
    registerListOperationsTool(server, session)
    registerBalancesAndSummaryTools(server, session)
    registerListInboxTool(server, session)
}

private fun registerGetContextAndResolveTools(
    server: Server,
    session: AgentSession,
) {
    server.addTool(
        name = "get_context",
        description =
            "Today's date, base currency, live dictionaries (accounts, currencies, counterparties, " +
                "budget tree, operation types), and cloudReceiptInbox status when Nextcloud companion " +
                "mode is active.",
        inputSchema = ToolSchema(),
        toolAnnotations = ToolAnnotations(readOnlyHint = true),
    ) { _ ->
        session.refresh()
        GetContextTool.forSession(session).execute().toCallToolResult()
    }

    server.addTool(
        name = "resolve",
        description =
            "Name lookup across one or more dictionaries with a match confidence, for " +
                "disambiguation before calling a write tool.",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put("query", typeSchema("string"))
                        put("kinds", enumArraySchema(RESOLVE_KIND_WORDS))
                        put("limit", typeSchema("integer"))
                    },
                required = listOf("query", "kinds"),
            ),
        toolAnnotations = ToolAnnotations(readOnlyHint = true),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val query = args.getValue("query").jsonPrimitive.content
        val kinds =
            args
                .getValue("kinds")
                .jsonArray
                .map { parseResolveKindMcp(it.jsonPrimitive.content) }
                .toSet()
        val limit = args["limit"]?.jsonPrimitive?.intOrNull ?: DEFAULT_RESOLVE_LIMIT
        ResolveTool(session.dataset).execute(query, kinds, limit).toCallToolResult()
    }
}

private fun registerListOperationsTool(
    server: Server,
    session: AgentSession,
) {
    server.addTool(
        name = "list_operations",
        description =
            "Journal search by date/account/budget item/currency/counterparty/type/amount/comment, " +
                "paginated, with aggregate sums.",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put("dateFrom", typeSchema("string"))
                        put("dateTo", typeSchema("string"))
                        put("budgetItemIds", arraySchema("integer"))
                        put("accountIds", arraySchema("integer"))
                        put("currencyIds", arraySchema("integer"))
                        put("counterpartyIds", arraySchema("integer"))
                        put("typeIds", arraySchema("integer"))
                        put("amountMin", typeSchema("string"))
                        put("amountMax", typeSchema("string"))
                        put("commentSubstring", typeSchema("string"))
                        put("offset", typeSchema("integer"))
                        put("limit", typeSchema("integer"))
                    },
            ),
        toolAnnotations = ToolAnnotations(readOnlyHint = true),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())

        fun longSet(key: String): Set<Long> =
            args[key]
                ?.jsonArray
                ?.map { it.jsonPrimitive.long }
                ?.toSet()
                .orEmpty()
        ListOperationsTool(session.dataset)
            .execute(
                ListOperationsQuery(
                    dateFrom = args["dateFrom"]?.jsonPrimitive?.contentOrNull?.let(LocalDate::parse),
                    dateTo = args["dateTo"]?.jsonPrimitive?.contentOrNull?.let(LocalDate::parse),
                    budgetItemIds = longSet("budgetItemIds"),
                    accountIds = longSet("accountIds"),
                    currencyIds = longSet("currencyIds"),
                    counterpartyIds = longSet("counterpartyIds"),
                    typeIds = longSet("typeIds"),
                    amountMin = args["amountMin"]?.jsonPrimitive?.contentOrNull?.let(::BigDecimal),
                    amountMax = args["amountMax"]?.jsonPrimitive?.contentOrNull?.let(::BigDecimal),
                    commentSubstring = args["commentSubstring"]?.jsonPrimitive?.contentOrNull,
                    offset = args["offset"]?.jsonPrimitive?.intOrNull ?: 0,
                    limit = args["limit"]?.jsonPrimitive?.intOrNull ?: DEFAULT_LIST_LIMIT,
                ),
            ).toCallToolResult()
    }
}

private fun registerBalancesAndSummaryTools(
    server: Server,
    session: AgentSession,
) {
    server.addTool(
        name = "get_balances",
        description = "Account balances per currency and the total in the reduction currency.",
        inputSchema = ToolSchema(properties = buildJsonObject { put("reductionCurrencyId", typeSchema("integer")) }),
        toolAnnotations = ToolAnnotations(readOnlyHint = true),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val reductionCurrencyId = args["reductionCurrencyId"]?.jsonPrimitive?.longOrNull
        val tool = GetBalancesTool(session.dataset)
        val result = if (reductionCurrencyId != null) tool.execute(reductionCurrencyId) else tool.execute()
        result.toCallToolResult()
    }

    server.addTool(
        name = "get_spending_summary",
        description =
            "Income/expense totals by budget item for a period, defaulting to the current month. " +
                "Period-to-period comparison and the rest of dev_plan.md §12.8's analytics wait for release 1.5.",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put("dateFrom", typeSchema("string"))
                        put("dateTo", typeSchema("string"))
                        put("reductionCurrencyId", typeSchema("integer"))
                    },
            ),
        toolAnnotations = ToolAnnotations(readOnlyHint = true),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        GetSpendingSummaryTool(session.dataset)
            .execute(
                dateFrom = args["dateFrom"]?.jsonPrimitive?.contentOrNull?.let(LocalDate::parse),
                dateTo = args["dateTo"]?.jsonPrimitive?.contentOrNull?.let(LocalDate::parse),
                reductionCurrencyId =
                    args["reductionCurrencyId"]?.jsonPrimitive?.longOrNull
                        ?: RateService.of(session.dataset).baseCurrencyId,
            ).toCallToolResult()
    }
}

private fun registerListInboxTool(
    server: Server,
    session: AgentSession,
) {
    server.addTool(
        name = "list_inbox",
        description =
            "Pending drafts in Unified Inbox awaiting confirmation (with `groupId`, " +
                "`receipt` metadata, `bankTx`, and `possibleDuplicates`). An entry's `possibleDuplicates` " +
                "lists journal rows that may already be the same purchase — show them before confirming; " +
                "with `wholeReceipt: true` those rows match the receipt group (`groupId` / " +
                "`clientRequestId`), not one line.",
        inputSchema = ToolSchema(),
        toolAnnotations = ToolAnnotations(readOnlyHint = true),
    ) { _ ->
        session.refresh()
        ListInboxTool(session).execute().toCallToolResult()
    }
}
