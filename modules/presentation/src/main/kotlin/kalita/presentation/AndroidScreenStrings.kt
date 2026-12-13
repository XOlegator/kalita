// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl
import kalita.presentation.MsgRegistry.tplPlural

/** Android screen headings, journal/period summary, and sync status strings. */
object AndroidScreenStrings {
    val INCOME_EXPENSES_TITLE by str("android.income_expenses_title", "Income and expenses")
    val JOURNAL_READ_ONLY_BANNER by str(
        "android.journal_readonly_banner",
        "View only — database is open elsewhere",
    )
    val JOURNAL_SHOW_OLDER by str("android.journal_show_older", "Show earlier operations")
    val JOURNAL_SYNCING by str("android.journal_syncing", "Syncing…")
    val JOURNAL_SYNC by str("android.journal_sync", "Sync")
    val OPERATION_ACTIONS_DESC by str("android.operation_actions_desc", "Operation actions")
    val NO_DATE_TITLE by str("android.no_date_title", "No date")
    val COULD_NOT_SAVE by str("android.could_not_save", "Could not save")
    val TODAY_BUTTON by str("android.today_button", "Today")
    val RECENT_SECTION by str("android.recent_section", "Recent")
    val FREQUENT_SECTION by str("android.frequent_section", "Frequent")
    val DICTIONARIES_TITLE by str("android.dictionaries_title", "Dictionaries")
    val BACK_AGAIN_TO_EXIT by str("android.back_again_exit", "Press Back again to exit")

    val PERIOD_CURRENCY_UNKNOWN by str("android.period_currency_unknown", "currency not set")
    val PERIOD_SUMMARY_HEADING by str("android.period_summary_heading", "Totals for selected period")
    val PERIOD_NO_ACTIVITY by str("android.period_no_activity", "No activity for this period")
    val PERIOD_COL_ACCOUNT by str("android.period_col_account", "Account")
    val PERIOD_ALL_ACCOUNTS by str("android.period_all_accounts", "All accounts")
    val PERIOD_SCROLL_MISSING_HINT by str(
        "android.period_scroll_missing",
        "— missing rate, date, or amount · scroll table",
    )
    val PERIOD_SCROLL_HINT by str(
        "android.period_scroll_hint",
        "Scroll the table to view accounts and amounts",
    )

    val SYNC_SYNCED by str("android.sync_synced", "Everything synced")
    val SYNC_OFFLINE by str("android.sync_offline", "Offline — changes are saved on the phone")

    private val tplPeriodCurrencyRate by tpl(
        "android.period_currency_rate",
        "{currency} · rate and balance at end of period",
    )
    private val tplSyncPending by tplPlural(
        "android.sync_pending",
        "Pending upload: {count} change",
        "Pending upload: {count} changes",
    )
    private val tplSyncConflicted by tplPlural(
        "android.sync_conflicted",
        "Conflict with changes on another device ({count}) — resolve on desktop",
        "Conflict with changes on another device ({count}) — resolve on desktop",
    )
    private val tplErrorWithReason by tpl("android.error_with_reason", "Error: {reason}")

    fun periodCurrencyRate(currency: String): String = tplPeriodCurrencyRate.format("currency" to currency)

    fun syncPending(count: Int): String = tplSyncPending.format(count, "count" to count)

    fun syncConflicted(count: Int): String = tplSyncConflicted.format(count, "count" to count)

    fun errorWithReason(reason: String): String = tplErrorWithReason.format("reason" to reason)
}
