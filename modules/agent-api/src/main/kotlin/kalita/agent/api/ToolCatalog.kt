// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One tool's model-facing description (dev_plan.md §12.12: "name, description for the model, JSON
 * schema of input/output, access level"). This slice keeps the shape informal rather than real JSON
 * Schema documents — `kalita schema` only needs to be a short, structured description an agent (or
 * a human skimming it) can read, not a machine-validated contract yet.
 */
data class ToolDescriptor(
    val name: String,
    val description: String,
    val access: String,
    val parameters: List<String>,
)

/** Backs `kalita schema` (FR-AG1) — the same descriptors a future `kalita mcp` would expose as MCP tools. */
object ToolCatalog {
    val tools: List<ToolDescriptor> =
        listOf(
            ToolDescriptor(
                "get_context",
                "Today's date, base currency, live dictionaries (accounts, currencies, counterparties, " +
                    "budget tree, operation types), and cloud receipt inbox status when using Nextcloud.",
                "read",
                listOf("today (optional ISO date)"),
            ),
            ToolDescriptor(
                "resolve",
                "Name lookup across one or more dictionaries with a match confidence, for disambiguation " +
                    "before calling a write tool.",
                "read",
                listOf(
                    "query (string)",
                    "kinds (account|budget_item|currency|counterparty|operation_type, one or more)",
                    "limit (optional)",
                ),
            ),
            ToolDescriptor(
                "list_operations",
                "Journal search by date/account/budget item/currency/counterparty/type/amount/comment, " +
                    "paginated, with aggregate sums.",
                "read",
                listOf(
                    "dateFrom",
                    "dateTo",
                    "budgetItemIds",
                    "accountIds",
                    "currencyIds",
                    "counterpartyIds",
                    "typeIds",
                    "amountMin",
                    "amountMax",
                    "commentSubstring",
                    "offset",
                    "limit",
                ),
            ),
            ToolDescriptor(
                "get_balances",
                "Account balances per currency and the grand total in the reduction currency.",
                "read",
                listOf("reductionCurrencyId (optional)"),
            ),
            ToolDescriptor(
                "add_operations",
                "Add one or more operations, as drafts in Unified Inbox or straight to the database, " +
                    "with validation, per-operation/daily limits, a dry-run preview and idempotent replay. " +
                    "Optional `receipt` or `groupId` groups expense drafts as a receipt in Unified Inbox.",
                "draft/write",
                listOf(
                    "drafts (list of operation drafts, ids already resolved)",
                    "mode",
                    "limits",
                    "dryRun",
                    "receipt (optional: merchant, total, imagePath, note, mergeByItem)",
                    "groupId (optional receipt group id)",
                    "clientRequestId",
                    "device",
                ),
            ),
            ToolDescriptor(
                "get_spending_summary",
                "Income/expense totals by budget item for a period (defaults to the current month). " +
                    "Period-to-period comparison and the rest of dev_plan.md §12.8's analytics wait for release 1.5.",
                "read",
                listOf("dateFrom (optional)", "dateTo (optional)", "reductionCurrencyId (optional)"),
            ),
            ToolDescriptor(
                "list_inbox",
                "Pending drafts in Unified Inbox awaiting a human's confirmation (including " +
                    "`groupId`, `receipt` metadata, `bankTx`, `possibleDuplicates` and `wholeReceipt`). An entry's " +
                    "`possibleDuplicates` lists journal rows that may already be the same purchase — show them " +
                    "before confirming; with `wholeReceipt: true` those rows match the receipt group.",
                "read",
                emptyList(),
            ),
            ToolDescriptor(
                "approve_inbox",
                "Commit one pending draft (or receipt group via inboxIds batch) straight to the database " +
                    "and sync ReceiptGroupMeta/learning/ReconLink. Check `possibleDuplicates` from `list_inbox` first.",
                "write",
                listOf("inboxId (or inboxIds)"),
            ),
            ToolDescriptor(
                "reject_inbox",
                "Mark one pending draft as rejected in Unified Inbox, without touching the database.",
                "write",
                listOf("inboxId"),
            ),
            ToolDescriptor(
                "update_operation",
                "Update an existing operation: the draft's non-null fields change, the rest stay " +
                    "as they are. Write mode only, no draft fallback.",
                "write",
                listOf("id", "draft (operation fields, ids already resolved)", "clientRequestId", "device"),
            ),
            ToolDescriptor(
                "delete_operation",
                "Soft-delete one operation. Write mode only, no draft fallback.",
                "write",
                listOf("id", "clientRequestId", "device"),
            ),
            ToolDescriptor(
                "restore_operation",
                "Restore one soft-deleted operation. Write mode only, no draft fallback.",
                "write",
                listOf("id", "clientRequestId", "device"),
            ),
            ToolDescriptor(
                "add_dictionary_item",
                "Add a new account/budget item/counterparty/currency, by explicit call only — never a " +
                    "side effect of add_operations. Write mode only, no draft fallback.",
                "write",
                listOf(
                    "kind (account|budget_item|counterparty|currency)",
                    "name",
                    "parentId (budget_item only)",
                    "cbId (currency only)",
                    "clientRequestId",
                    "device",
                ),
            ),
            ToolDescriptor(
                "propose_receipt",
                "Send a recognized receipt directly into Unified Inbox (`inbox.jsonl`) as a " +
                    "collapsible receipt group (`groupId = proposalId`) for review: the program opens the receipt " +
                    "window when running; nothing is written until the person saves. Draft/write mode.",
                "draft/write",
                listOf(
                    "merchant",
                    "date",
                    "currencyId",
                    "accountFromId",
                    "total (as printed)",
                    "note",
                    "imagePath",
                    "cloudReceiptId (optional YYYY-MM-DD/prefix from list_cloud_receipts)",
                    "lines (text, amount, budgetItemId)",
                    "clientRequestId",
                ),
            ),
            ToolDescriptor(
                "list_cloud_receipts",
                "List receipt photo groups waiting in Nextcloud `receipt-inbox/` (and optionally `processed/`).",
                "read",
                listOf("includeProcessed (optional boolean)"),
            ),
            ToolDescriptor(
                "fetch_cloud_receipt",
                "Download one receipt photo group from Nextcloud `receipt-inbox/` into local cache and return " +
                    "local image paths plus `.meta.json` hints.",
                "read",
                listOf("groupId"),
            ),
            ToolDescriptor(
                "mark_cloud_receipt_processed",
                "Move a processed receipt photo group from `receipt-inbox/YYYY-MM-DD/` to `processed/` " +
                    "(or delete immediately per the synced retention policy).",
                "draft/write",
                listOf("groupId"),
            ),
            ToolDescriptor(
                "cleanup_cloud_receipts",
                "Delete old or all photos in `receipt-inbox/processed/` and local cache. Never touches pending photos.",
                "write",
                listOf("olderThanDays (optional)", "deleteAll (optional)", "removeEmptyFoldersAndCache (optional)"),
            ),
            ToolDescriptor(
                "get_receipt_proposal",
                "The person's decision on a propose_receipt call: pending/saved/rejected and, per line, whether " +
                    "they confirmed, corrected, added or removed it.",
                "read",
                listOf("proposalId", "waitSeconds (MCP only, 0–120)"),
            ),
            ToolDescriptor(
                "get_receipt_hints",
                "Budget items for each receipt line: the person's own earlier choices first " +
                    "(same or similar lines, their rules, the item their journal files this product under — " +
                    "with evidence and confidence), else a dictionary match by name.",
                "read",
                listOf("texts", "merchant (optional)"),
            ),
            ToolDescriptor(
                "undo_changes",
                "Reverse one change set this same device created (a write/approve/update/delete/restore/" +
                    "add_dictionary_item call's changeSetId). Write mode only, no draft fallback.",
                "write",
                listOf("changeSetId", "clientRequestId", "device"),
            ),
        )

    fun toJson(): JsonArray =
        JsonArray(
            tools.map { t ->
                buildJsonObject {
                    put("name", t.name)
                    put("description", t.description)
                    put("access", t.access)
                    put("parameters", JsonArray(t.parameters.map { JsonPrimitive(it) }))
                }
            },
        )
}
