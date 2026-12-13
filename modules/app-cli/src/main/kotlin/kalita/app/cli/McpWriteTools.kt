// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import io.modelcontextprotocol.kotlin.sdk.server.ClientConnection
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.ElicitRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.ElicitResult
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kalita.agent.api.AddOperationsRequest
import kalita.agent.api.AddOperationsTool
import kalita.agent.api.AgentSession
import kalita.agent.api.ApproveInboxTool
import kalita.agent.api.DeleteOperationTool
import kalita.agent.api.DictionaryKind
import kalita.agent.api.ReceiptGroupInput
import kalita.agent.api.RejectInboxTool
import kalita.agent.api.RestoreOperationTool
import kalita.agent.api.UndoChangesTool
import kalita.agent.api.UpdateOperationTool
import kalita.agent.api.WriteLimits
import kalita.agent.api.WriteMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.time.LocalDate

private val DICTIONARY_KIND_WORDS = listOf("account", "budget_item", "counterparty", "currency")

private data class WriteToolConfig(
    val mode: WriteMode,
    val limits: WriteLimits,
    val device: String,
)

/**
 * Snake_case MCP wire spelling for [DictionaryKind] — distinct from `parseDictionaryKind` in
 * Commands.kt (the CLI's own `--kind` flag spelling), same reasoning as `parseResolveKindMcp`.
 */
private fun parseDictionaryKindMcp(s: String): DictionaryKind =
    when (s) {
        "account" -> DictionaryKind.Account
        "budget_item" -> DictionaryKind.BudgetItem
        "counterparty" -> DictionaryKind.Counterparty
        "currency" -> DictionaryKind.Currency
        else -> error("unknown kind: $s")
    }

internal fun registerAddOperationsTool(
    server: Server,
    session: AgentSession,
    mode: WriteMode,
    limits: WriteLimits,
    device: String,
) {
    server.addTool(
        name = "add_operations",
        description =
            "Add one or more operations, as drafts in unified «Входящие черновики» or straight to the " +
                "database, with validation, per-operation/daily limits, a dry-run preview and idempotent replay. " +
                "In draft mode, optional `receipt` or `groupId` groups expense lines into a receipt.",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put(
                            "drafts",
                            buildJsonObject {
                                put("type", "array")
                                put("minItems", 1)
                                put(
                                    "items",
                                    buildJsonObject {
                                        put("type", "object")
                                        put("properties", operationDraftProperties())
                                        put("required", JsonArray(listOf(JsonPrimitive("amount"))))
                                    },
                                )
                            },
                        )
                        put(
                            "receipt",
                            buildJsonObject {
                                put("type", "object")
                                put(
                                    "properties",
                                    buildJsonObject {
                                        put("merchant", typeSchema("string"))
                                        put("total", typeSchema("string"))
                                        put("imagePath", typeSchema("string"))
                                        put("note", typeSchema("string"))
                                        put("mergeByItem", typeSchema("boolean"))
                                    },
                                )
                            },
                        )
                        put("groupId", typeSchema("string"))
                        put("dryRun", typeSchema("boolean"))
                        put("clientRequestId", typeSchema("string"))
                    },
                required = listOf("drafts", "clientRequestId"),
            ),
    ) { request ->
        session.refresh()
        val config = WriteToolConfig(mode, limits, device)
        executeAddOperations(server, session, config, request.arguments ?: JsonObject(emptyMap())).toCallToolResult()
    }
}

private suspend fun ClientConnection.executeAddOperations(
    server: Server,
    session: AgentSession,
    config: WriteToolConfig,
    args: JsonObject,
): JsonObject {
    val drafts = args.getValue("drafts").jsonArray.map { decodeMcpDraft(it.jsonObject) }
    val dryRun = args["dryRun"]?.jsonPrimitive?.booleanOrNull ?: false
    val clientRequestId = args.getValue("clientRequestId").jsonPrimitive.content
    val receipt = decodeMcpReceipt(args["receipt"] as? JsonObject)
    val groupId = args["groupId"]?.jsonPrimitive?.contentOrNull
    val tool = AddOperationsTool(session)
    val preview =
        tool.execute(
            AddOperationsRequest(
                drafts = drafts,
                mode = config.mode,
                limits = config.limits,
                dryRun = true,
                clientRequestId = clientRequestId,
                device = config.device,
                receipt = receipt,
                groupId = groupId,
            ),
        )
    val isFreshPreview = preview["dryRun"]?.jsonPrimitive?.booleanOrNull == true
    val accepted = preview["accepted"]?.jsonArray
    return when {
        dryRun || !isFreshPreview -> preview
        config.mode == WriteMode.Write &&
            !accepted.isNullOrEmpty() &&
            !confirmAddOperations(server, elicitationMessage(accepted)) ->
            declinedResult(config.mode, preview)
        else ->
            tool.execute(
                AddOperationsRequest(
                    drafts = drafts,
                    mode = config.mode,
                    limits = config.limits,
                    dryRun = false,
                    clientRequestId = clientRequestId,
                    device = config.device,
                    receipt = receipt,
                    groupId = groupId,
                ),
            )
    }
}

private fun decodeMcpReceipt(o: JsonObject?): ReceiptGroupInput? =
    o?.let {
        ReceiptGroupInput(
            merchant = it["merchant"]?.jsonPrimitive?.contentOrNull,
            total = it["total"]?.jsonPrimitive?.contentOrNull?.let(::BigDecimal),
            imagePath = it["imagePath"]?.jsonPrimitive?.contentOrNull,
            note = it["note"]?.jsonPrimitive?.contentOrNull,
            mergeByItem = it["mergeByItem"]?.jsonPrimitive?.booleanOrNull ?: true,
        )
    }

/**
 * "Записать N операций на сумму …?" (dev_plan.md §12.14) — asks the connected client to confirm,
 * via MCP elicitation, before [registerAddOperationsTool] commits a write-mode `add_operations`
 * call. Returns `true` outright when the client never declared the `elicitation` capability.
 */
private suspend fun ClientConnection.confirmAddOperations(
    server: Server,
    message: String,
): Boolean {
    val supportsElicitation = server.sessions[sessionId]?.clientCapabilities?.elicitation != null
    if (!supportsElicitation) return true
    val schema = ElicitRequestParams.RequestedSchema(properties = emptyMap(), required = emptyList())
    return createElicitation(message, schema).action == ElicitResult.Action.Accept
}

/**
 * Sums [accepted]'s previews by currency name (dev_plan.md §12.14's own wording: "на сумму …") —
 * grouped, not blindly added across currencies, since a batch can mix them.
 */
private fun elicitationMessage(accepted: JsonArray): String {
    val sums = LinkedHashMap<String, BigDecimal>()
    for (entry in accepted) {
        val entryPreview = entry.jsonObject.getValue("preview").jsonObject
        val amount = entryPreview["amount"]?.jsonPrimitive?.contentOrNull?.let(::BigDecimal) ?: BigDecimal.ZERO
        val currency = entryPreview["currency"]?.jsonPrimitive?.contentOrNull ?: "?"
        sums.merge(currency, amount, BigDecimal::add)
    }
    val total = sums.entries.joinToString("; ") { (currency, sum) -> "$sum $currency" }
    return "Записать ${accepted.size} операций на сумму $total?"
}

private fun declinedResult(
    mode: WriteMode,
    preview: JsonObject,
): JsonObject =
    buildJsonObject {
        put("ok", false)
        put("error", "declined_by_user")
        put("mode", mode.name.lowercase())
        put("accepted", preview.getValue("accepted"))
        put("rejected", preview.getValue("rejected"))
    }

internal fun registerInboxWriteTools(
    server: Server,
    session: AgentSession,
) {
    server.addTool(
        name = "approve_inbox",
        description =
            "Commit one pending draft straight to the database. Check the entry's `possibleDuplicates` from " +
                "`list_inbox` first, and tell the person when a draft looks like an operation already in the journal.",
        inputSchema =
            ToolSchema(
                properties = buildJsonObject { put("inboxId", typeSchema("string")) },
                required = listOf("inboxId"),
            ),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val inboxId = args.getValue("inboxId").jsonPrimitive.content
        ApproveInboxTool(session).execute(inboxId).toCallToolResult()
    }

    server.addTool(
        name = "reject_inbox",
        description = "Mark one pending draft as rejected, without touching the database.",
        inputSchema =
            ToolSchema(
                properties = buildJsonObject { put("inboxId", typeSchema("string")) },
                required = listOf("inboxId"),
            ),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val inboxId = args.getValue("inboxId").jsonPrimitive.content
        RejectInboxTool(session).execute(inboxId).toCallToolResult()
    }
}

/**
 * `update_operation`/`delete_operation`/`restore_operation`/`add_dictionary_item`/`undo_changes`
 * (dev_plan.md §12.13-§12.14): write-mode-only, no `draft` fallback — see [buildMcpServer]'s own
 * KDoc. Every handler still re-checks `clientRequestId` idempotency itself.
 */
internal fun registerWriteOnlyTools(
    server: Server,
    session: AgentSession,
    device: String,
    rateLookup: NewCurrencyRateLookup?,
) {
    registerOperationEditTools(server, session, device)
    registerAddDictionaryItemTool(server, session, device, rateLookup)
    server.addTool(
        name = "undo_changes",
        description =
            "Reverse one change set this same device created (a changeSetId returned by an earlier write tool call).",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put("changeSetId", typeSchema("string"))
                        put("clientRequestId", typeSchema("string"))
                    },
                required = listOf("changeSetId", "clientRequestId"),
            ),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val changeSetId = args.getValue("changeSetId").jsonPrimitive.content
        val clientRequestId = args.getValue("clientRequestId").jsonPrimitive.content
        UndoChangesTool(session).execute(changeSetId, WriteMode.Write, clientRequestId, device).toCallToolResult()
    }
}

private fun registerOperationEditTools(
    server: Server,
    session: AgentSession,
    device: String,
) {
    fun registerIdTool(
        name: String,
        description: String,
        runTool: (id: Long, clientRequestId: String) -> JsonObject,
    ) {
        server.addTool(
            name = name,
            description = description,
            inputSchema =
                ToolSchema(
                    properties =
                        buildJsonObject {
                            put("id", typeSchema("integer"))
                            put("clientRequestId", typeSchema("string"))
                        },
                    required = listOf("id", "clientRequestId"),
                ),
        ) { request ->
            session.refresh()
            val args = request.arguments ?: JsonObject(emptyMap())
            runTool(
                args.getValue("id").jsonPrimitive.long,
                args.getValue("clientRequestId").jsonPrimitive.content,
            ).toCallToolResult()
        }
    }

    server.addTool(
        name = "update_operation",
        description =
            "Update an existing operation: only the fields present in the draft change, " +
                "the rest keep their current values.",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put("id", typeSchema("integer"))
                        put(
                            "draft",
                            buildJsonObject {
                                put("type", "object")
                                put("properties", operationDraftProperties())
                            },
                        )
                        put("clientRequestId", typeSchema("string"))
                    },
                required = listOf("id", "draft", "clientRequestId"),
            ),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val id = args.getValue("id").jsonPrimitive.long
        val draft = decodeMcpDraft(args.getValue("draft").jsonObject)
        val clientRequestId = args.getValue("clientRequestId").jsonPrimitive.content
        UpdateOperationTool(session).execute(id, draft, WriteMode.Write, clientRequestId, device).toCallToolResult()
    }

    registerIdTool("delete_operation", "Soft-delete one operation.") { id, clientRequestId ->
        DeleteOperationTool(session).execute(id, WriteMode.Write, clientRequestId, device)
    }
    registerIdTool("restore_operation", "Restore one soft-deleted operation.") { id, clientRequestId ->
        RestoreOperationTool(session).execute(id, WriteMode.Write, clientRequestId, device)
    }
}

private fun registerAddDictionaryItemTool(
    server: Server,
    session: AgentSession,
    device: String,
    rateLookup: NewCurrencyRateLookup?,
) {
    server.addTool(
        name = "add_dictionary_item",
        description =
            "Add a new account/budget item/counterparty/currency, by explicit call only — " +
                "never a side effect of add_operations. For a currency: cbId is its ISO code (USD, RSD) or the Bank " +
                "of Russia id; left out, it is derived from the name. rate is the value of one unit in the base " +
                "currency today; left out, it is looked up on the Internet and stored with the currency. Read " +
                "rateNote/rateHint in the result and tell the person when no rate could be stored.",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put(
                            "kind",
                            buildJsonObject {
                                put("type", "string")
                                put("enum", JsonArray(DICTIONARY_KIND_WORDS.map(::JsonPrimitive)))
                            },
                        )
                        put("name", typeSchema("string"))
                        put("parentId", typeSchema("integer"))
                        put("cbId", typeSchema("string"))
                        put("rate", typeSchema("number"))
                        put("clientRequestId", typeSchema("string"))
                    },
                required = listOf("kind", "name", "clientRequestId"),
            ),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val spec =
            NewDictionaryItemSpec(
                kind = parseDictionaryKindMcp(args.getValue("kind").jsonPrimitive.content),
                name = args.getValue("name").jsonPrimitive.content,
                parentId = args["parentId"]?.jsonPrimitive?.longOrNull,
                cbId = args["cbId"]?.jsonPrimitive?.contentOrNull,
                explicitRate = args["rate"]?.jsonPrimitive?.doubleOrNull,
                date = LocalDate.now(),
                clientRequestId = args.getValue("clientRequestId").jsonPrimitive.content,
                device = device,
            )
        addDictionaryItemWithRate(session, spec, rateLookup).toCallToolResult()
    }
}
