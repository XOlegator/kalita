// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.agent.api.AgentSession
import kalita.agent.api.ApproveInboxTool
import kalita.agent.api.InboxRecovery
import kalita.agent.api.ListInboxTool
import kalita.agent.api.RejectInboxTool
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.OperationDraft
import kalita.storage.api.SyncStatus
import kotlinx.serialization.json.JsonObject

private fun <T> AndroidAppController.withAgentSession(block: (AgentSession) -> T): T =
    synchronized(this) {
        val sess = checkNotNull(session) { "Нет открытой базы" }
        val directory = checkNotNull(agentDataDirectory) { "Нет каталога входящих" }
        AgentSession.borrow(sess, directory).use(block)
    }

fun AndroidAppController.agentInbox(): Pair<JsonObject, JsonObject> =
    withAgentSession { ListInboxTool(it).execute() to InboxRecovery(it).list() }

/** The draft of the pending «Входящие» entry [id]; `null` when there is no such pending entry. */
fun AndroidAppController.agentInboxDraft(id: String): OperationDraft? =
    withAgentSession { ApproveInboxTool(it).pendingDraft(id) }

/** What the duplicate control (dev_plan.md «Контроль дублей») asks about that draft before it is confirmed. */
fun AndroidAppController.agentInboxDuplicateReport(id: String): DuplicateReport? =
    withAgentSession { ApproveInboxTool(it).duplicateReport(id) }

/**
 * One action on a draft or an interrupted approval. `approve` takes [plan] — the duplicate
 * control's answer ([kalita.core.DuplicateSession.plan]); by default the draft is written as it
 * is, a plan may instead replace journal rows with it or leave them, filled in, in place of it.
 */
fun AndroidAppController.processAgentInbox(
    id: String,
    action: String,
    plan: DuplicatePlan = DuplicatePlan(inserts = setOf(0)),
): JsonObject =
    synchronized(this) {
        val sess = checkNotNull(session) { "Нет открытой базы" }
        check(sess.status !is SyncStatus.ReadOnly) { "База открыта только для чтения" }
        try {
            withAgentSession { agent ->
                when (action) {
                    "approve" -> ApproveInboxTool(agent).execute(id, plan)
                    "reject" -> RejectInboxTool(agent).execute(id)
                    "committed" -> InboxRecovery(agent).resolve(id, true)
                    "notCommitted" -> InboxRecovery(agent).resolve(id, false)
                    else -> error("Неизвестное действие")
                }
            }
        } finally {
            publish(sess)
        }
    }
