// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.presentation.AgentHistoryStrings
import kalita.storage.api.Op
import kalita.storage.api.RowRef
import kalita.storage.api.SubmitResult
import kalita.storage.local.ChangeHistory
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/**
 * `undo_changes` (dev_plan.md §12.13-§12.14): reverses one change set — found by [AgentSession]'s
 * own `history.jsonl` ([ChangeHistory], shared with the desktop app, dev_plan.md §9.4) — by
 * building a new [kalita.storage.api.ChangeSet] of the opposite [Op]s and submitting it as an
 * ordinary change, not by erasing the original from history. The undo itself is therefore visible
 * in history too, same as everything else (§FR-7), and can itself be undone.
 *
 * Scoped to the caller's own [device] ("created by this agent", per §12.13's own wording): a
 * change set is only undoable by the exact device string that created it, never a human's edit from
 * the desktop app and never a different agent connection's — whatever this connection's own
 * [WriteMode] allows otherwise. Write mode only, same as [UpdateOperationTool] and friends — undo
 * has no `draft` fallback.
 */
class UndoChangesTool(
    private val session: AgentSession,
) {
    fun execute(
        changeSetId: String,
        mode: WriteMode,
        clientRequestId: String,
        device: String,
    ): JsonObject {
        val idempotency = IdempotencyLog(session.dataDirectory)
        val cached = idempotency.find(clientRequestId)
        val modeFailure = requireWriteMode(mode)
        return when {
            cached != null -> cached
            modeFailure != null -> modeFailure
            else -> {
                val entry = findOwnedEntry(session.dataDirectory, changeSetId, device)
                val resolved = entry.getOrNull()
                val failure =
                    entry.fold(
                        onSuccess = { validateUndoOps(it, changeSetId) },
                        onFailure = { it.message?.let(::errorResult) },
                    )
                if (failure != null || resolved == null) {
                    failure ?: errorResult("no such change set: $changeSetId")
                } else {
                    val outcome =
                        session.submit(
                            AgentHistoryStrings.undo(device, resolved.changeSet.description),
                            device,
                        ) { builder ->
                            applyInverseOps(builder, resolved)
                        }
                    formatUndoOutcome(outcome, changeSetId, clientRequestId, idempotency)
                }
            }
        }
    }

    private fun findOwnedEntry(
        dataDirectory: File,
        changeSetId: String,
        device: String,
    ): Result<kalita.storage.local.HistoryEntry> {
        val id = runCatching { UUID.fromString(changeSetId) }.getOrNull()
        val entry =
            id?.let { uuid ->
                ChangeHistory(File(dataDirectory, "history.jsonl")).read().lastOrNull {
                    it.changeSet.id ==
                        uuid
                }
            }
        return when {
            id == null -> Result.failure(IllegalArgumentException("invalid changeSetId: $changeSetId"))
            entry == null -> Result.failure(IllegalArgumentException("no such change set: $changeSetId"))
            entry.changeSet.device != device ->
                Result.failure(IllegalArgumentException("change set $changeSetId was not created by this connection"))
            else -> Result.success(entry)
        }
    }

    private fun validateUndoOps(
        entry: kalita.storage.local.HistoryEntry,
        changeSetId: String,
    ): JsonObject? {
        if (entry.changeSet.ops.isEmpty()) return errorResult("change set $changeSetId has nothing to undo")
        return entry.changeSet.ops.firstNotNullOfOrNull { op -> undoOpRejection(op, entry.tempKeys, changeSetId) }
    }

    private fun undoOpRejection(
        op: Op,
        tempKeys: Map<kalita.storage.api.TempKey, Long>,
        changeSetId: String,
    ): JsonObject? =
        when (op) {
            is Op.Insert ->
                if (op.tempKey !in tempKeys) {
                    errorResult("cannot undo $changeSetId: missing applied id for an inserted row")
                } else {
                    null
                }
            is Op.Update ->
                if (op.row !is RowRef.Existing) {
                    errorResult("cannot undo $changeSetId: unsupported row reference")
                } else {
                    null
                }
            is Op.SetDeleted ->
                if (op.row !is RowRef.Existing) {
                    errorResult("cannot undo $changeSetId: unsupported row reference")
                } else {
                    null
                }
            is Op.HardDelete -> errorResult("cannot undo $changeSetId: it physically removed a row")
        }

    private fun applyInverseOps(
        builder: kalita.storage.api.ChangeSetBuilder,
        entry: kalita.storage.local.HistoryEntry,
    ) {
        for (op in entry.changeSet.ops) {
            when (op) {
                is Op.Insert -> builder.softDelete(op.table, entry.tempKeys.getValue(op.tempKey))
                is Op.Update ->
                    builder.update(
                        op.table,
                        (op.row as RowRef.Existing).id,
                        op.fields.mapValues { it.value.base },
                    )
                is Op.SetDeleted -> {
                    val rowId = (op.row as RowRef.Existing).id
                    if (op.new) builder.restore(op.table, rowId) else builder.softDelete(op.table, rowId)
                }
                is Op.HardDelete -> error("unreachable: checked before submit")
            }
        }
    }

    private fun formatUndoOutcome(
        outcome: SubmitOutcome,
        changeSetId: String,
        clientRequestId: String,
        idempotency: IdempotencyLog,
    ): JsonObject =
        when (val result = outcome.result) {
            is SubmitResult.Applied -> {
                val json =
                    buildJsonObject {
                        put("ok", true)
                        put("undoneChangeSetId", changeSetId)
                        put("changeSetId", outcome.changeSetId.toString())
                    }
                idempotency.record(clientRequestId, json)
                json
            }
            is SubmitResult.Conflicts ->
                errorResult(
                    "conflicts: ${result.conflicts.size} field(s) changed since the original change — " +
                        "undo it from the program instead",
                )
            is SubmitResult.Failed -> errorResult(result.reason)
        }
}
