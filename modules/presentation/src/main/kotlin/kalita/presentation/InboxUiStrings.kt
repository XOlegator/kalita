// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl

/** Localized strings for unified inbox, receipt review, and statement import UI. */
object InboxUiStrings {
    val INBOX_TAB_DRAFTS by str("inbox.tab_drafts", "Agent drafts")
    val INBOX_TAB_RECOVERY by str("inbox.tab_recovery", "Interrupted confirmations")
    val INBOX_APPROVE by str("inbox.approve", "Confirm")
    val INBOX_COMMITTED by str("inbox.committed", "Operation saved")
    val INBOX_NOT_COMMITTED by str("inbox.not_committed", "Operation not saved")
    val INBOX_RECOVERY_HINT by str(
        "inbox.recovery_hint",
        "Check the journal and change history. Leave ambiguous entries unrecovered.",
    )
    val INBOX_RECOVERY_ANDROID_HINT by str(
        "inbox.recovery_android_hint",
        "Confirmation result is unknown. Check the database journal before restoring.",
    )
    val INBOX_EMPTY by str("inbox.empty", "No pending drafts")
    val INBOX_SELECT_PROMPT by str("inbox.select_prompt", "Select a draft to review.")
    val INBOX_ACTIONS_DESC by str("inbox.actions_desc", "Draft actions")
    val INBOX_NO_DATE by str("inbox.no_date", "no date")
    val INBOX_NO_ACCOUNT by str("inbox.no_account", "account not selected")
    val INBOX_UNNAMED_RECEIPT by str("inbox.unnamed_receipt", "Untitled receipt")
    val INBOX_EXPAND_RECEIPT by str("inbox.expand_receipt", "Expand receipt")
    val INBOX_COLLAPSE_RECEIPT by str("inbox.collapse_receipt", "Collapse receipt")
    val INBOX_EDIT_ACTION by str("inbox.edit_action", "Edit…")

    private val tplInboxStatusNone by tpl(
        "inbox.status_empty",
        "Drafts: 0. Interrupted confirmations: {recovery}.",
    )
    private val tplInboxStatusCounts by tpl(
        "inbox.status_counts",
        "Drafts: {pending} (receipts: {receipts}, operations: {ops}). Interrupted confirmations: {recovery}.",
    )
    private val tplInboxDraftsChip by tpl("inbox.chip_drafts", "Drafts ({count})")
    private val tplInboxRecoveryChip by tpl("inbox.chip_recovery", "Interrupted ({count})")
    private val tplInboxItemsShort by tpl("inbox.items_short", "{count} pos.")
    private val tplInboxLineFallback by tpl("inbox.line_fallback", "item {index}")

    val RECEIPT_LINES_TOTAL by str("receipt.lines_total", "Lines total:")
    val RECEIPT_TICKET_TOTAL by str("receipt.ticket_total", "Receipt:")
    val RECEIPT_MATCH by str("receipt.total_matches", "matches")
    private val tplReceiptAgentNote by tpl("receipt.agent_note", "Agent: {note}")
    private val tplReceiptDiff by tpl("receipt.total_diff", "difference {diff}")
    private val tplReceiptConflicts by tpl(
        "receipt.conflicts",
        "Database changed, please retry: {count} conflict(s)",
    )
    val RECEIPT_IGNORE_BANK_PROMPT by str(
        "receipt.ignore_bank_prompt",
        "Mark this bank transaction as ignored so future statement imports skip it?",
    )
    private val tplReceiptDraftSaveError by tpl("receipt.draft_save_error", "Failed to save draft: {reason}")
    private val tplReceiptRejectError by tpl("receipt.reject_error", "Failed to reject receipt: {reason}")
    val RECEIPT_DELETE_FRAMES_ERROR by str("receipt.delete_frames_error", "Failed to delete receipt images")

    fun inboxStatus(
        pending: Int,
        receipts: Int,
        ops: Int,
        recovery: Int,
    ): String =
        if (pending == 0) {
            tplInboxStatusNone.format("recovery" to recovery)
        } else {
            tplInboxStatusCounts.format(
                "pending" to pending,
                "receipts" to receipts,
                "ops" to ops,
                "recovery" to recovery,
            )
        }

    fun inboxDraftsChip(count: Int): String = tplInboxDraftsChip.format("count" to count)

    fun inboxRecoveryChip(count: Int): String = tplInboxRecoveryChip.format("count" to count)

    fun inboxItemsShort(count: Int): String = tplInboxItemsShort.format("count" to count)

    fun inboxLineFallback(index: Int): String = tplInboxLineFallback.format("index" to index)

    fun receiptAgentNote(note: String): String = tplReceiptAgentNote.format("note" to note)

    fun receiptTotalDiff(diff: String): String = tplReceiptDiff.format("diff" to diff)

    fun receiptConflicts(count: Int): String = tplReceiptConflicts.format("count" to count)

    fun receiptDraftSaveError(reason: String): String = tplReceiptDraftSaveError.format("reason" to reason)

    fun receiptRejectError(reason: String): String = tplReceiptRejectError.format("reason" to reason)
}
