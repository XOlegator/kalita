// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kalita.agent.api.AgentSession
import kalita.agent.api.GetReceiptHintsTool
import kalita.agent.api.GetReceiptProposalTool
import kalita.agent.api.ProposeReceiptTool
import kalita.agent.api.ReceiptProposalInput
import kalita.agent.api.WriteMode
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private const val MAX_RECEIPT_WAIT_SECONDS = 120
private const val MILLIS_PER_SECOND = 1_000L
private const val NANOS_PER_MILLI = 1_000_000L
private const val RECEIPT_POLL_DELAY_MS = 1_000L

/**
 * `get_receipt_hints` and `get_receipt_proposal` (dev_plan.md §12.19): read-only, so available in
 * every mode. `get_receipt_proposal` can wait (`waitSeconds`, at most [MAX_RECEIPT_WAIT_SECONDS]) for the
 * person to decide while the receipt window is open, so the agent gets the feedback in the same turn.
 */
internal fun registerReceiptReadTools(
    server: Server,
    session: AgentSession,
) {
    server.addTool(
        name = "get_receipt_hints",
        description =
            "What earlier receipts taught: for each receipt line text, the budget item the person finally chose " +
                "for the same or a similar line, or else what the dictionaries suggest — with evidence count, " +
                "confidence and basis. Call it BEFORE propose_receipt and prefer a hint backed by the person's " +
                "own choices (basis exact, similar, rule, journal) over a fresh guess; basis dictionary is a match " +
                "by name, not by habit — below confidence 0.7 it is a starting point to check against the journal " +
                "or with the person.",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put("texts", arraySchema("string"))
                        put("merchant", typeSchema("string"))
                    },
                required = listOf("texts"),
            ),
        toolAnnotations = ToolAnnotations(readOnlyHint = true),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val texts = args.getValue("texts").jsonArray.map { it.jsonPrimitive.content }
        GetReceiptHintsTool(session).execute(texts, args["merchant"]?.jsonPrimitive?.contentOrNull).toCallToolResult()
    }

    server.addTool(
        name = "get_receipt_proposal",
        description =
            "The person's decision on a receipt sent with propose_receipt: status pending/saved/rejected and, once " +
                "saved, per line whether they confirmed your budget item, corrected it, added the line or removed " +
                "it. Learn from the corrections. waitSeconds (0–$MAX_RECEIPT_WAIT_SECONDS) waits while still pending.",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put("proposalId", typeSchema("string"))
                        put("waitSeconds", typeSchema("integer"))
                    },
                required = listOf("proposalId"),
            ),
        toolAnnotations = ToolAnnotations(readOnlyHint = true),
    ) { request ->
        val args = request.arguments ?: JsonObject(emptyMap())
        val id = args.getValue("proposalId").jsonPrimitive.content
        val waitMillis =
            (args["waitSeconds"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, MAX_RECEIPT_WAIT_SECONDS) *
                MILLIS_PER_SECOND
        val deadline = System.nanoTime() + waitMillis * NANOS_PER_MILLI
        var result: JsonObject
        while (true) {
            session.refresh()
            result = GetReceiptProposalTool(session).execute(id)
            val pending = result.ok() && result["status"]?.jsonPrimitive?.contentOrNull == "pending"
            if (!pending || System.nanoTime() >= deadline) break
            delay(RECEIPT_POLL_DELAY_MS)
        }
        result.toCallToolResult()
    }
}

/**
 * `propose_receipt` (dev_plan.md §12.19): shows the person a window with the receipt lines, the
 * budget items the agent picked, the total and the paying account; nothing is written until they
 * save. Registered in draft and write mode alike — the review itself is the confirmation, so no
 * elicitation is asked on top.
 */
internal fun registerProposeReceiptTool(
    server: Server,
    session: AgentSession,
    mode: WriteMode,
    device: String,
) {
    server.addTool(
        name = "propose_receipt",
        description =
            "Send a recognized receipt directly into Unified Inbox for review instead of " +
                "writing operations yourself. It creates a collapsible receipt group and opens the review " +
                "window automatically when Kalita has this database open; nothing is written until the person " +
                "saves or rejects. Resolve ids first (get_context, resolve) and call get_receipt_hints for the " +
                "line texts. Then call get_receipt_proposal (waitSeconds) to learn what was saved. Lines: text " +
                "as printed, amount as printed (positive), budgetItemId.",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put("merchant", typeSchema("string"))
                        put("date", typeSchema("string"))
                        put("currencyId", typeSchema("integer"))
                        put("accountFromId", typeSchema("integer"))
                        put("total", typeSchema("string"))
                        put("note", typeSchema("string"))
                        put("imagePath", typeSchema("string"))
                        put("cloudReceiptId", typeSchema("string"))
                        put("lines", receiptLinesSchema())
                        put("clientRequestId", typeSchema("string"))
                    },
                required = listOf("lines", "clientRequestId"),
            ),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val clientRequestId = args.getValue("clientRequestId").jsonPrimitive.content
        ProposeReceiptTool(
            session,
        ).execute(ReceiptProposalInput.fromJson(args), mode, clientRequestId, device).toCallToolResult()
    }
}

private fun receiptLinesSchema(): JsonObject =
    buildJsonObject {
        put("type", "array")
        put(
            "items",
            buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put("text", typeSchema("string"))
                        put("amount", typeSchema("string"))
                        put("budgetItemId", typeSchema("integer"))
                    },
                )
                put("required", JsonArray(listOf(JsonPrimitive("text"), JsonPrimitive("amount"))))
            },
        )
    }
