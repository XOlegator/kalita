// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateControl
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.OperationDraft
import kalita.core.OperationRules
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * `approve_inbox` (dev_plan.md §12.13, FR-AG4): commits one pending draft straight to the database,
 * re-validating it against the *current* dataset first — it may be stale (the person may have
 * deleted the budget item it names since the agent drafted it).
 *
 * The duplicate control (dev_plan.md «Контроль дублей») has its say through [execute] with a
 * [kalita.core.DuplicatePlan]: the draft itself is written only while the plan still lists it, and
 * the old rows it replaces or fills in go into the same change set.
 */
class ApproveInboxTool(
    private val session: AgentSession,
) {
    fun execute(inboxId: String): JsonObject = executeWithHook(inboxId) {}

    /**
     * The same confirmation with the person's answers to the duplicate control — [plan] is a
     * [kalita.core.DuplicateSession.plan]. A draft answered «оставить старую» is not written at all:
     * the journal already has the purchase, and only the plan's enrichment is written.
     */
    fun execute(
        inboxId: String,
        plan: DuplicatePlan,
    ): JsonObject = executeWithHook(listOf(inboxId), plan) {}

    /** Commits several pending drafts together in one change set using [plan] indexed against [inboxIds]. */
    fun executeBatch(
        inboxIds: List<String>,
        plan: DuplicatePlan = DuplicatePlan(inserts = inboxIds.indices.toSet()),
        matchedRowsByIndex: Map<Int, List<Long>> = emptyMap(),
    ): JsonObject = executeWithHook(inboxIds, plan, matchedRowsByIndex) {}

    /** The draft of the pending entry [inboxId]; `null` when there is no such pending entry. */
    fun pendingDraft(inboxId: String): OperationDraft? = pendingDrafts(listOf(inboxId))?.singleOrNull()

    /**
     * The drafts of the pending entries [inboxIds] in order; `null` if empty, duplicated, or any is
     * missing/not pending.
     */
    fun pendingDrafts(inboxIds: List<String>): List<OperationDraft>? = loadPendingEntries(inboxIds)?.map { it.draft }

    /**
     * What the duplicate control asks about that draft before it is confirmed;
     * `null` when there is no such pending entry.
     */
    fun duplicateReport(inboxId: String): DuplicateReport? = duplicateReport(listOf(inboxId))

    /**
     * What the duplicate control asks about [inboxIds] before they are confirmed: checks each
     * draft individually and any selected receipt group (`clientRequestId` with 2+ entries) by its
     * combined total. `null` if empty, duplicated, or any entry is missing/not pending.
     */
    fun duplicateReport(inboxIds: List<String>): DuplicateReport? {
        val entries = loadPendingEntries(inboxIds) ?: return null
        val dataset = session.dataset
        val options = session.duplicateOptions()
        val candidates = entries.map { DuplicateCandidate(Strings.INBOX_DRAFT, it.draft) }
        val individual = DuplicateControl.check(dataset, candidates, options = options, sumTotal = false)
        var truncated = individual.truncated
        val findings = individual.findings.toMutableList()
        val coveredByIndex =
            individual.findings.associate { f ->
                f.candidates.single() to f.rows.mapTo(HashSet()) { it.operation.id }
            }
        for (group in entries.indices.groupBy { entries[it].groupId ?: entries[it].clientRequestId }.values) {
            if (group.size < 2) continue
            val groupReport =
                DuplicateControl.check(dataset, group.map { candidates[it] }, options = options, sumTotal = true)
            truncated = truncated || groupReport.truncated
            val groupCovered = group.flatMapTo(HashSet()) { coveredByIndex[it].orEmpty() }
            for (f in groupReport.findings) {
                if (f.candidates.size > 1 && f.rows.any { it.operation.id !in groupCovered }) {
                    findings += f.copy(candidates = f.candidates.map { group[it] })
                }
            }
        }
        return DuplicateReport(findings, truncated)
    }

    private fun loadPendingEntries(inboxIds: List<String>): List<InboxEntry>? {
        if (inboxIds.isEmpty() || inboxIds.distinct().size != inboxIds.size) return null
        val pending =
            InboxStore(session.dataDirectory)
                .readAll()
                .filter { it.status == INBOX_STATUS_PENDING }
                .associateBy { it.id }
        val entries = inboxIds.mapNotNull { pending[it] }
        return entries.takeIf { it.size == inboxIds.size }
    }

    internal fun executeWithHook(
        inboxId: String,
        plan: DuplicatePlan = DuplicatePlan(inserts = setOf(0)),
        afterSubmit: () -> Unit = {},
    ): JsonObject = executeWithHook(listOf(inboxId), plan, emptyMap(), afterSubmit)

    internal fun executeWithHook(
        inboxIds: List<String>,
        plan: DuplicatePlan = DuplicatePlan(inserts = inboxIds.indices.toSet()),
        matchedRowsByIndex: Map<Int, List<Long>> = emptyMap(),
        afterSubmit: () -> Unit = {},
    ): JsonObject {
        val idError = validateInboxIdList(inboxIds)
        if (idError != null) return idError
        val store = InboxStore(session.dataDirectory)
        return store.locked {
            val entries =
                resolvePendingEntries(readAll(), inboxIds).fold(
                    onSuccess = { it },
                    onFailure = { return@locked errorResult(it.message.orEmpty()) },
                )
            val dataset = session.dataset
            val resolvedEntries =
                entries.map { entry ->
                    if (entry.groupId != null && entry.draft.typeId == null) {
                        val expenseTypeId =
                            dataset.operationTypes
                                .firstOrNull { !it.deleted && it.kind == kalita.core.OperationKind.Expense }
                                ?.id
                        entry.copy(draft = entry.draft.copy(typeId = expenseTypeId))
                    } else {
                        entry
                    }
                }
            val validationError = validateBatchDrafts(dataset, resolvedEntries)
            val staleError = if (validationError == null) checkPlanRowsExist(dataset, plan) else null
            if (validationError != null || staleError != null) return@locked validationError ?: checkNotNull(staleError)

            val inserts = resolvedEntries.indices.filter { it in plan.inserts }
            updateStatuses(inboxIds, INBOX_STATUS_APPLYING)
            val tempKeysByIndex = HashMap<Int, kalita.storage.api.TempKey>()
            val outcome = applyInboxBatch(resolvedEntries, inserts, plan, tempKeysByIndex, afterSubmit)
            outcome.fold(
                onSuccess = { (changeSetId, appliedTempKeys) ->
                    updateStatuses(inboxIds, INBOX_STATUS_APPROVED)
                    finalizeApprovedSideEffects(
                        ApprovedSideEffectContext(
                            dataDirectory = session.dataDirectory,
                            dataset = dataset,
                            entries = resolvedEntries,
                            inserts = inserts,
                            tempKeysByIndex = tempKeysByIndex,
                            appliedTempKeys = appliedTempKeys,
                            plan = plan,
                            matchedRowsByIndex = matchedRowsByIndex,
                            changeSetId = changeSetId?.toString(),
                        ),
                    )
                    buildApprovalResponse(
                        ApprovalResponseSpec(dataset, resolvedEntries, inboxIds, inserts, plan, changeSetId),
                    )
                },
                onFailure = { errorResult(it.message.orEmpty()) },
            )
        }
    }

    private fun applyInboxBatch(
        entries: List<InboxEntry>,
        inserts: List<Int>,
        plan: DuplicatePlan,
        tempKeysByIndex: MutableMap<Int, kalita.storage.api.TempKey>,
        afterSubmit: () -> Unit,
    ): Result<Pair<UUID?, Map<kalita.storage.api.TempKey, Long>>> {
        val device =
            entries.map { it.device }.distinct().let {
                if (it.size == 1) it.single() else it.joinToString(", ")
            }
        if (inserts.isEmpty() && plan.softDeletes.isEmpty() && plan.updates.isEmpty()) {
            // Nothing to write: the purchase is already in the journal exactly as it should be.
            afterSubmit()
            return Result.success(null to emptyMap())
        }
        val outcome =
            session.submit(inboxBatchDescription(device, entries.size, inserts.size, plan), device) { builder ->
                for (i in inserts) {
                    val tempKey = builder.nextTempKey()
                    tempKeysByIndex[i] = tempKey
                    builder.insert(Table.Operations, tempKey, draftToColumns(entries[i].draft))
                }
                for (row in plan.softDeletes) builder.softDelete(Table.Operations, row)
                for ((row, fields) in plan.updates) {
                    builder.update(Table.Operations, row, fields.mapKeys { it.key.column })
                }
            }
        afterSubmit()
        return when (val result = outcome.result) {
            is SubmitResult.Applied -> Result.success(outcome.changeSetId to result.tempKeys)
            is SubmitResult.Conflicts ->
                Result.failure(
                    IllegalStateException(
                        "conflicts: ${result.conflicts.size} field(s) changed since read; inbox recovery required",
                    ),
                )
            is SubmitResult.Failed ->
                Result.failure(IllegalStateException("${result.reason}; inbox recovery required"))
        }
    }
}

private class ApprovalResponseSpec(
    val dataset: Dataset,
    val entries: List<InboxEntry>,
    val inboxIds: List<String>,
    val inserts: List<Int>,
    val plan: DuplicatePlan,
    val changeSetId: UUID?,
)

private fun resolvePendingEntries(
    all: List<InboxEntry>,
    inboxIds: List<String>,
): Result<List<InboxEntry>> {
    val byId = all.associateBy { it.id }
    val missing = inboxIds.firstOrNull { it !in byId }
    val notPending = inboxIds.mapNotNull { byId[it] }.firstOrNull { it.status != INBOX_STATUS_PENDING }
    return when {
        missing != null -> Result.failure(IllegalArgumentException("no such inbox entry: $missing"))
        notPending != null ->
            Result.failure(IllegalStateException("inbox entry ${notPending.id} is already ${notPending.status}"))
        else -> Result.success(inboxIds.map { byId.getValue(it) })
    }
}

private fun validateBatchDrafts(
    dataset: Dataset,
    entries: List<InboxEntry>,
): JsonObject? {
    val rules = OperationRules(dataset)
    return entries.firstNotNullOfOrNull { entry ->
        val errors = rules.validate(entry.draft)
        if (errors.isEmpty()) {
            null
        } else {
            buildJsonObject {
                put("ok", false)
                put("error", "validation_failed")
                if (entries.size > 1) put("id", entry.id)
                put("errors", JsonArray(errors.map { JsonPrimitive(it.name) }))
            }
        }
    }
}

private fun checkPlanRowsExist(
    dataset: Dataset,
    plan: DuplicatePlan,
): JsonObject? {
    // The answer was given against the journal as it was a moment ago: rows it names that are
    // gone since would fail inside the commit and leave the entries «applying».
    val known = dataset.operations.associateBy { it.id }
    val gone = (plan.softDeletes + plan.updates.keys).distinct().filter { it !in known }.sorted()
    return if (gone.isNotEmpty()) {
        errorResult("journal rows $gone changed since the duplicate check; review the draft again")
    } else {
        null
    }
}

private fun buildApprovalResponse(spec: ApprovalResponseSpec): JsonObject =
    if (spec.entries.size == 1) {
        val entry = spec.entries.single()
        buildJsonObject {
            put("ok", true)
            put("id", entry.id)
            spec.changeSetId?.let { put("changeSetId", it.toString()) }
            // `written` is false when the draft gave way to rows already in the journal.
            put("written", spec.inserts.isNotEmpty())
            put(
                "replacedRows",
                JsonArray(
                    spec.plan.softDeletes
                        .sorted()
                        .map(::JsonPrimitive),
                ),
            )
            put(
                "enrichedRows",
                JsonArray(
                    spec.plan.updates.keys
                        .sorted()
                        .map(::JsonPrimitive),
                ),
            )
            put("preview", previewOf(spec.dataset, entry.draft))
        }
    } else {
        buildJsonObject {
            put("ok", true)
            put("ids", JsonArray(spec.inboxIds.map(::JsonPrimitive)))
            put("count", spec.entries.size)
            put("writtenCount", spec.inserts.size)
            spec.changeSetId?.let { put("changeSetId", it.toString()) }
            put(
                "replacedRows",
                JsonArray(
                    spec.plan.softDeletes
                        .sorted()
                        .map(::JsonPrimitive),
                ),
            )
            put(
                "enrichedRows",
                JsonArray(
                    spec.plan.updates.keys
                        .sorted()
                        .map(::JsonPrimitive),
                ),
            )
        }
    }

private fun inboxBatchDescription(
    device: String,
    totalCount: Int,
    writtenCount: Int,
    plan: DuplicatePlan,
): String =
    buildString {
        append("Агент ($device): ")
        if (totalCount == 1) {
            append(
                if (writtenCount > 0) {
                    "подтверждена операция из «Входящих»"
                } else {
                    "черновик из «Входящих» уже есть в журнале"
                },
            )
        } else {
            append(
                if (writtenCount > 0) {
                    "подтверждено операций из «Входящих»: $writtenCount"
                } else {
                    "черновики из «Входящих» ($totalCount) уже есть в журнале"
                },
            )
        }
        if (plan.softDeletes.isNotEmpty()) append("; заменено записей ${plan.softDeletes.size}")
        if (plan.updates.isNotEmpty()) append("; дополнено записей ${plan.updates.size}")
    }
