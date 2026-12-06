// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptProposalStore
import kalita.agent.api.ReceiptReviewModel
import kalita.core.Dataset
import kalita.core.DuplicatePlan
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kalita.storage.api.toOperationColumns

/** Receipts agents sent for review that nobody has decided yet, oldest first. */
fun AppController.pendingReceipts(): List<ReceiptProposal> =
    currentDataDirectory?.let { ReceiptProposalStore(it).pending() }.orEmpty()

fun AppController.saveReceiptReviewDraft(model: ReceiptReviewModel) {
    synchronized(this) {
        val dir = checkNotNull(currentDataDirectory) { "Нет открытой базы" }
        ReceiptProposalStore(dir).saveReviewDraft(model.proposal.id, model.reviewDraft())
    }
}

/**
 * «Сохранить» in the receipt window: writes [model]'s operations as one change set,
 * then records the decision and what it teaches next to the database.
 */
fun AppController.saveReceipt(
    model: ReceiptReviewModel,
    plan: DuplicatePlan = DuplicatePlan(),
): SubmitResult =
    synchronized(this) {
        val dir = currentDataDirectory
        val problems = model.problems()
        when {
            dir == null -> SubmitResult.Failed("Нет открытой базы")
            problems.isNotEmpty() -> SubmitResult.Failed(problems.joinToString("\n"))
            else -> {
                val drafts = model.drafts()
                val toInsert =
                    plan.inserts
                        .filter { it in drafts.indices }
                        .map { drafts[it] }
                        .ifEmpty { if (plan.isEmpty) drafts else emptyList() }
                val title = model.merchant?.trim()?.takeIf { it.isNotEmpty() } ?: "без названия"
                val note = if (plan.updates.isEmpty() && plan.softDeletes.isEmpty()) "" else " (контроль дублей)"
                val (result, changeSetId) =
                    submitChangeWithId("Чек: $title (${toInsert.size})$note") { builder ->
                        for (draft in toInsert) {
                            builder.insert(Table.Operations, builder.nextTempKey(), draft.toOperationColumns())
                        }
                        applyDuplicatePlan(builder, plan)
                    }
                if (result is SubmitResult.Applied) {
                    ReceiptProposalStore(dir).complete(
                        model.proposal.copy(reviewDraft = model.reviewDraft()),
                        model.resolution(changeSetId, toInsert.size),
                        currentDataset() ?: Dataset.EMPTY,
                    )
                }
                result
            }
        }
    }

/** «Отклонить» in the receipt window: nothing is written to the database, the agent is told why. */
fun AppController.rejectReceipt(
    proposal: ReceiptProposal,
    reason: String?,
) {
    synchronized(this) {
        val dir = currentDataDirectory ?: return
        ReceiptProposalStore(dir).reject(proposal, reason?.trim()?.ifEmpty { null }, currentDataset() ?: Dataset.EMPTY)
    }
}
