// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl
import kalita.presentation.MsgRegistry.tplPlural

/** Localized strings for Desktop dialogs, inbox recovery, CSV mapping, and date editors. */
object DesktopStrings {
    val DELETED_BADGE by str("common.deleted_badge", " [deleted]")

    val RECOVERY_TITLE by str("inbox.recovery_title", "Recovery")
    val RECOVERY_SELECT by str("inbox.recovery_select", "Select an interrupted confirmation.")
    val INBOX_NO_LONGER_PENDING by str("inbox.no_longer_pending", "Draft is no longer awaiting confirmation.")
    val BANK_EXPENSE by str("inbox.bank_expense", "Expense")
    val BANK_INCOME by str("inbox.bank_income", "Income")

    val CSV_TITLE by str("csv.title", "CSV column mapping")
    val CSV_HINT by str(
        "csv.hint",
        "Choose the first data row and assign columns. Row numbers exclude empty lines.",
    )
    val CSV_FIRST_ROW by str("csv.first_row", "First data row")
    val CSV_COL_DATE by str("csv.col_date", "Date")
    val CSV_COL_AMOUNT by str("csv.col_amount", "Amount")
    val CSV_COL_DEBIT by str("csv.col_debit", "Debit")
    val CSV_COL_CREDIT by str("csv.col_credit", "Credit")
    val CSV_COL_CURRENCY by str("csv.col_currency", "Currency")
    val CSV_COL_DESCRIPTION by str("csv.col_description", "Description")
    val CSV_COL_ACCOUNT by str("csv.col_account", "Account")
    val CSV_COL_ID by str("csv.col_id", "ID")
    val CSV_COL_STATUS by str("csv.col_status", "Status")
    val CSV_PICK_DATE_COL by str("csv.pick_date_column", "Select the date column.")
    val CSV_EMPTY_ROWS by str("csv.empty_rows", "CSV contains no rows")

    val RECON_SETTINGS_TITLE by str("import.recon_settings_title", "Statement reconciliation settings")
    val RECON_CROSS_CURRENCY by str(
        "import.recon_cross_currency",
        "Match transactions in another currency using exchange rate",
    )
    val RECON_CANCEL_HINT by str(
        "import.recon_cancel_hint",
        "Cancel leaves statements in inbox without processing.",
    )
    val RECON_TOLERANCE_PCT by str("import.recon_tolerance_pct", "Allowed amount deviation:")

    val INBOX_COL_CREATED by str("inbox.col_created", "Created")
    val INBOX_COL_DATE by str("inbox.col_date", "Date")
    val INBOX_COL_AMOUNT by str("inbox.col_amount", "Amount")
    val INBOX_COL_CURRENCY by str("inbox.col_currency", "Currency")
    val INBOX_COL_TYPE by str("inbox.col_type", "Type")
    val INBOX_COL_CATEGORY by str("inbox.col_category", "Category")
    val INBOX_COL_COUNTERPARTY by str("inbox.col_counterparty", "Counterparty")
    val INBOX_COL_ACCOUNT_FROM by str("inbox.col_account_from", "From account")
    val INBOX_COL_ACCOUNT_TO by str("inbox.col_account_to", "To account")
    val INBOX_COL_COMMENT by str("inbox.col_comment", "Comment")
    val INBOX_COL_AGENT by str("inbox.col_agent", "Agent")
    val INBOX_COL_REQUEST by str("inbox.col_request", "Request")

    val RATE_SAVE_CONFLICTS by str(
        "rates.save_conflicts",
        "Not saved: data was modified externally, please retry.",
    )
    val IMPORT_PREV_RECOVERED by str(
        "import.prev_recovered",
        "Previous import recovered. Refresh reconciliation.",
    )
    val IMPORT_PREV_INCOMPLETE by str(
        "import.prev_incomplete",
        "Previous import is incomplete or running. Check the journal and bank links before recovering.",
    )
    val IMPORT_ALREADY_PROCESSED by str(
        "import.already_processed",
        "Statement rows are already processed or duplicated. Refresh reconciliation.",
    )
    val IMPORT_RESOLVE_LINKS_FAILED by str(
        "import.resolve_links_failed",
        "Could not resolve all created operations",
    )

    private val tplApproveOne by tpl("inbox.approve_one_confirm", "Confirm draft {id}?")
    private val tplApproveMany by tplPlural(
        "inbox.approve_many_confirm",
        "Confirm {count} selected draft?",
        "Confirm {count} selected drafts?",
    )
    private val tplRejectOne by tpl("inbox.reject_one_confirm", "Reject draft {id}?")
    private val tplRejectMany by tplPlural(
        "inbox.reject_many_confirm",
        "Reject {count} selected draft?",
        "Reject {count} selected drafts?",
    )
    private val tplRecoveryCommitted by tpl(
        "inbox.recovery_committed_question",
        """
        Operation is definitely saved: the draft will be marked confirmed. If this is wrong, the operation may be lost.

        Check the database journal and change history.

        Have you verified draft {id} and are you sure about the outcome?
        """.trimIndent(),
    )
    private val tplRecoveryNotCommitted by tpl(
        "inbox.recovery_not_committed_question",
        """
        Operation is definitely not saved: the draft will return to pending. If this is wrong, re-confirming may create a duplicate.

        Check the database journal and change history.

        Have you verified draft {id} and are you sure about the outcome?
        """.trimIndent(),
    )
    private val tplRecoveryFailed by tpl("inbox.recovery_failed", "Failed to recover draft: {reason}")
    private val tplInboxProcessFailed by tpl("inbox.process_failed", "Failed to process draft: {reason}")
    private val tplInboxLoadFailed by tpl("inbox.load_failed", "Failed to load drafts: {reason}")
    private val tplRecoveryLoadFailed by tpl(
        "inbox.recovery_load_failed",
        "Failed to load interrupted confirmations: {reason}",
    )
    private val tplCsvReadFailed by tpl("csv.read_failed", "Failed to read CSV: {reason}")
    private val tplQuarterLabel by tpl("date.quarter_year", "Q{quarter} {year}")

    fun approveConfirm(ids: List<String>): String =
        if (ids.size == 1) {
            tplApproveOne.format("id" to ids.single())
        } else {
            tplApproveMany.format(ids.size, "count" to ids.size)
        }

    fun rejectConfirm(ids: List<String>): String =
        if (ids.size == 1) {
            tplRejectOne.format("id" to ids.single())
        } else {
            tplRejectMany.format(ids.size, "count" to ids.size)
        }

    fun recoveryQuestion(
        committed: Boolean,
        id: String,
    ): String =
        if (committed) {
            tplRecoveryCommitted.format("id" to id)
        } else {
            tplRecoveryNotCommitted.format("id" to id)
        }

    fun recoveryFailed(reason: String): String = tplRecoveryFailed.format("reason" to reason)

    fun inboxProcessFailed(reason: String): String = tplInboxProcessFailed.format("reason" to reason)

    fun inboxLoadFailed(reason: String): String = tplInboxLoadFailed.format("reason" to reason)

    fun recoveryLoadFailed(reason: String): String = tplRecoveryLoadFailed.format("reason" to reason)

    fun csvReadFailed(reason: String): String = tplCsvReadFailed.format("reason" to reason)

    fun quarterLabel(
        quarter: Int,
        year: Int,
    ): String = tplQuarterLabel.format("quarter" to quarter, "year" to year)
}
