// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.InboxDisplayNode
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptProposalStore
import kalita.agent.api.ReceiptReviewModel
import kalita.agent.api.UnifiedInboxSnapshot
import kalita.agent.api.UnifiedReceiptCompleteContext
import kalita.agent.api.completeUnifiedReceipt
import kalita.agent.api.countPendingUnifiedInbox
import kalita.agent.api.inboxEntryHasBankTx
import kalita.agent.api.inboxEntryToReceiptProposal
import kalita.agent.api.loadUnifiedInbox
import kalita.agent.api.rejectUnifiedReceipt
import kalita.agent.api.saveUnifiedReceiptDraft
import kalita.core.Dataset
import kalita.core.DuplicatePlan
import kalita.core.OperationKind
import kalita.presentation.AppStrings
import kalita.presentation.HistoryStrings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.api.toOperationColumns

fun AppController.unifiedInbox(): UnifiedInboxSnapshot? =
    synchronized(this) {
        val dir = currentDataDirectory
        val dataset = currentDataset()
        if (dir != null && dataset != null) loadUnifiedInbox(dir, dataset) else null
    }

fun AppController.pendingInboxCount(): Int =
    synchronized(this) {
        currentDataDirectory?.let(::countPendingUnifiedInbox) ?: 0
    }

fun AppController.inboxEntryProposal(entryId: String): ReceiptProposal? =
    synchronized(this) {
        val dir = currentDataDirectory
        val dataset = currentDataset()
        if (dir != null && dataset != null) inboxEntryToReceiptProposal(dir, dataset, entryId) else null
    }

fun AppController.inboxHasBankTx(id: String): Boolean =
    synchronized(this) {
        currentDataDirectory?.let { inboxEntryHasBankTx(it, id) } ?: false
    }

internal fun AppController.nextAutoShowAgentDraft(snoozedIds: Set<String>): AutoShowAgentTarget? {
    val next =
        unifiedInbox()
            ?.nodes
            ?.firstOrNull { !it.device.startsWith("import:") && it.id !in snoozedIds }
    return when (next) {
        null -> null
        is InboxDisplayNode.ReceiptGroup -> AutoShowAgentTarget.Receipt(next.proposal)
        is InboxDisplayNode.SingleEntry ->
            if (next.kind == OperationKind.Income || next.kind == OperationKind.Transfer) {
                AutoShowAgentTarget.Operation(next.id, next.entry.draft)
            } else {
                inboxEntryProposal(next.id)?.let { AutoShowAgentTarget.Receipt(it) }
            }
    }
}

/** Receipts agents sent for review that nobody has decided yet, oldest first. */
fun AppController.pendingReceipts(): List<ReceiptProposal> =
    currentDataDirectory?.let { ReceiptProposalStore(it).pending() }.orEmpty()

fun AppController.saveReceiptReviewDraft(model: ReceiptReviewModel) {
    synchronized(this) {
        val dir = checkNotNull(currentDataDirectory) { AppStrings.NO_DATABASE_OPEN }
        saveUnifiedReceiptDraft(dir, currentDataset(), model)
    }
}

/**
 * «Сохранить» in the receipt window: writes [model]'s operations as one change set,
 * then records the decision, learning feedback, and any bank link next to the database.
 */
fun AppController.saveReceipt(
    model: ReceiptReviewModel,
    plan: DuplicatePlan = DuplicatePlan(),
    matchedRowIds: List<Long> = emptyList(),
): SubmitResult =
    synchronized(this) {
        val dir = currentDataDirectory
        val problems = model.problems()
        when {
            dir == null -> SubmitResult.Failed(AppStrings.NO_DATABASE_OPEN)
            problems.isNotEmpty() -> SubmitResult.Failed(problems.joinToString("\n"))
            else -> {
                val drafts = model.drafts()
                val toInsert =
                    plan.inserts
                        .filter { it in drafts.indices }
                        .map { drafts[it] }
                        .ifEmpty { if (plan.isEmpty) drafts else emptyList() }
                val title =
                    model.merchant?.trim()?.takeIf { it.isNotEmpty() } ?: HistoryStrings.HIST_RECEIPT_UNTITLED
                val withDuplicates = plan.updates.isNotEmpty() || plan.softDeletes.isNotEmpty()
                val insertedKeys = ArrayList<TempKey>(toInsert.size)
                val (result, changeSetId) =
                    submitChangeWithId(HistoryStrings.histReceipt(title, toInsert.size, withDuplicates)) { builder ->
                        for (draft in toInsert) {
                            val key = builder.nextTempKey()
                            insertedKeys += key
                            builder.insert(Table.Operations, key, draft.toOperationColumns())
                        }
                        applyDuplicatePlan(builder, plan)
                    }
                if (result is SubmitResult.Applied) {
                    completeUnifiedReceipt(
                        UnifiedReceiptCompleteContext(
                            dataDirectory = dir,
                            dataset = currentDataset() ?: Dataset.EMPTY,
                            model = model,
                            changeSetId = changeSetId,
                            insertedTempKeys = insertedKeys,
                            appliedTempKeys = result.tempKeys,
                            plan = plan,
                            matchedRowIds = matchedRowIds,
                            device = "desktop",
                        ),
                    )
                    autoProcessCloudReceiptAfterReview(model.proposal)
                }
                result
            }
        }
    }

/** «Отклонить» in the receipt window: nothing is written to the database, the agent is told why. */
fun AppController.rejectReceipt(
    proposal: ReceiptProposal,
    reason: String?,
    ignoreBankTransactions: Boolean = false,
) {
    synchronized(this) {
        val dir = currentDataDirectory ?: return
        rejectUnifiedReceipt(
            dataDirectory = dir,
            dataset = currentDataset() ?: Dataset.EMPTY,
            proposal = proposal,
            reason = reason?.trim()?.ifEmpty { null },
            ignoreBankTransactions = ignoreBankTransactions,
        )
        autoProcessCloudReceiptAfterReview(proposal)
    }
}
