// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.GetPromptResult
import io.modelcontextprotocol.kotlin.sdk.types.PromptArgument
import io.modelcontextprotocol.kotlin.sdk.types.PromptMessage
import io.modelcontextprotocol.kotlin.sdk.types.Role
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kalita.agent.api.AgentSession
import kalita.agent.api.CleanupCloudReceiptsTool
import kalita.agent.api.FetchCloudReceiptTool
import kalita.agent.api.ListCloudReceiptsTool
import kalita.agent.api.MarkCloudReceiptProcessedTool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

internal fun registerCloudReceiptReadTools(
    server: Server,
    session: AgentSession,
) {
    server.addTool(
        name = "list_cloud_receipts",
        description =
            "List receipt photo groups in Nextcloud receipt-inbox/ awaiting parsing (with metadata " +
                ".meta.json hints like account and note), plus optionally processed/.",
        inputSchema =
            ToolSchema(
                properties = buildJsonObject { put("includeProcessed", typeSchema("boolean")) },
            ),
        toolAnnotations = ToolAnnotations(readOnlyHint = true),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val includeProcessed = args["includeProcessed"]?.jsonPrimitive?.booleanOrNull ?: false
        ListCloudReceiptsTool(session).execute(includeProcessed).toCallToolResult()
    }

    server.addTool(
        name = "fetch_cloud_receipt",
        description =
            "Download frames of a cloud receipt group from Nextcloud receipt-inbox/ into the local cache " +
                "and return local file paths so you can view the images and pass imagePath to propose_receipt.",
        inputSchema =
            ToolSchema(
                properties = buildJsonObject { put("groupId", typeSchema("string")) },
                required = listOf("groupId"),
            ),
        toolAnnotations = ToolAnnotations(readOnlyHint = true),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val groupId = args.getValue("groupId").jsonPrimitive.content
        FetchCloudReceiptTool(session).execute(groupId).toCallToolResult()
    }
}

internal fun registerCloudReceiptDraftTools(
    server: Server,
    session: AgentSession,
) {
    server.addTool(
        name = "mark_cloud_receipt_processed",
        description =
            "Move a cloud receipt group from receipt-inbox/YYYY-MM-DD/ to processed/YYYY-MM-DD/ " +
                "(or delete immediately if the synced retention policy requires it).",
        inputSchema =
            ToolSchema(
                properties = buildJsonObject { put("groupId", typeSchema("string")) },
                required = listOf("groupId"),
            ),
        toolAnnotations = ToolAnnotations(readOnlyHint = false, idempotentHint = true),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        val groupId = args.getValue("groupId").jsonPrimitive.content
        MarkCloudReceiptProcessedTool(session).execute(groupId).toCallToolResult()
    }
}

internal fun registerCloudReceiptWriteTools(
    server: Server,
    session: AgentSession,
) {
    server.addTool(
        name = "cleanup_cloud_receipts",
        description =
            "Clean up ALREADY PROCESSED receipt photos from receipt-inbox/processed/ older than " +
                "olderThanDays (or all processed if deleteAll=true). Never touches pending receipts or Data.mdb.",
        inputSchema =
            ToolSchema(
                properties =
                    buildJsonObject {
                        put("olderThanDays", typeSchema("integer"))
                        put("deleteAll", typeSchema("boolean"))
                        put("removeEmptyFoldersAndCache", typeSchema("boolean"))
                    },
            ),
        toolAnnotations = ToolAnnotations(readOnlyHint = false, destructiveHint = true),
    ) { request ->
        session.refresh()
        val args = request.arguments ?: JsonObject(emptyMap())
        CleanupCloudReceiptsTool(session)
            .execute(
                olderThanDays = args["olderThanDays"]?.jsonPrimitive?.intOrNull,
                deleteAll = args["deleteAll"]?.jsonPrimitive?.booleanOrNull ?: false,
                removeEmptyFoldersAndCache =
                    args["removeEmptyFoldersAndCache"]?.jsonPrimitive?.booleanOrNull ?: true,
            ).toCallToolResult()
    }
}

internal fun registerCloudReceiptPrompt(server: Server) {
    server.addPrompt(
        name = "process_cloud_receipts",
        description = "Review pending Nextcloud receipt photos (receipt-inbox/) and create drafts.",
        arguments =
            listOf(
                PromptArgument(
                    name = "dates",
                    description = "Optional date filter or note (e.g. 2026-04-12)",
                    required = false,
                    title = null,
                ),
            ),
    ) { request ->
        val dates = request.arguments?.get("dates")
        val datesClause = if (dates.isNullOrBlank()) "" else " (focus on $dates)"
        GetPromptResult(
            messages =
                listOf(
                    PromptMessage(
                        Role.User,
                        TextContent(
                            "Check Kalita's cloud receipt inbox$datesClause: " +
                                "1) Call get_context and list_cloud_receipts to inspect pending receipt groups " +
                                "and .meta.json hints (accountHint, note). " +
                                "2) Call fetch_cloud_receipt(groupId) for each group to download frames to " +
                                "local cache. 3) Group multi-page frames (_rNN_p1, _p2...) as one receipt, " +
                                "recognize items, look up account/category ids via resolve and " +
                                "get_receipt_hints, and submit proposals via propose_receipt with imagePath and " +
                                "cloudReceiptId. 4) After user review (or when explicitly asked), move reviewed " +
                                "groups with mark_cloud_receipt_processed.",
                        ),
                    ),
                ),
        )
    }
}
