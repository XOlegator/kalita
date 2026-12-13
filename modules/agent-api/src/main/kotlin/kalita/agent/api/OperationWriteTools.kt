// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.OperationDraft
import kalita.core.OperationRules
import kalita.presentation.AgentHistoryStrings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Guard shared by [UpdateOperationTool]/[DeleteOperationTool]/[RestoreOperationTool]/
 * [AddDictionaryItemTool] (dev_plan.md §12.13's table): unlike `add_operations`, these have no
 * `draft` fallback — §12.14 says editing, deleting, restoring and adding a dictionary item are
 * "only if enabled by the user", i.e. access level `write` alone, never `draft`.
 */
internal fun requireWriteMode(mode: WriteMode) =
    when (mode) {
        WriteMode.Write -> null
        WriteMode.Draft, WriteMode.ReadOnly -> errorResult("write mode required: this tool has no draft fallback")
    }

/**
 * `update_operation` (dev_plan.md §12.13): replaces an existing operation's fields — "only if
 * enabled by the user" (write mode only, §12.14). A `null` field in the draft means "keep the
 * current value", so a partial update (e.g. only the account) does not wipe the comment or any
 * other field the caller did not mention.
 */
class UpdateOperationTool(
    private val session: AgentSession,
) {
    fun execute(
        id: Long,
        draft: OperationDraft,
        mode: WriteMode,
        clientRequestId: String,
        device: String,
    ): JsonObject {
        val current = session.dataset.operations.firstOrNull { it.id == id && !it.deleted }
        val merged =
            current?.let { op ->
                draft.copy(
                    date = draft.date ?: op.date,
                    amount = draft.amount ?: op.amount,
                    currencyId = draft.currencyId ?: op.currencyId,
                    budgetItemId = draft.budgetItemId ?: op.budgetItemId,
                    typeId = draft.typeId ?: op.typeId,
                    comment = draft.comment ?: op.comment,
                    counterpartyId = draft.counterpartyId ?: op.counterpartyId,
                    accountFrom = draft.accountFrom ?: op.accountFrom,
                    accountTo = draft.accountTo ?: op.accountTo,
                )
            } ?: draft
        return runExistingOpChange(
            session = session,
            request = ExistingOpRequest(id, mode, clientRequestId, device, AgentHistoryStrings::updatedOperation),
            precheck = { dataset ->
                val errors = OperationRules(dataset).validate(merged)
                if (errors.isEmpty()) {
                    null
                } else {
                    buildJsonObject {
                        put("ok", false)
                        put("error", "validation_failed")
                        put("errors", JsonArray(errors.map { JsonPrimitive(it.name) }))
                    }
                }
            },
            mutate = { builder -> builder.update(Table.Operations, id, draftToColumns(merged)) },
            extraFields = { dataset -> put("preview", previewOf(dataset, merged)) },
        )
    }
}

/**
 * `delete_operation` (dev_plan.md §12.13): soft-deletes one operation — "only if enabled by the
 * user" (write mode only, §12.14). Mirrors [kalita.app.desktop.AppController.softDeleteOperations]
 * for one id, not a batch — an agent asked to remove several just calls this once per id.
 */
class DeleteOperationTool(
    private val session: AgentSession,
) {
    fun execute(
        id: Long,
        mode: WriteMode,
        clientRequestId: String,
        device: String,
    ): JsonObject =
        runExistingOpChange(
            session = session,
            request = ExistingOpRequest(id, mode, clientRequestId, device, AgentHistoryStrings::deletedOperation),
            mutate = { builder -> builder.softDelete(Table.Operations, id) },
        )
}

/**
 * `restore_operation` (dev_plan.md §12.13): the inverse of [DeleteOperationTool] — "only if enabled
 * by the user" (write mode only, §12.14).
 */
class RestoreOperationTool(
    private val session: AgentSession,
) {
    fun execute(
        id: Long,
        mode: WriteMode,
        clientRequestId: String,
        device: String,
    ): JsonObject =
        runExistingOpChange(
            session = session,
            request = ExistingOpRequest(id, mode, clientRequestId, device, AgentHistoryStrings::restoredOperation),
            mutate = { builder -> builder.restore(Table.Operations, id) },
        )
}

private data class ExistingOpRequest(
    val id: Long,
    val mode: WriteMode,
    val clientRequestId: String,
    val device: String,
    val describe: (String) -> String,
)

private fun runExistingOpChange(
    session: AgentSession,
    request: ExistingOpRequest,
    precheck: (kalita.core.Dataset) -> JsonObject? = { null },
    mutate: (kalita.storage.api.ChangeSetBuilder) -> Unit,
    extraFields: kotlinx.serialization.json.JsonObjectBuilder.(kalita.core.Dataset) -> Unit = {},
): JsonObject {
    val idempotency = IdempotencyLog(session.dataDirectory)
    val cached = idempotency.find(request.clientRequestId)
    val modeFailure = requireWriteMode(request.mode)
    val dataset = session.dataset
    val blocked =
        cached
            ?: modeFailure
            ?: if (dataset.operations.none { it.id == request.id }) {
                errorResult("no such operation: ${request.id}")
            } else {
                precheck(dataset)
            }
    if (blocked != null) return blocked

    val outcome = session.submit(request.describe(request.device), request.device, block = mutate)
    return when (val result = outcome.result) {
        is SubmitResult.Applied -> {
            val json =
                buildJsonObject {
                    put("ok", true)
                    put("id", request.id)
                    put("changeSetId", outcome.changeSetId.toString())
                    extraFields(dataset)
                }
            idempotency.record(request.clientRequestId, json)
            json
        }
        is SubmitResult.Conflicts -> errorResult("conflicts: ${result.conflicts.size} field(s) changed since read")
        is SubmitResult.Failed -> errorResult(result.reason)
    }
}
