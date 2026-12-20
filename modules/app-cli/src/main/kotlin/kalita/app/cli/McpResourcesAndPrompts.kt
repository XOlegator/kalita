// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.GetPromptResult
import io.modelcontextprotocol.kotlin.sdk.types.PromptArgument
import io.modelcontextprotocol.kotlin.sdk.types.PromptMessage
import io.modelcontextprotocol.kotlin.sdk.types.ReadResourceResult
import io.modelcontextprotocol.kotlin.sdk.types.Role
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.TextResourceContents
import kalita.agent.api.AgentSession
import kalita.agent.api.GetContextTool
import kalita.agent.api.ListOperationsTool
import kalita.core.Dataset
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Snake/kebab-case names [dictionaryJson] accepts for `kalita://dictionaries/{name}` — distinct
 * from `DICTIONARY_KIND_WORDS` (the `add_dictionary_item` kind), because this lists every live
 * dictionary §12.13's own `get_context` bullet enumerates, including `operation-types` (fixed
 * system data, §4.3 — never a `add_dictionary_item` kind).
 */
private val DICTIONARY_RESOURCE_NAMES =
    listOf("accounts", "currencies", "counterparties", "budget-items", "operation-types")

/**
 * Same `{id, name}` shape `kalita.agent.api.GetContextTool` already returns for each dictionary —
 * duplicated here on purpose (that helper is `internal` to `agent-api`), same reasoning as
 * [decodeMcpDraft]'s own KDoc.
 */
private fun idNameJson(
    id: Long,
    name: String?,
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("name", name)
    }

/**
 * `kalita://dictionaries/{name}` (§12.13): one live dictionary as a JSON array, or `null` for an
 * unrecognised [name] — [registerResources] turns that into a resource-not-found error.
 */
private fun dictionaryJson(
    dataset: Dataset,
    name: String,
): JsonArray? =
    when (name) {
        "accounts" -> JsonArray(dataset.accounts.filter { !it.deleted }.map { idNameJson(it.id, it.name) })
        "currencies" -> JsonArray(dataset.currencies.filter { !it.deleted }.map { idNameJson(it.id, it.name) })
        "counterparties" -> JsonArray(dataset.counterparties.filter { !it.deleted }.map { idNameJson(it.id, it.name) })
        "budget-items" ->
            JsonArray(
                dataset.budgetItems.filter { !it.deleted }.map { item ->
                    buildJsonObject {
                        put("id", item.id)
                        put("name", item.name)
                        put("parentId", item.parentId)
                    }
                },
            )
        "operation-types" ->
            JsonArray(
                dataset.operationTypes.filter { !it.deleted }.map { type ->
                    buildJsonObject {
                        put("id", type.id)
                        put("name", type.name)
                        put("kind", type.kind?.name)
                    }
                },
            )
        else -> null
    }

private fun jsonResourceContents(
    uri: String,
    json: JsonElement,
): ReadResourceResult =
    ReadResourceResult(
        contents = listOf(TextResourceContents(uri = uri, mimeType = "application/json", text = json.toString())),
    )

/**
 * MCP Resources (dev_plan.md §12.13's own extra bullet, beyond the tools table): the same live data
 * [registerReadTools]'s tools expose, for MCP clients that pull context by resource URI instead of
 * (or in addition to) calling a tool — e.g. a client that attaches `kalita://context` to every
 * conversation automatically. Registered for every connection regardless of [kalita.agent.api.WriteMode]
 * — see [buildMcpServer]'s note.
 */
internal fun registerResources(
    server: Server,
    session: AgentSession,
) {
    server.addResource(
        uri = "kalita://context",
        name = "context",
        description = "Today's date, base currency and live dictionaries — same as the get_context tool.",
        mimeType = "application/json",
    ) { request ->
        session.refresh()
        jsonResourceContents(request.uri, GetContextTool.forSession(session).execute())
    }

    server.addResourceTemplate(
        uriTemplate = "kalita://dictionaries/{name}",
        name = "dictionaries",
        description = "One live dictionary by name: ${DICTIONARY_RESOURCE_NAMES.joinToString()}.",
        mimeType = "application/json",
    ) { request, variables ->
        session.refresh()
        val name = variables["name"] ?: error("missing {name} in kalita://dictionaries/{name}")
        val json = dictionaryJson(session.dataset, name) ?: error("unknown dictionary: $name")
        jsonResourceContents(request.uri, json)
    }

    // Not a resource *template*: [io.modelcontextprotocol.kotlin.sdk.utils.PathSegmentTemplateMatcher]
    // (confirmed by disassembling kotlin-sdk-core 0.16.0 — no other matcher ships) only matches plain
    // `{name}` path segments, not RFC6570 query expansion (`{?a,b,...}`) — a template spelled that way
    // simply never matches, including the bare `kalita://operations` URI with no query string at all.
    // A static resource with no filters mirrors `list_operations` called with no arguments; an agent
    // that needs the filters §12.13's own `kalita://operations?…` sketch implies should call that tool
    // directly, which already has them.
    server.addResource(
        uri = "kalita://operations",
        name = "operations",
        description = "Most recent operations, unfiltered — for filtering, call the list_operations tool instead.",
        mimeType = "application/json",
    ) { request ->
        session.refresh()
        jsonResourceContents(request.uri, ListOperationsTool(session.dataset).execute())
    }
}

private fun textPrompt(
    role: Role,
    text: String,
): PromptMessage = PromptMessage(role, TextContent(text))

/**
 * MCP Prompts (dev_plan.md §12.13's own extra bullet): canned task templates a client can surface to
 * the user ("Внести траты за день", …) instead of the user having to type the equivalent request out
 * — each one is plain guidance text for the agent, not a tool call itself. Registered for every
 * connection regardless of [kalita.agent.api.WriteMode] — a `read-only`/`draft` connection's own
 * tool gating still applies once the agent acts on the prompt.
 */
internal fun registerPrompts(server: Server) {
    server.addPrompt(
        name = "log_daily_spending",
        description = "Log daily spending: ask about today's operations and add them via a preview.",
        arguments = emptyList(),
    ) { _ ->
        GetPromptResult(
            messages =
                listOf(
                    textPrompt(
                        Role.User,
                        "Ask the user about today's income and expenses (amount, category, account, " +
                            "counterparty). Call resolve for each name to find dictionary ids or clarify " +
                            "ambiguities. Collect operations and call add_operations with dry_run=true, show " +
                            "the preview to the user, and only after confirmation call add_operations again " +
                            "without dry_run (or using the connection's draft/write mode).",
                    ),
                ),
        )
    }

    registerProcessReceiptPrompt(server)
    registerMonthlyAndSpendingPrompts(server)
}

private fun registerProcessReceiptPrompt(server: Server) {
    server.addPrompt(
        name = "process_receipt",
        description = "Process receipt: turn receipt items into categorized operations.",
        arguments =
            listOf(
                PromptArgument(
                    name = "receipt",
                    description = "Path to the receipt file or photo",
                    required = false,
                    title = null,
                ),
            ),
    ) { request ->
        val receipt = request.arguments?.get("receipt")
        val receiptLine = receipt?.let { "Receipt: $it. " }.orEmpty()
        GetPromptResult(
            messages =
                listOf(
                    textPrompt(
                        Role.User,
                        receiptLine +
                            "Recognize the receipt items from the photo/file. Call get_context and resolve " +
                            "for the payment account and categories, then get_receipt_hints for item texts " +
                            "— pick the hinted category when confidence is high. Send the receipt to " +
                            "Unified Inbox via propose_receipt: Kalita will open the review window so the " +
                            "user can adjust categories and save or reject it. Then call get_receipt_proposal " +
                            "with waitSeconds and inspect any corrections — Kalita learns for next time. Do " +
                            "not write receipt operations without review unless submitting drafts via " +
                            "add_operations(receipt=...).",
                    ),
                ),
        )
    }
}

private fun registerMonthlyAndSpendingPrompts(server: Server) {
    server.addPrompt(
        name = "monthly_summary",
        description = "Monthly summary: overview of operations and balances for a month.",
        arguments =
            listOf(
                PromptArgument(
                    name = "month",
                    description = "Month in YYYY-MM format, defaults to the current month",
                    required = false,
                    title = null,
                ),
            ),
    ) { request ->
        val month = request.arguments?.get("month")
        val monthLine = month?.let { "for $it" } ?: "for the current month"
        GetPromptResult(
            messages =
                listOf(
                    textPrompt(
                        Role.User,
                        "Gather totals $monthLine: call get_spending_summary (without dateFrom/dateTo for " +
                            "the current month, or with the month bounds $monthLine) for the category " +
                            "breakdown, then get_balances for account balances. Present the category summary " +
                            "and ending balances.",
                    ),
                ),
        )
    }

    server.addPrompt(
        name = "spending_on",
        description = "Spending on …: total expenses for a category or counterparty.",
        arguments =
            listOf(
                PromptArgument(
                    name = "category",
                    description = "Budget category or counterparty",
                    required = true,
                    title = null,
                ),
            ),
    ) { request ->
        val category = request.arguments?.get("category") ?: error("missing required argument: category")
        GetPromptResult(
            messages =
                listOf(
                    textPrompt(
                        Role.User,
                        "Call resolve(\"$category\") on budget items (and counterparties if not found), " +
                            "then call list_operations with the resolved id and read the sum from `aggregate`. " +
                            "Reply with the total amount and the period covered.",
                    ),
                ),
        )
    }
}
