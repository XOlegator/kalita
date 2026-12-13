// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.agent.api.AgentSession
import kalita.agent.api.ApproveInboxTool
import kalita.agent.api.InboxRecovery
import kalita.agent.api.ListInboxTool
import kalita.agent.api.RejectInboxTool
import kalita.agent.api.UpdateInboxTool
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.OperationDraft
import kalita.presentation.AndroidWorkflowStrings
import kalita.presentation.AppStrings
import kalita.storage.api.SyncStatus
import kotlinx.serialization.json.JsonObject

private fun <T> AndroidAppController.withAgentSession(block: (AgentSession) -> T): T =
    synchronized(this) {
        val sess = checkNotNull(session) { AppStrings.NO_DATABASE_OPEN }
        val directory = checkNotNull(agentDataDirectory) { AndroidWorkflowStrings.INBOX_NO_DIR }
        AgentSession.borrow(sess, directory).use(block)
    }

fun AndroidAppController.agentInbox(): Pair<JsonObject, JsonObject> =
    withAgentSession { ListInboxTool(it).execute() to InboxRecovery(it).list() }

/** The draft of the pending «Входящие» entry [id]; `null` when there is no such pending entry. */
fun AndroidAppController.agentInboxDraft(id: String): OperationDraft? =
    withAgentSession { ApproveInboxTool(it).pendingDraft(id) }

/** The drafts of the pending «Входящие» entries [ids] in order; `null` when any is missing or not pending. */
fun AndroidAppController.agentInboxDrafts(ids: List<String>): List<OperationDraft>? =
    withAgentSession { ApproveInboxTool(it).pendingDrafts(ids) }

/** What the duplicate control (dev_plan.md «Контроль дублей») asks about that draft before it is confirmed. */
fun AndroidAppController.agentInboxDuplicateReport(id: String): DuplicateReport? =
    withAgentSession { ApproveInboxTool(it).duplicateReport(id) }

/** What the duplicate control asks about [ids] before they are confirmed together. */
fun AndroidAppController.agentInboxDuplicateReport(ids: List<String>): DuplicateReport? =
    withAgentSession { ApproveInboxTool(it).duplicateReport(ids) }

/**
 * One action on a draft or an interrupted approval. `approve` takes [plan] — the duplicate
 * control's answer ([kalita.core.DuplicateSession.plan]); by default the draft is written as it
 * is, a plan may instead replace journal rows with it or leave them, filled in, in place of it.
 */
fun AndroidAppController.processAgentInbox(
    id: String,
    action: String,
    plan: DuplicatePlan = DuplicatePlan(inserts = setOf(0)),
    matchedRowsByIndex: Map<Int, List<Long>> = emptyMap(),
    ignoreBankTransactions: Boolean = false,
): JsonObject = processAgentInbox(listOf(id), action, plan, matchedRowsByIndex, ignoreBankTransactions)

/** Batch variant of [processAgentInbox] (supports whole-receipt approve/reject across [ids]). */
fun AndroidAppController.processAgentInbox(
    ids: List<String>,
    action: String,
    plan: DuplicatePlan = DuplicatePlan(inserts = ids.indices.toSet()),
    matchedRowsByIndex: Map<Int, List<Long>> = emptyMap(),
    ignoreBankTransactions: Boolean = false,
): JsonObject =
    synchronized(this) {
        val sess = checkNotNull(session) { AppStrings.NO_DATABASE_OPEN }
        check(sess.status !is SyncStatus.ReadOnly) { AppStrings.READ_ONLY_SESSION }
        try {
            withAgentSession { agent ->
                when (action) {
                    "approve" -> ApproveInboxTool(agent).executeBatch(ids, plan, matchedRowsByIndex)
                    "reject" -> {
                        val tool = RejectInboxTool(agent)
                        var last = JsonObject(emptyMap())
                        for (id in ids) {
                            last = tool.execute(id, ignoreBankTransactions = ignoreBankTransactions)
                        }
                        last
                    }
                    "committed" -> InboxRecovery(agent).resolve(ids.single(), true)
                    "notCommitted" -> InboxRecovery(agent).resolve(ids.single(), false)
                    else -> error(AndroidWorkflowStrings.UNKNOWN_ACTION)
                }
            }
        } finally {
            publish(sess)
        }
    }

/** Updates an existing pending draft's fields back in `inbox.jsonl` without writing to `Data.mdb`. */
fun AndroidAppController.updateAgentInboxDraft(
    id: String,
    draft: OperationDraft,
): JsonObject = withAgentSession { UpdateInboxTool(it).execute(id, draft) }
