// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.ApproveInboxTool
import kalita.agent.api.ListInboxTool
import kalita.agent.api.RejectInboxTool
import kalita.agent.api.UpdateInboxTool
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.OperationDraft
import kalita.presentation.AppStrings
import kalita.storage.api.SyncStatus
import kalita.storage.local.toDataset
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

fun AppController.agentInbox(): JsonObject = withAgentSession { ListInboxTool(it).execute() }

/** The draft of the pending «Входящие» entry [id]; `null` when there is no such pending entry. */
fun AppController.agentInboxDraft(id: String): OperationDraft? =
    withAgentSession { ApproveInboxTool(it).pendingDraft(id) }

/** The drafts of the pending «Входящие» entries [ids] in order; `null` when any is missing or not pending. */
fun AppController.agentInboxDrafts(ids: List<String>): List<OperationDraft>? =
    withAgentSession { ApproveInboxTool(it).pendingDrafts(ids) }

/** What the duplicate control (dev_plan.md «Контроль дублей») asks about that draft before it is confirmed. */
fun AppController.agentInboxDuplicateReport(id: String): DuplicateReport? =
    withAgentSession { ApproveInboxTool(it).duplicateReport(id) }

/** What the duplicate control asks about [ids] before they are confirmed together. */
fun AppController.agentInboxDuplicateReport(ids: List<String>): DuplicateReport? =
    withAgentSession { ApproveInboxTool(it).duplicateReport(ids) }

/** «Подтвердить»: commits the pending draft [id] using [plan]. */
fun AppController.approveAgentInbox(
    id: String,
    plan: DuplicatePlan = DuplicatePlan(inserts = setOf(0)),
    matchedRowsByIndex: Map<Int, List<Long>> = emptyMap(),
): JsonObject = approveAgentInbox(listOf(id), plan, matchedRowsByIndex)

/** «Подтвердить»: commits all pending drafts [ids] in one change set using [plan]. */
fun AppController.approveAgentInbox(
    ids: List<String>,
    plan: DuplicatePlan = DuplicatePlan(inserts = ids.indices.toSet()),
    matchedRowsByIndex: Map<Int, List<Long>> = emptyMap(),
): JsonObject {
    val candidates = collectCloudCandidatesForEntryIds(ids)
    var succeeded = false
    return withAgentSession { agent ->
        check(!agent.readOnly) { AppStrings.READ_ONLY_SESSION }
        try {
            val result = ApproveInboxTool(agent).executeBatch(ids, plan, matchedRowsByIndex)
            succeeded = result["ok"]?.jsonPrimitive?.booleanOrNull == true
            result
        } finally {
            synchronized(this) {
                val sess = session
                val current = mutableState.value as? AppState.Ready
                if (sess != null && current != null) {
                    val dataset = sess.snapshot.toDataset(currentDataDirectory)
                    feedPresenters(dataset)
                    mutableState.value = current.copy(readOnly = sess.status is SyncStatus.ReadOnly, dataset = dataset)
                }
            }
            if (succeeded) autoProcessCompletedCloudTargets(candidates)
        }
    }
}

/** Updates a pending «Входящие» draft [id] in `inbox.jsonl` without touching `Data.mdb`. */
fun AppController.updateAgentInboxDraft(
    id: String,
    draft: OperationDraft,
): JsonObject = withAgentSession { UpdateInboxTool(it).execute(id, draft) }

fun AppController.rejectAgentInbox(
    id: String,
    reason: String? = null,
    ignoreBankTransactions: Boolean = false,
): JsonObject {
    val candidates = collectCloudCandidatesForEntryIds(listOf(id))
    val result = withAgentSession { RejectInboxTool(it).execute(id, reason, ignoreBankTransactions) }
    if (result["ok"]?.jsonPrimitive?.booleanOrNull == true) autoProcessCompletedCloudTargets(candidates)
    return result
}

fun AppController.rejectAgentInbox(
    ids: List<String>,
    reason: String? = null,
    ignoreBankTransactions: Boolean = false,
): JsonObject {
    val candidates = collectCloudCandidatesForEntryIds(ids)
    val result = withAgentSession { RejectInboxTool(it).executeBatch(ids, reason, ignoreBankTransactions) }
    if (result["ok"]?.jsonPrimitive?.booleanOrNull == true) autoProcessCompletedCloudTargets(candidates)
    return result
}
