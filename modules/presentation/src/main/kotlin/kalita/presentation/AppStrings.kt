// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl

/**
 * Shared application-level UI strings (menus, file dialogs, status bar, errors, Nextcloud,
 * and quick-filter icons).
 */
object AppStrings {
    val MENU_FILE by str("menu.file", "&File")
    val MENU_OPEN by str("menu.file.open", "&Open…")
    val MENU_RECENT by str("menu.file.recent", "&Recent")
    val MENU_REFRESH by str("menu.file.refresh", "&Refresh")
    val MENU_MOVE_TO_NEXTCLOUD by str("menu.file.move_nextcloud", "Move database to Nextcloud…")
    val MENU_OPEN_FROM_NEXTCLOUD by str("menu.file.open_nextcloud", "Open database from Nextcloud…")
    val MENU_CLOSE_DATABASE by str("menu.file.close_db", "&Close database")
    val MENU_QUIT by str("menu.file.quit", "&Quit")
    val MENU_DICTIONARIES by str("menu.dictionaries", "&Dictionaries")
    val MENU_JOURNALS by str("menu.journals", "&Journals")
    val MENU_FILTER by str("menu.filter", "&Filter")
    val MENU_VIEW by str("menu.view", "&View")
    val MENU_HELP by str("menu.help", "&Help")
    val MENU_ABOUT by str("menu.help.about", "&About")

    val ABOUT_TITLE by str("about.title", "About Kalita")
    private val tplAboutBody by tpl(
        "about.body",
        """
        Kalita — personal & family budget manager.

        Version: {version}
        Author: Oleg Ekhlakov <o.ekhlakov@protonmail.com>

        Compatible with X-Cash 2.1 (Data.mdb).
        License: GPL-3.0-only
        """.trimIndent(),
    )

    val OK by str("common.ok", "OK")
    val YES by str("common.yes", "Yes")
    val NO by str("common.no", "No")
    val BACK by str("common.back", "Back")
    val NEXT by str("common.next", "Next")
    val CHOOSE by str("common.choose", "Choose")
    val ERROR_TITLE by str("common.error_title", "Error")
    val CONFLICT_TITLE by str("common.conflict_title", "Conflict")
    val CONFLICT_EXTERNAL by str("common.conflict_external", "Data was modified externally.")
    val READ_ONLY_TITLE by str("common.read_only_title", "Read-only")
    val READ_ONLY_MESSAGE by str(
        "common.read_only_message",
        "Database opened in read-only mode: file is in use by another program.",
    )
    val READ_ONLY_BADGE by str("window.read_only_badge", " [read-only]")
    val READ_ONLY_STATUS by str("window.read_only_status", " · Read-only")
    val READ_ONLY_SESSION by str("controller.read_only_session", "Database is opened in read-only mode")
    val NO_DATABASE_OPEN by str("controller.no_database", "No open database")
    val DATABASE_CLOSED by str("controller.database_closed", "Database closed")
    val OPEN_ERROR_TITLE by str("window.open_error_title", "Failed to open")
    val FILE_NOT_FOUND_TITLE by str("window.file_not_found_title", "File not found")
    private val tplLastDbNotFound by tpl(
        "window.last_db_not_found",
        """
        Last database "{path}" was not found.
        Please select a database manually.
        """.trimIndent(),
    )
    val OPEN_DB_DIALOG_TITLE by str("dialog.open_db_title", "Open database")
    val MDB_FILE_FILTER by str("dialog.mdb_filter", "Microsoft Access (*.mdb);;All files (*)")
    val STATUS_NO_DATABASE by str("status.no_database", "No database open")
    val STATUS_ERROR by str("status.error", "Error")
    private val tplStatusOps by tpl("status.operations_count", " · Operations: {count}")
    val TOTALS_LABEL by str("journal.totals_label", "Totals")

    private val tplCliUnknownOption by tpl(
        "cli.unknown_option_hint",
        """
        Unknown option "{option}".
        `kalita --help` lists terminal and agent commands (including --version); run without options to start the GUI.
        """.trimIndent(),
    )

    val NEXTCLOUD_TITLE by str("nextcloud.title", "Nextcloud")
    val NEXTCLOUD_LOGIN_TITLE by str("nextcloud.login_title", "Nextcloud sign-in")
    val NEXTCLOUD_LOGIN_WAIT by str("nextcloud.login_wait", "Complete sign-in in the opened browser page…")
    val NEXTCLOUD_SERVER_URL_LABEL by str("nextcloud.server_url", "Server address")
    val NEXTCLOUD_CONTINUE by str("nextcloud.continue", "Continue")
    val NEXTCLOUD_REMOTE_PATH_LABEL by str("nextcloud.remote_path", "Database path on server:")
    val NEXTCLOUD_UP by str("nextcloud.up", "⬆ Up")
    val NEXTCLOUD_NO_LOCAL_DB by str("nextcloud.no_local_db", "No open local database")
    val NEXTCLOUD_ALREADY_EXISTS by str("nextcloud.already_exists", "A file already exists at this server path")
    private val tplNcStartFailed by tpl("nextcloud.start_failed", "Failed to start sign-in: {reason}")
    private val tplNcPollFailed by tpl("nextcloud.poll_failed", "Error while checking sign-in: {reason}")
    private val tplNcListFailed by tpl("nextcloud.list_failed", "Failed to load folder list: {reason}")

    val QUICK_FILTERS_LABEL by str("filter.quick_bar_label", "Quick filters:")
    val QUICK_FILTER_IN_JOURNAL by str("filter.quick_in_journal_suffix", " · in journal")
    val DATE_ADD_INTERVAL_TIP by str("date.add_interval_tip", "Add selected range to the list")
    val DATE_REMOVE_INTERVAL_TIP by str("date.remove_interval_tip", "Remove selected range from the list")
    val AGENT_LIMIT_HINT by str("agents.limit_hint", "number or blank")

    val ICON_FILTER_ALT by str("icon.filter_alt", "Filter (default)")
    val ICON_CALENDAR_MONTH by str("icon.calendar_month", "Period / month")
    val ICON_TODAY by str("icon.today", "Day / date")
    val ICON_SHOPPING_CART by str("icon.shopping_cart", "Shopping / groceries")
    val ICON_PAYMENTS by str("icon.payments", "Amounts / cash")
    val ICON_WALLET by str("icon.wallet", "Accounts / wallet")
    val ICON_CREDIT_CARD by str("icon.credit_card", "Bank card")
    val ICON_SWAP_HORIZ by str("icon.swap_horiz", "Transfers / exchange")
    val ICON_RECEIPT_LONG by str("icon.receipt_long", "Receipts / statements")
    val ICON_SELL by str("icon.sell", "Category / tag")

    val BUDGET_MOVE_UP_FAIL by str("budget.already_top", "Item is already at the top")
    val BUDGET_MOVE_DOWN_FAIL by str("budget.already_bottom", "Item is already at the bottom")
    val BUDGET_MOVE_SAME_PARENT by str("budget.same_parent", "Item is already under this parent")
    val BUDGET_MOVE_CYCLE by str("budget.move_cycle", "Cannot move into its own subtree")
    val BUDGET_MOVE_PROTECTED by str("budget.move_protected", "Root category of an operation type is protected")
    val BUDGET_MOVE_NOT_FOUND by str("budget.not_found", "Item not found")

    fun aboutBody(version: String): String = tplAboutBody.format("version" to version)

    fun lastDbNotFound(path: String): String = tplLastDbNotFound.format("path" to path)

    fun statusOperations(count: Int): String = tplStatusOps.format("count" to count)

    fun cliUnknownOption(option: String): String = tplCliUnknownOption.format("option" to option)

    fun nextcloudStartFailed(reason: String?): String = tplNcStartFailed.format("reason" to reason.orEmpty())

    fun nextcloudPollFailed(reason: String?): String = tplNcPollFailed.format("reason" to reason.orEmpty())

    fun nextcloudListFailed(reason: String?): String = tplNcListFailed.format("reason" to reason.orEmpty())
}
