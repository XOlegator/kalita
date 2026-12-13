// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.core.OperationDraft
import kalita.core.OperationRules
import kalita.presentation.AgentHistoryStrings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class ReceiptGroupInput(
    val merchant: String? = null,
    val total: BigDecimal? = null,
    val imagePath: String? = null,
    val note: String? = null,
    val mergeByItem: Boolean = true,
)

data class AddOperationsRequest(
    val drafts: List<OperationDraft>,
    val mode: WriteMode,
    val limits: WriteLimits = WriteLimits(),
    val dryRun: Boolean = false,
    val clientRequestId: String,
    val device: String,
    val today: LocalDate = LocalDate.now(),
    val receipt: ReceiptGroupInput? = null,
    val groupId: String? = null,
)

/**
 * `add_operations` (dev_plan.md §12.13-§12.14): the main write tool. The caller (the CLI today)
 * has already resolved every name to an id via [ResolveTool] — this tool only validates, limits,
 * previews and writes.
 *
 * Order of checks, in the order the plan describes them:
 * 1. Idempotency — a previously-seen [AddOperationsRequest.clientRequestId] always short-circuits
 *    to its recorded result, even on `dryRun` (only *recording* a new result is skipped for `dryRun`).
 * 2. [WriteMode.ReadOnly] is rejected immediately — this tool should not have been called at all.
 * 3. Every draft is validated against [OperationRules]; **one** invalid draft fails the whole batch
 *    (returned per-draft-index, nothing written) — "no half-finished batch" is the safer default.
 * 4. [AddOperationsRequest.limits] are enforced per draft, not per batch: over
 *    [WriteLimits.maxOperationAmount] or [WriteLimits.maxDailyAmount] (compared against the stored,
 *    unconverted `Summa` — simplicity over cross-currency correctness, documented on [WriteLimits])
 *    rejects *that* draft only, not the whole call — more useful to an agent than an all-or-nothing
 *    failure, since it can retry just the offending items. The daily sum is grouped by each draft's
 *    own date, over the dataset's existing live operations of that date plus this batch's own
 *    running total.
 * 5. `dryRun` returns the preview of every draft (accepted and rejected) without writing anything.
 * 6. [WriteMode.Draft] appends every *accepted* draft to `inbox.jsonl` (never touches the `.mdb`).
 * 7. [WriteMode.Write] submits one [kalita.storage.api.ChangeSet] for every *accepted* draft.
 */
class AddOperationsTool(
    private val session: AgentSession,
) {
    fun execute(request: AddOperationsRequest): JsonObject {
        val idempotency = IdempotencyLog(session.dataDirectory)
        val dataset = session.dataset
        val cached = idempotency.find(request.clientRequestId)
        val preFailure =
            when {
                cached != null -> cached
                request.mode == WriteMode.ReadOnly ->
                    errorResult("read-only mode: add_operations should not have been called")
                else -> validateAllDrafts(dataset, request.drafts)
            }
        return when {
            preFailure != null -> preFailure
            request.dryRun -> buildDryRunResult(dataset, request)
            else -> commitOperations(dataset, request, idempotency)
        }
    }

    private fun buildDryRunResult(
        dataset: Dataset,
        request: AddOperationsRequest,
    ): JsonObject {
        val decisions = decideLimits(dataset, request.drafts, request.limits, request.today)
        val accepted = decisions.filter { it.accepted }
        val rejected = decisions.filterNot { it.accepted }
        return buildJsonObject {
            put("ok", true)
            put("mode", request.mode.name.lowercase())
            put("dryRun", true)
            putDecisions(dataset, accepted, rejected)
        }
    }

    private fun commitOperations(
        dataset: Dataset,
        request: AddOperationsRequest,
        idempotency: IdempotencyLog,
    ): JsonObject {
        val decisions = decideLimits(dataset, request.drafts, request.limits, request.today)
        val accepted = decisions.filter { it.accepted }
        val rejected = decisions.filterNot { it.accepted }
        val ctx = ApplyContext(dataset, accepted, rejected, request, idempotency)
        return when (request.mode) {
            WriteMode.Draft -> applyDraft(ctx)
            WriteMode.Write -> applyWrite(ctx)
            WriteMode.ReadOnly -> error("unreachable: checked above")
        }
    }

    private fun validateAllDrafts(
        dataset: Dataset,
        drafts: List<OperationDraft>,
    ): JsonObject? {
        val rules = OperationRules(dataset)
        val errorsByIndex = drafts.map { rules.validate(it) }
        if (errorsByIndex.none { it.isNotEmpty() }) return null
        return buildJsonObject {
            put("ok", false)
            put("error", "validation_failed")
            put(
                "errors",
                JsonArray(
                    errorsByIndex.withIndex().filter { it.value.isNotEmpty() }.map { (i, errs) ->
                        buildJsonObject {
                            put("index", i)
                            put("errors", JsonArray(errs.map { JsonPrimitive(it.name) }))
                        }
                    },
                ),
            )
        }
    }

    private class ApplyContext(
        val dataset: Dataset,
        val accepted: List<LimitDecision>,
        val rejected: List<LimitDecision>,
        val request: AddOperationsRequest,
        val idempotency: IdempotencyLog,
    )

    private fun applyDraft(ctx: ApplyContext): JsonObject {
        val store = InboxStore(session.dataDirectory)
        val wantsGroup = (ctx.request.receipt != null || ctx.request.groupId != null) && ctx.accepted.isNotEmpty()
        val resolvedGroupId = if (wantsGroup) ctx.request.groupId ?: UUID.randomUUID().toString() else null
        val entries =
            store.locked {
                val existingGroup = resolvedGroupId?.let { findGroup(it) }
                val newGroup =
                    if (resolvedGroupId != null && existingGroup == null) {
                        buildReceiptGroupMeta(resolvedGroupId, ctx)
                    } else {
                        null
                    }
                val newItems =
                    ctx.accepted.mapIndexed { pos, d ->
                        NewInboxEntry(
                            draft = d.draft,
                            device = ctx.request.device,
                            clientRequestId = ctx.request.clientRequestId,
                            groupId = resolvedGroupId,
                            agentBudgetItemId = if (resolvedGroupId != null) d.draft.budgetItemId else null,
                            originIndex = if (resolvedGroupId != null) pos else null,
                        )
                    }
                addBatch(newItems, newGroup).mapIndexed { pos, entry -> ctx.accepted[pos].index to entry }
            }
        val result =
            buildJsonObject {
                put("ok", true)
                put("mode", "draft")
                put("dryRun", false)
                resolvedGroupId?.let { put("groupId", it) }
                putDecisions(ctx.dataset, ctx.accepted, ctx.rejected)
                put(
                    "inbox",
                    JsonArray(
                        entries.map { (index, e) ->
                            buildJsonObject {
                                put("index", index)
                                put("id", e.id)
                            }
                        },
                    ),
                )
            }
        ctx.idempotency.record(ctx.request.clientRequestId, result)
        return result
    }

    private fun buildReceiptGroupMeta(
        groupId: String,
        ctx: ApplyContext,
    ): ReceiptGroupMeta {
        val first = ctx.accepted.first().draft
        val receipt = ctx.request.receipt
        val merchant =
            receipt
                ?.merchant
                ?.trim()
                ?.ifEmpty { null }
                ?: ctx.dataset.counterparty(first.counterpartyId)?.name
        val lines =
            ctx.accepted.map { d ->
                ReceiptLine(
                    text =
                        d.draft.comment
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() } ?: AgentHistoryStrings.RECEIPT_ITEM_FALLBACK,
                    amount = d.draft.amount ?: BigDecimal.ZERO,
                    budgetItemId = d.draft.budgetItemId,
                )
            }
        return ReceiptGroupMeta(
            groupId = groupId,
            createdAt = Instant.now(),
            device = ctx.request.device,
            clientRequestId = ctx.request.clientRequestId,
            merchant = merchant,
            date = first.date,
            currencyId = first.currencyId,
            accountFromId = first.accountFrom,
            total = receipt?.total,
            note = receipt?.note,
            imagePath = receipt?.imagePath,
            mergeByItem = receipt?.mergeByItem ?: true,
            lines = lines,
            status = RECEIPT_STATUS_PENDING,
        )
    }

    private fun applyWrite(ctx: ApplyContext): JsonObject {
        val description = AgentHistoryStrings.addedOperations(ctx.request.device, ctx.accepted.size)
        val outcome =
            session.submit(description, ctx.request.device) { builder ->
                for (decision in ctx.accepted) {
                    builder.insert(Table.Operations, builder.nextTempKey(), draftToColumns(decision.draft))
                }
            }
        return when (val result = outcome.result) {
            is SubmitResult.Applied -> {
                val json =
                    buildJsonObject {
                        put("ok", true)
                        put("mode", "write")
                        put("dryRun", false)
                        put("appliedCount", ctx.accepted.size)
                        put("changeSetId", outcome.changeSetId.toString())
                        putDecisions(ctx.dataset, ctx.accepted, ctx.rejected)
                    }
                ctx.idempotency.record(ctx.request.clientRequestId, json)
                json
            }
            is SubmitResult.Conflicts -> errorResult("conflicts: ${result.conflicts.size} field(s) changed since read")
            is SubmitResult.Failed -> errorResult(result.reason)
        }
    }

    private data class LimitDecision(
        val index: Int,
        val draft: OperationDraft,
        val accepted: Boolean,
        val reason: String?,
    )

    private fun decideLimits(
        dataset: Dataset,
        drafts: List<OperationDraft>,
        limits: WriteLimits,
        today: LocalDate,
    ): List<LimitDecision> {
        val existingByDate = HashMap<LocalDate, BigDecimal>()
        for (op in dataset.operations) {
            val date = op.date
            if (!op.deleted && date != null) {
                existingByDate.merge(date, op.amount ?: BigDecimal.ZERO, BigDecimal::add)
            }
        }
        val ledger = LimitLedger(existingByDate, HashMap())
        return drafts.mapIndexed { index, draft ->
            classifyDraft(index, draft, limits, today, ledger)
        }
    }

    private class LimitLedger(
        val existingByDate: Map<LocalDate, BigDecimal>,
        val runningByDate: MutableMap<LocalDate, BigDecimal>,
    )

    private fun classifyDraft(
        index: Int,
        draft: OperationDraft,
        limits: WriteLimits,
        today: LocalDate,
        ledger: LimitLedger,
    ): LimitDecision {
        val amount = draft.amount ?: BigDecimal.ZERO
        val overOperation = limits.maxOperationAmount?.let { amount > it } == true
        val date = draft.date ?: today
        val soFar = (ledger.existingByDate[date] ?: BigDecimal.ZERO) + (ledger.runningByDate[date] ?: BigDecimal.ZERO)
        val overDaily = limits.maxDailyAmount?.let { (soFar + amount) > it } == true
        return when {
            overOperation -> LimitDecision(index, draft, accepted = false, reason = "exceeds max operation amount")
            overDaily -> LimitDecision(index, draft, accepted = false, reason = "exceeds max daily amount")
            else -> {
                ledger.runningByDate[date] = soFar + amount
                LimitDecision(index, draft, accepted = true, reason = null)
            }
        }
    }

    private fun JsonObjectBuilder.putDecisions(
        dataset: Dataset,
        accepted: List<LimitDecision>,
        rejected: List<LimitDecision>,
    ) {
        put(
            "accepted",
            JsonArray(
                accepted.map { d ->
                    buildJsonObject {
                        put("index", d.index)
                        put("preview", previewOf(dataset, d.draft))
                    }
                },
            ),
        )
        put(
            "rejected",
            JsonArray(
                rejected.map { d ->
                    buildJsonObject {
                        put("index", d.index)
                        put("preview", previewOf(dataset, d.draft))
                        put("reason", d.reason)
                    }
                },
            ),
        )
    }
}
