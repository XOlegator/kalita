// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.agent.api.ReceiptProposal
import kalita.agent.api.UnifiedInboxSnapshot
import kalita.agent.api.countPendingUnifiedInbox
import kalita.agent.api.inboxEntryHasBankTx
import kalita.agent.api.inboxEntryToReceiptProposal
import kalita.agent.api.loadUnifiedInbox

/** Snapshot of all pending drafts grouped by receipt plus recovery entries and bank-statement presence. */
fun AndroidAppController.unifiedInbox(): UnifiedInboxSnapshot? =
    synchronized(this) {
        val directory = agentDataDirectory ?: return@synchronized null
        val dataset = (state.value as? AndroidAppState.Ready)?.dataset ?: return@synchronized null
        loadUnifiedInbox(directory, dataset)
    }

/** Number of visible pending nodes (receipt groups + standalone drafts) for the journal menu badge. */
fun AndroidAppController.pendingInboxCount(): Int =
    synchronized(this) {
        agentDataDirectory?.let(::countPendingUnifiedInbox) ?: 0
    }

/** Converts a single-entry pending expense (or group member) into a [ReceiptProposal] for [ReceiptReviewScreen]. */
fun AndroidAppController.inboxEntryProposal(id: String): ReceiptProposal? =
    synchronized(this) {
        val directory = agentDataDirectory ?: return@synchronized null
        val dataset = (state.value as? AndroidAppState.Ready)?.dataset ?: return@synchronized null
        inboxEntryToReceiptProposal(directory, dataset, id)
    }

/** `true` when [id] (either a single entry or receipt group) carries `BankTxMeta` from statement import. */
fun AndroidAppController.inboxHasBankTx(id: String): Boolean =
    synchronized(this) {
        agentDataDirectory?.let { inboxEntryHasBankTx(it, id) } ?: false
    }
