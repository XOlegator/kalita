// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.agent.api.ReceiptCategorizationStore
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptProposalStore
import kalita.agent.api.ReceiptReviewModel
import kalita.agent.api.UnifiedReceiptCompleteContext
import kalita.agent.api.completeUnifiedReceipt
import kalita.agent.api.rejectUnifiedReceipt
import kalita.agent.api.saveUnifiedReceiptDraft
import kalita.core.Dataset
import kalita.core.DuplicatePlan
import kalita.presentation.AppStrings
import kalita.presentation.HistoryStrings
import kalita.presentation.ReceiptDuplicateTexts
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.api.toOperationColumns
import java.io.File
import java.io.InputStream

/** Receipt settings, proposals and frames share the active session's data directory. */
internal fun AndroidAppController.receiptDirectory(): File =
    checkNotNull(agentDataDirectory) { AppStrings.NO_DATABASE_OPEN }

private fun AndroidAppController.receiptStore(): ReceiptProposalStore = ReceiptProposalStore(receiptDirectory())

fun AndroidAppController.receiptCategorization(): ReceiptCategorizationStore =
    ReceiptCategorizationStore(receiptDirectory())

/** Receipts waiting for a decision, oldest first. */
fun AndroidAppController.pendingReceipts(): List<ReceiptProposal> {
    val directory = receiptDirectory()
    ReceiptFrameStore(directory).deleteOrphans()
    val proposals = receiptStore().all()
    proposals
        .filter {
            it.status == kalita.agent.api.RECEIPT_STATUS_SAVED ||
                it.status == kalita.agent.api.RECEIPT_STATUS_REJECTED
        }.forEach { deleteReceiptFrames(it) }
    return proposals.filter { it.status == kalita.agent.api.RECEIPT_STATUS_PENDING }
}

internal fun AndroidAppController.receiptFrames(proposal: ReceiptProposal): List<File> =
    ReceiptFrameStore(receiptDirectory()).frames(proposal.id)

internal fun AndroidAppController.deleteReceiptFrames(proposal: ReceiptProposal): Result<Unit> =
    runCatching { ReceiptFrameStore(receiptDirectory()).deleteFrames(proposal.id) }

/**
 * Brings in a `receipt-proposals/<id>.json` made by an agent on another machine (the phone runs no
 * agent itself). `null` when [input] is not a proposal file.
 */
fun AndroidAppController.importReceipt(input: InputStream): ReceiptProposal? =
    receiptStore().import(input.readBytes().toString(Charsets.UTF_8))

/** «Сохранить в базу»: the model's operations as **one** change set — the drafts named by
 * [plan]'s inserts plus the plan's row deletions and enrichment — then the decision and what it teaches. */
fun AndroidAppController.saveReceipt(
    model: ReceiptReviewModel,
    plan: DuplicatePlan = DuplicatePlan(),
    matchedRowIds: List<Long> = emptyList(),
): SubmitResult {
    val problems = model.problems()
    if (problems.isNotEmpty()) return SubmitResult.Failed(problems.joinToString("\n"))
    val drafts = model.drafts()
    val toInsert =
        plan.inserts
            .filter { it in drafts.indices }
            .map { drafts[it] }
            .ifEmpty { if (plan.isEmpty) drafts else emptyList() }
    val title = model.merchant?.trim()?.takeIf { it.isNotEmpty() } ?: HistoryStrings.HIST_RECEIPT_UNTITLED
    val withDuplicates = plan.updates.isNotEmpty() || plan.softDeletes.isNotEmpty()
    var changeSetId: String? = null
    val insertedKeys = ArrayList<TempKey>(toInsert.size)
    val result =
        submitChange(
            HistoryStrings.histReceipt(title, toInsert.size, withDuplicates),
            onBuilt = { changeSetId = it.id.toString() },
        ) { builder ->
            for (draft in toInsert) {
                val key = builder.nextTempKey()
                insertedKeys += key
                builder.insert(Table.Operations, key, draft.toOperationColumns())
            }
            applyDuplicatePlan(builder, plan)
        }
    if (result is SubmitResult.Applied) {
        val dataset = (state.value as? AndroidAppState.Ready)?.dataset ?: Dataset.EMPTY
        completeUnifiedReceipt(
            UnifiedReceiptCompleteContext(
                dataDirectory = receiptDirectory(),
                dataset = dataset,
                model = model,
                changeSetId = changeSetId,
                insertedTempKeys = insertedKeys,
                appliedTempKeys = result.tempKeys,
                plan = plan,
                matchedRowIds = matchedRowIds,
                device = "android",
            ),
        )
        deleteReceiptFrames(model.proposal)
    }
    return result
}

fun AndroidAppController.deferReceipt(model: ReceiptReviewModel): Result<Unit> =
    runCatching {
        val dataset = (state.value as? AndroidAppState.Ready)?.dataset ?: error(AppStrings.NO_DATABASE_OPEN)
        val report = receiptDuplicateReport(model, includeIncompleteTotal = true)
        val warning =
            if (report.clean) {
                null
            } else {
                ReceiptDuplicateTexts.report(dataset, report, model.rows.size)
            }
        val deferred =
            ReceiptReviewModel(
                model.proposal.copy(reviewDraft = model.reviewDraft().copy(duplicateWarning = warning)),
                dataset,
            )
        saveUnifiedReceiptDraft(receiptDirectory(), dataset, deferred)
    }.map { }

/** «Отклонить»: nothing is written to the database. */
fun AndroidAppController.rejectReceipt(
    proposal: ReceiptProposal,
    reason: String?,
    ignoreBankTransactions: Boolean = false,
) {
    val dataset = (state.value as? AndroidAppState.Ready)?.dataset ?: Dataset.EMPTY
    rejectUnifiedReceipt(
        dataDirectory = receiptDirectory(),
        dataset = dataset,
        proposal = proposal,
        reason = reason?.trim()?.ifEmpty { null },
        ignoreBankTransactions = ignoreBankTransactions,
    )
    deleteReceiptFrames(proposal)
}
