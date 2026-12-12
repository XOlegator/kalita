// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.OperationDraft
import kalita.core.OperationRules
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `reject_inbox` — not named separately in §12.13's table, but cheap and obviously needed next to
 * [ApproveInboxTool]: leaves a draft's `.mdb` untouched, just marks it rejected so it stops showing
 * up in [ListInboxTool].
 */
class RejectInboxTool(
    private val session: AgentSession,
) {
    fun execute(inboxId: String): JsonObject = executeBatch(listOf(inboxId))

    fun executeBatch(inboxIds: List<String>): JsonObject {
        val idError = validateInboxIdList(inboxIds)
        if (idError != null) return idError
        val store = InboxStore(session.dataDirectory)
        return store.locked {
            val entriesById = readAll().associateBy { it.id }
            for (inboxId in inboxIds) {
                val entry = entriesById[inboxId] ?: return@locked errorResult("no such inbox entry: $inboxId")
                if (entry.status != INBOX_STATUS_PENDING) {
                    return@locked errorResult("inbox entry $inboxId is already ${entry.status}")
                }
            }
            updateStatuses(inboxIds, INBOX_STATUS_REJECTED)
            if (inboxIds.size == 1) {
                buildJsonObject {
                    put("ok", true)
                    put("id", inboxIds.single())
                }
            } else {
                buildJsonObject {
                    put("ok", true)
                    put("ids", JsonArray(inboxIds.map(::JsonPrimitive)))
                    put("count", inboxIds.size)
                }
            }
        }
    }
}

/** Human-only recovery of an interrupted or uncertain approval, after inspecting the database. */
class InboxRecovery(
    private val session: AgentSession,
) {
    fun list(): JsonObject {
        val dataset = session.dataset
        val entries = InboxStore(session.dataDirectory).readAll().filter { it.status == INBOX_STATUS_APPLYING }
        return buildJsonObject {
            put(
                "entries",
                JsonArray(
                    entries.map { entry ->
                        buildJsonObject {
                            put("id", entry.id)
                            put("createdAt", entry.createdAt.toString())
                            put("device", entry.device)
                            put("clientRequestId", entry.clientRequestId)
                            put("preview", previewOf(dataset, entry.draft))
                        }
                    },
                ),
            )
        }
    }

    /** Set [committed] only after verifying whether the operation was applied. Never submits a change. */
    fun resolve(
        inboxId: String,
        committed: Boolean,
    ): JsonObject =
        InboxStore(session.dataDirectory).locked {
            val entry = find(inboxId) ?: return@locked errorResult("no such inbox entry: $inboxId")
            if (entry.status != INBOX_STATUS_APPLYING) {
                return@locked errorResult("inbox entry $inboxId is ${entry.status}, not applying")
            }
            updateStatus(inboxId, if (committed) INBOX_STATUS_APPROVED else INBOX_STATUS_PENDING)
            buildJsonObject {
                put("ok", true)
                put("id", inboxId)
            }
        }
}

/** Updates a pending draft's fields inside «Входящие» without touching the database. */
class UpdateInboxTool(
    private val session: AgentSession,
) {
    fun execute(
        inboxId: String,
        draft: OperationDraft,
    ): JsonObject {
        val dataset = session.dataset
        val errors = OperationRules(dataset).validate(draft)
        if (errors.isNotEmpty()) {
            return buildJsonObject {
                put("ok", false)
                put("error", "validation_failed")
                put("errors", JsonArray(errors.map { JsonPrimitive(it.name) }))
            }
        }
        return InboxStore(session.dataDirectory).locked {
            val entry = find(inboxId) ?: return@locked errorResult("no such inbox entry: $inboxId")
            if (entry.status != INBOX_STATUS_PENDING) {
                return@locked errorResult("inbox entry $inboxId is already ${entry.status}")
            }
            updateDraft(inboxId, draft)
            buildJsonObject {
                put("ok", true)
                put("id", inboxId)
                put("preview", previewOf(dataset, draft))
            }
        }
    }
}

internal fun validateInboxIdList(inboxIds: List<String>): JsonObject? =
    when {
        inboxIds.isEmpty() -> errorResult("no inbox entries selected")
        inboxIds.distinct().size != inboxIds.size -> errorResult("duplicate inbox entry ids")
        else -> null
    }
