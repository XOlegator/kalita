// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kalita.agent.api.AgentSession
import kalita.agent.api.WriteLimits
import kalita.agent.api.WriteMode
import kalita.core.OperationDraft
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.time.LocalDate

// `kalita mcp` (dev_plan.md §12.12/§12.13, FR-AG2): the local stdio MCP server, over the official
// Kotlin MCP SDK, exposing the same agent-api tools the `kalita` CLI already exposes. Built here as
// a plain function returning a `Server` (not inside `McpCommand`) so tests can drive it in-process
// via the SDK's `ChannelTransport`, without stdio or a subprocess — see `McpServerTest`.

internal fun typeSchema(type: String): JsonObject = buildJsonObject { put("type", type) }

internal fun arraySchema(itemType: String): JsonObject =
    buildJsonObject {
        put("type", "array")
        put("items", typeSchema(itemType))
    }

internal fun enumArraySchema(words: List<String>): JsonObject =
    buildJsonObject {
        put("type", "array")
        put(
            "items",
            buildJsonObject {
                put("type", "string")
                put("enum", JsonArray(words.map(::JsonPrimitive)))
            },
        )
    }

internal fun operationDraftProperties(): JsonObject =
    buildJsonObject {
        put("date", typeSchema("string"))
        put("amount", typeSchema("string"))
        put("currencyId", typeSchema("integer"))
        put("budgetItemId", typeSchema("integer"))
        put("typeId", typeSchema("integer"))
        put("counterpartyId", typeSchema("integer"))
        put("accountFrom", typeSchema("integer"))
        put("accountTo", typeSchema("integer"))
        put("comment", typeSchema("string"))
    }

/**
 * Builds one [OperationDraft] from a `drafts[]` element of `add_operations`'s arguments. Mirrors
 * `kalita.agent.api.OperationDraftJson.decode` (`internal` to `agent-api`, not visible from here) —
 * every field but `amount` is optional here, same as that decode; validation is
 * [kalita.core.OperationRules.validate]'s job.
 */
internal fun decodeMcpDraft(o: JsonObject): OperationDraft =
    OperationDraft(
        date = o["date"]?.jsonPrimitive?.contentOrNull?.let(LocalDate::parse),
        amount = o["amount"]?.jsonPrimitive?.contentOrNull?.let(::BigDecimal),
        currencyId = o["currencyId"]?.jsonPrimitive?.longOrNull,
        budgetItemId = o["budgetItemId"]?.jsonPrimitive?.longOrNull,
        typeId = o["typeId"]?.jsonPrimitive?.longOrNull,
        comment = o["comment"]?.jsonPrimitive?.contentOrNull,
        counterpartyId = o["counterpartyId"]?.jsonPrimitive?.longOrNull,
        accountFrom = o["accountFrom"]?.jsonPrimitive?.longOrNull,
        accountTo = o["accountTo"]?.jsonPrimitive?.longOrNull,
    )

internal fun JsonObject.toCallToolResult(): CallToolResult =
    CallToolResult(content = listOf(TextContent(toString())), isError = !ok())

/**
 * Builds the `kalita mcp` server for one connection: [mode]/[limits]/[device] are fixed for the
 * whole process, mirroring dev_plan.md §12.14's "per-connection" setting.
 *
 * Which tools appear in `tools/list` is gated by [mode]:
 * - [WriteMode.ReadOnly] registers only read tools (including `list_cloud_receipts` and
 *   `fetch_cloud_receipt`).
 * - [WriteMode.Draft] additionally registers `add_operations`, `propose_receipt`, and
 *   `mark_cloud_receipt_processed`.
 * - [WriteMode.Write] registers everything, including `approve_inbox`, `reject_inbox`,
 *   `cleanup_cloud_receipts`, and write-only tools.
 *
 * Every handler calls [AgentSession.refresh] first so long-lived MCP processes observe live edits.
 */
internal fun buildMcpServer(
    session: AgentSession,
    mode: WriteMode,
    limits: WriteLimits,
    device: String,
    rateLookup: NewCurrencyRateLookup? = internetRateLookup,
): Server {
    val server =
        Server(
            serverInfo = Implementation(name = "kalita", version = "1.0.0"),
            options =
                ServerOptions(
                    capabilities =
                        ServerCapabilities(
                            tools = ServerCapabilities.Tools(listChanged = false),
                            resources = ServerCapabilities.Resources(listChanged = false, subscribe = false),
                            prompts = ServerCapabilities.Prompts(listChanged = false),
                        ),
                ),
        )

    registerReadTools(server, session)
    registerResources(server, session)
    registerPrompts(server)
    registerCloudReceiptPrompt(server)
    registerReceiptReadTools(server, session)
    registerCloudReceiptReadTools(server, session)
    if (mode != WriteMode.ReadOnly) {
        registerAddOperationsTool(server, session, mode, limits, device)
        registerProposeReceiptTool(server, session, mode, device)
        registerCloudReceiptDraftTools(server, session)
    }
    if (mode == WriteMode.Write) {
        registerInboxWriteTools(server, session)
        registerWriteOnlyTools(server, session, device, rateLookup)
        registerCloudReceiptWriteTools(server, session)
    }
    return server
}
