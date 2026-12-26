// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.core.BudgetItem
import kalita.core.JournalColumn
import kalita.core.OperationKind
import kalita.core.OperationType
import kalita.core.ValidationError
import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl
import kalita.presentation.MsgRegistry.tplPlural

/**
 * UI string resources (dev_plan.md §9.8, §9.12).
 * Source strings are in English and resolved dynamically through [kalita.i18n.I18n].
 */
object Strings {
    private val colDate by str("column.date", "Date")
    private val colAccountFrom by str("column.account_from", "From account")
    private val colAmount by str("column.amount", "Amount")
    private val colConvertedAmount by str("column.converted_amount", "Converted amount")
    private val colOperationType by str("column.operation_type", "Type")
    private val colBudgetItem by str("column.budget_item", "Category")
    private val colCurrency by str("column.currency", "Currency")
    private val colCounterparty by str("column.counterparty", "Counterparty")
    private val colComment by str("column.comment", "Comment")
    private val colAccountTo by str("column.account_to", "To account")
    private val colRate by str("column.rate", "Rate")

    private val errMissingDate by str("validation.missing_date", "Enter a date")
    private val errMissingAmount by str("validation.missing_amount", "Enter an amount")
    private val errNonPositiveAmount by str("validation.non_positive_amount", "Amount must be greater than zero")
    private val errMissingCurrency by str("validation.missing_currency", "Select a currency")
    private val errMissingBudgetItem by str("validation.missing_budget_item", "Select a category")
    private val errMissingOpType by str("validation.missing_operation_type", "Select an operation type")
    private val errMissingAccFrom by str("validation.missing_account_from", "Select a source account")
    private val errMissingAccTo by str("validation.missing_account_to", "Select a destination account")
    private val errDisallowedAccFrom by str(
        "validation.disallowed_account_from",
        "Source account is only used in expenses and transfers",
    )
    private val errDisallowedAccTo by str(
        "validation.disallowed_account_to",
        "Destination account is only used in transfers",
    )
    private val errOutsideSubtree by str(
        "validation.budget_item_outside_subtree",
        "Category does not belong to this operation type",
    )

    private val tplAccountClosed = tpl("account.closed_mark", "closed {date}")
    private val tplConfirmDeleteRefs =
        tplPlural(
            "dialog.confirm_delete_with_refs",
            """"{name}" is used in {count} operation.${'\n'}Delete anyway?""",
            """"{name}" is used in {count} operations.${'\n'}Delete anyway?""",
        )
    private val tplConfirmDelete = tpl("dialog.confirm_delete", "Delete \"{name}\"?")
    private val tplConfirmDeleteRate = tpl("dialog.confirm_delete_rate", "Delete rate {currency} on {date}?")
    private val tplDuplicateWarning = tpl("dialog.duplicate_warning", "Item \"{name}\" already exists.")
    private val tplConfirmDeleteOps =
        tplPlural(
            "journal.confirm_delete_operations",
            "Delete the selected operation?",
            "Delete {count} selected operations?",
        )

    fun columnName(column: JournalColumn): String =
        when (column) {
            JournalColumn.Date -> colDate
            JournalColumn.AccountFrom -> colAccountFrom
            JournalColumn.Amount -> colAmount
            JournalColumn.ConvertedAmount -> colConvertedAmount
            JournalColumn.OperationType -> colOperationType
            JournalColumn.BudgetItem -> colBudgetItem
            JournalColumn.Currency -> colCurrency
            JournalColumn.Counterparty -> colCounterparty
            JournalColumn.Comment -> colComment
            JournalColumn.AccountTo -> colAccountTo
            JournalColumn.Rate -> colRate
        }

    fun validationError(error: ValidationError): String =
        when (error) {
            ValidationError.MissingDate -> errMissingDate
            ValidationError.MissingAmount -> errMissingAmount
            ValidationError.NonPositiveAmount -> errNonPositiveAmount
            ValidationError.MissingCurrency -> errMissingCurrency
            ValidationError.MissingBudgetItem -> errMissingBudgetItem
            ValidationError.MissingOperationType -> errMissingOpType
            ValidationError.MissingAccountFrom -> errMissingAccFrom
            ValidationError.MissingAccountTo -> errMissingAccTo
            ValidationError.DisallowedAccountFrom -> errDisallowedAccFrom
            ValidationError.DisallowedAccountTo -> errDisallowedAccTo
            ValidationError.BudgetItemOutsideTypeSubtree -> errOutsideSubtree
        }

    val JOURNAL_TITLE by str("journal.title", "Operations journal")
    val SALDO_TITLE by str("saldo.title", "Balances")
    val FILTER_TITLE by str("filter.title", "Filter")
    val OPERATION_TITLE by str("operation.title", "Operation")

    val RECEIVED by str("saldo.received", "Received")
    val SPENT by str("saldo.spent", "Spent")
    val BALANCE by str("saldo.balance", "Balance")
    val TOTAL by str("saldo.total", "TOTAL")

    val SAVE by str("common.save", "Save")
    val CANCEL by str("common.cancel", "Cancel")
    val CALCULATOR by str("common.calculator", "Calculator")
    val CALCULATOR_OK by str("common.calculator_ok", "Ok")
    val DELETE by str("common.delete", "Delete")
    val NEW_OPERATION by str("operation.new", "New operation")

    val ACCOUNTS_TITLE by str("dict.accounts", "Accounts")
    val COUNTERPARTIES_TITLE by str("dict.counterparties", "Counterparties")
    val CURRENCIES_TITLE by str("dict.currencies", "Currencies")
    val BUDGET_ITEMS_TITLE by str("dict.budget_items", "Categories")
    val RATES_TITLE by str("dict.rates", "Exchange rates")
    val INFORMATION_TITLE by str("info.title", "Information")

    val ADD by str("common.add", "Add")
    val ADD_SUBLEVEL by str("dict.add_sublevel", "Subcategory")
    val EDIT by str("common.edit", "Edit")
    val RESTORE by str("common.restore", "Restore")
    val SEARCH by str("common.search", "Search…")
    val SHOW_DELETED by str("common.show_deleted", "Show deleted")
    val MOVE_UP by str("dict.move_up", "Move up")
    val MOVE_DOWN by str("dict.move_down", "Move down")
    val RECEIPT_CATEGORIES by str("receipt.rules_menu", "Receipt rules & dictionary…")
    val RECEIPT_CATEGORIZATION_TITLE by str("receipt.rules_title", "Receipt rules & dictionary")
    val RECEIPT_RULES by str("receipt.rules_tab", "Rules")
    val RECEIPT_DICTIONARY by str("receipt.dictionary_tab", "My dictionary")
    val RECEIPT_BUILTIN by str("receipt.builtin_tab", "Built-in dictionary")
    val RECEIPT_RULE_MERCHANT by str("receipt.rule_merchant", "Merchant (exact)")
    val RECEIPT_CONTAINS by str("receipt.rule_contains", "Text contains")
    val RECEIPT_PHRASE by str("receipt.phrase", "Phrase")
    val RECEIPT_MEANING by str("receipt.meaning", "Meaning")
    val RECEIPT_DEFAULT by str("receipt.default", "Default")
    val RECEIPT_ENABLED by str("common.enabled", "Enabled")
    val RECEIPT_RESET by str("common.reset_default", "Reset to default")
    val RECEIPT_HINT by str(
        "receipt.rules_hint",
        "Rules are evaluated top to bottom. Specify a merchant and/or text and an expense category.",
    )
    val RECEIPT_DICTIONARY_HINT by str(
        "receipt.dictionary_hint",
        "Custom phrases are matched against receipt item text; they do not modify the built-in dictionary.",
    )
    val RECEIPT_BUILTIN_HINT by str(
        "receipt.builtin_hint",
        "Built-in Serbian terms can be reassigned to an expense category, disabled, or restored to defaults.",
    )
    val RECEIPT_INVALID by str(
        "receipt.rules_invalid",
        "Check rows: fill in conditions and select an active expense category; text must contain letters or digits.",
    )
    val RECEIPT_BUILTIN_INVALID by str(
        "receipt.builtin_invalid",
        "Provide a non-empty meaning for enabled built-in entries.",
    )
    val RECEIPT_NO_DATABASE by str("common.open_database_first", "Open a database first.")
    val RECEIPT_ERROR by str("receipt.settings_error", "Failed to read or save receipt settings:")
    val RECEIPT_PARTIAL_SAVE by str(
        "receipt.partial_save",
        "Some changes may have been saved; retry saving or reopen settings.",
    )

    val CUT by str("common.cut", "Cut")
    val PASTE by str("common.paste", "Paste")
    val PASTE_TO_ROOT by str("dict.paste_to_root", "Paste to root")
    val REFRESH by str("common.refresh", "Refresh")

    val NAME by str("common.name", "Name")
    val ACCOUNT_CLOSED_ON by str("account.closed_on", "Closing date")
    val ACCOUNT_CLOSED_CHECK by str("account.closed_check", "Limit active period (closed from date):")
    val ACCOUNT_CLOSED_HINT by str(
        "account.closed_hint",
        "After this date, the account is hidden from Balances if the selected period is entirely later. " +
            "Stored locally in Kalita settings, not in Data.mdb.",
    )

    fun accountClosedMark(dateText: String): String = tplAccountClosed.format("date" to dateText)

    val CB_ID by str("currency.cb_code", "CB / ISO code")
    val DATE by str("common.date", "Date")
    val RATE by str("common.rate", "Rate")
    val CURRENCY by str("common.currency", "Currency")
    val ALL_CURRENCIES by str("rates.all_currencies", "All currencies")
    val FROM_DATE by str("common.from_date", "From")
    val TO_DATE by str("common.to_date", "To")

    val CONFIRM_DELETE_TITLE by str("dialog.confirm_delete_title", "Confirm deletion")

    fun confirmDeleteWithRefs(
        name: String,
        count: Int,
    ): String = tplConfirmDeleteRefs.format(count, "name" to name, "count" to count)

    fun confirmDelete(name: String): String = tplConfirmDelete.format("name" to name)

    fun confirmDeleteRate(
        currency: String,
        date: String,
    ): String = tplConfirmDeleteRate.format("currency" to currency, "date" to date)

    val NAME_REQUIRED by str("validation.name_required", "Name is required")

    fun duplicateWarning(name: String): String = tplDuplicateWarning.format("name" to name)

    val RATE_REQUIRED by str("validation.rate_required", "Enter an exchange rate")
    val DATE_REQUIRED by str("validation.date_required", "Enter a date")
    val CURRENCY_REQUIRED by str("validation.currency_required", "Select a currency")
    val RATE_POSITIVE by str("validation.rate_positive", "Exchange rate must be greater than zero")

    val JOURNAL_MENU by str("journal.menu", "Income / Expenses")
    val REDUCTION_CURRENCY by str("journal.reduction_currency", "Reporting currency")
    val COPY by str("common.copy", "Copy")
    val SAVE_AND_CLOSE by str("operation.save_and_close", "Save and close")
    val ROW_COUNT_PREFIX by str("journal.row_count_prefix", "Rows: ")
    val SELECTED_SUM_PREFIX by str("journal.selected_sum_prefix", "Selected: ")
    val EDIT_OPERATION by str("operation.edit", "Edit operation")
    val COPY_OPERATION by str("operation.copy", "Copy operation")

    val AMOUNT by str("common.amount", "Amount")
    val OPERATION_TYPE by str("operation.type", "Operation type")
    val OPERATION_TYPE_AUTO_HINT by str(
        "operation.type_auto_hint",
        "Type is filled automatically from the selected category",
    )
    val BUDGET_ITEM by str("common.category", "Category")
    val BUDGET_ITEM_CLEAR by str("operation.no_category", "No category")
    val COUNTERPARTY by str("common.counterparty", "Counterparty")
    val ACCOUNT_FROM by str("common.account_from", "From account")
    val ACCOUNT_TO by str("common.account_to", "To account")
    val COMMENT by str("common.comment", "Comment")

    fun confirmDeleteOperations(count: Int): String = tplConfirmDeleteOps.format(count, "count" to count)

    val HISTORY_TITLE by str("history.title", "Change history")
    val HISTORY_TIME by str("history.time", "Time")
    val HISTORY_DESCRIPTION by str("history.description", "Description")
    val HISTORY_DEVICE by str("history.source", "Source")
    val HISTORY_EMPTY by str("history.empty", "Change history is empty")

    val AGG_SUM by str("agg.sum", "Sum")
    val AGG_MIN by str("agg.min", "Min")
    val AGG_MAX by str("agg.max", "Max")
    val AGG_AVG by str("agg.avg", "Avg")
    val AGG_COUNT by str("agg.count", "Count")

    val ACCOUNT by str("common.account", "Account")
    val QUICK_FILTER_TITLE by str("filter.quick_title", "Quick filter")
    val FLAG_EMPTY by str("filter.empty", "Empty")
    val FLAG_INVERTED by str("filter.inverted", "Invert")
    val SHOW_SUBLEVELS by str("filter.show_sublevels", "Include subcategories")
    val APPLY by str("common.apply", "Apply")
    val CLEAR_FILTER by str("filter.clear", "Clear")
    val SAVE_FILTER by str("filter.save_menu", "Save filter…")
    val LOAD_FILTER by str("filter.load_menu", "Load filter…")
    val FAVORITES by str("filter.favorites", "Favorites")
    val TO_QUICK_FILTER by str("filter.to_quick", "To quick filter")
    val ADD_INTERVAL by str("filter.add_interval", "Add interval…")
    val SAVE_FILTER_PROMPT by str("filter.save_prompt", "Filter name:")
    val LOAD_FILTER_TITLE by str("filter.load_title", "Load filter")
    val NO_SAVED_FILTERS by str("filter.none_saved", "No saved filters")
    val SUBSTRING_FILTER_PLACEHOLDER by str("filter.substring_placeholder", "Filter by text…")
    val FIND by str("common.find", "Find")
    val FIND_NEXT by str("common.find_next", "Find next")
    val FIND_PROMPT by str("common.find_prompt", "Text to find:")
    val FIND_NOT_FOUND by str("common.find_not_found", "No matches found")

    val DATE_MODE_TODAY by str("date.today", "Today")
    val DATE_MODE_WEEK by str("date.week", "This week")
    val DATE_MODE_MONTH by str("date.month", "This month")
    val DATE_MODE_QUARTER by str("date.quarter", "This quarter")
    val DATE_MODE_YEAR by str("date.year", "This year")
    val DATE_MODE_ALL by str("date.all", "All")
    val DATE_MODE_INTERVAL by str("date.interval", "Range")
    val DATE_MODE_MULTI_INTERVAL by str("date.multi_interval", "Multiple ranges")
    val DATE_QUARTER by str("date.label_quarter", "Quarter:")
    val DATE_MONTH by str("date.label_month", "Month:")
    val DATE_DAY by str("date.label_day", "Day:")
    val DATE_INTERVAL by str("date.label_interval", "Range:")
    val DATE_CURRENT by str("date.current", "Current")
    val DATE_MULTI_INTERVALS by str("date.multi_intervals", "Date ranges")
    val DATE_ANCHOR_TODAY by str("date.anchor_today", "Today")
    val DATE_ANCHOR_YEAR_START by str("date.anchor_year_start", "Start of year")
    val DATE_ANCHOR_QUARTER_START by str("date.anchor_quarter_start", "Start of quarter")
    val DATE_ANCHOR_MONTH_START by str("date.anchor_month_start", "Start of month")
    val DATE_ANCHOR_WEEK_START by str("date.anchor_week_start", "Start of week")
    val QUICK_FILTER_SHOW_IN_JOURNAL by str("filter.quick_show_in_journal", "Show on Income / Expenses bar")
    val QUICK_FILTER_PICK_ICON by str("filter.quick_pick_icon", "Choose icon")
    val QUICK_FILTER_REMOVE by str("filter.quick_remove", "Remove from quick filter")
    val FILTER_TOGGLE_FAVORITE by str("filter.toggle_favorite", "Toggle favorite")
    val FILTER_TOGGLE_QUICK by str("filter.toggle_quick", "Toggle quick filter")
    val FILTER_DELETE_TOOLTIP by str("filter.delete_tooltip", "Delete saved filter")

    val PANEL_VISIBILITY by str("view.panel_visibility_menu", "Panel visibility…")
    val PANEL_VISIBILITY_TITLE by str("view.panel_visibility_title", "Panel visibility")
    val FILTER_PANEL_VISIBLE by str("view.show_filter_panel", "Show filter panel")
    val INFORMATION_PANEL_VISIBLE by str("view.show_info_panel", "Show information panel")
    val COLUMN_VISIBILITY by str("view.column_visibility_menu", "Column visibility…")
    val COLUMN_VISIBILITY_TITLE by str("view.column_visibility_title", "Column visibility")
    val HIDE_COLUMN by str("view.hide_column", "Hide column")
    val PIN_COLUMN by str("view.pin_column", "Pin column")
    val UNPIN_COLUMN by str("view.unpin_column", "Unpin column")
    val SHOW_ALL_COLUMNS by str("view.show_all_columns", "Show all columns")
    val VIEW by str("view.menu_label", "View")
    val TOOLBARS_SECTION by str("view.toolbars_section", "Toolbars:")
    val TOOLBAR_OPS by str("view.toolbar_ops", "Operations")
    val TOOLBAR_CURRENCY by str("view.toolbar_currency", "Reporting currency")
    val TOOLBAR_SEARCH by str("view.toolbar_search", "Search")
    val TOOLBAR_QUICK_FILTERS by str("view.toolbar_quick_filters", "Quick filters")
    val TOOLBAR_VIEW_LOCKED by str("view.toolbar_view_locked", "View (reorder only)")
    val SAVE_VIEW by str("view.save_menu", "Save view…")
    val LOAD_VIEW by str("view.load_menu", "Load view…")
    val SAVE_VIEW_PROMPT by str("view.save_prompt", "View name:")
    val LOAD_VIEW_TITLE by str("view.load_title", "Load view")
    val NO_SAVED_VIEWS by str("view.none_saved", "No saved views")

    val AGENTS_MENU by str("menu.agents", "&Agents")
    val AGENT_CONNECTIONS by str("agents.connections_menu", "Connections…")
    val AGENT_CONNECTIONS_TITLE by str("agents.connections_title", "Agent connections")
    val NO_AGENT_CONNECTIONS by str("agents.no_connections", "No connections")
    val INBOX_MENU_ITEM by str("inbox.menu_item", "Pending drafts…")
    val INBOX_OPEN_AS_OPERATION by str("inbox.open_as_operation", "Open as operation…")
    val INBOX_OPEN_AS_RECEIPT by str("inbox.open_as_receipt", "Review in receipt window…")
    val INBOX_EXPAND_ALL by str("inbox.expand_all", "Expand all")
    val INBOX_COLLAPSE_ALL by str("inbox.collapse_all", "Collapse all")
    val INBOX_RECONCILE_STATEMENTS by str("inbox.reconcile_statements", "Reconcile statement…")

    val RECEIPT_TITLE by str("receipt.review_title", "Receipt review")
    val RECEIPT_MERCHANT by str("receipt.merchant", "Merchant")
    val RECEIPT_DATE by str("receipt.date", "Date")
    val RECEIPT_ACCOUNT by str("receipt.account", "Paid from account")
    val RECEIPT_CURRENCY by str("receipt.currency", "Currency")
    val RECEIPT_MERGE by str("receipt.merge_by_item", "Merge lines with the same category into one operation")
    val RECEIPT_COL_TEXT by str("receipt.col_item", "Item")
    val RECEIPT_COL_AMOUNT by str("receipt.col_amount", "Amount")
    val RECEIPT_COL_ITEM by str("receipt.col_category", "Category")
    val RECEIPT_COL_AGENT by str("receipt.col_agent", "Suggested by agent")
    val RECEIPT_ADD_LINE by str("receipt.add_line", "Add line")
    val RECEIPT_REMOVE_LINE by str("receipt.remove_line", "Remove line")
    val RECEIPT_SHOW_IMAGE by str("receipt.show_image", "Show image…")
    val RECEIPT_SAVE by str("receipt.save_to_db", "Save to database")
    val RECEIPT_REJECT by str("receipt.reject", "Reject")
    val RECEIPT_LATER by str("receipt.later", "Later")
    val RECEIPT_REJECT_REASON_TITLE by str("receipt.reject_title", "Reject receipt")
    val RECEIPT_REJECT_REASON by str("receipt.reject_reason", "Reason (visible to agent; optional):")
    val RECEIPT_AGENT_ADDED by str("receipt.agent_added_by_user", "— added by you —")
    val RECEIPT_NO_ITEM by str("receipt.no_category", "— choose category —")
    val AGENT_CONNECTION_NAME by str("agents.connection_name", "Name")
    val AGENT_CONNECTION_MODE by str("agents.connection_mode", "Mode")
    val AGENT_CONNECTION_MAX_OPERATION by str("agents.max_per_operation", "Max per operation")
    val AGENT_CONNECTION_MAX_DAILY by str("agents.max_per_day", "Max per day")
    val AGENT_MODE_READ_ONLY by str("agents.mode_read_only", "Read-only")
    val AGENT_MODE_DRAFT by str("agents.mode_draft", "Draft (confirm in app)")
    val AGENT_MODE_WRITE by str("agents.mode_write", "Direct write")
    val EDIT_AGENT_CONNECTION_TITLE by str("agents.edit_connection_title", "Agent connection")
    val AGENT_CONNECTION_NAME_REQUIRED by str("agents.connection_name_required", "Enter connection name")

    val PLUGINS_MENU by str("menu.plugins", "&Plugins")
    val MANAGE_PLUGINS by str("plugins.manage_menu", "Manage plugins…")
    val PLUGINS_TITLE by str("plugins.title", "Plugins")
    val PLUGIN_SETTINGS by str("plugins.settings_menu", "Settings…")
    val PLUGIN_ENABLED by str("plugins.col_enabled", "Enabled")
    val PLUGIN_VERSION by str("plugins.col_version", "Version")
    val PLUGIN_STATE by str("plugins.col_state", "State")
    val PLUGIN_STATE_ACTIVE by str("plugins.state_active", "active")
    val PLUGIN_STATE_DISABLED by str("plugins.state_disabled", "disabled")
    val PLUGIN_EXTERNAL by str("plugins.external_jar", "external jar")
    val PLUGIN_NO_SETTINGS by str("plugins.no_settings", "This plugin has no settings")
    val PLUGIN_SECRET_STORED by str("plugins.secret_stored", "saved — enter to replace")
    val PLUGIN_NONE by str("plugins.none_found", "No plugins found")
    val BROWSE by str("common.browse", "Browse…")

    val RATES_FROM_INTERNET by str("rates.load_menu", "Download rates…")
    val RATE_LOAD_TITLE by str("rates.load_title", "Download exchange rates")
    val RATE_LOAD_BUTTON by str("rates.load_button", "Download")
    val CLOSE by str("common.close", "Close")
    val CURRENCY_CODE by str("currency.code", "Code (ISO or CB)")
    val BASE_CURRENCY_SET by str("currency.make_base", "Set as base")
    val BASE_CURRENCY_AUTO by str("currency.base_auto", "Base — automatic")
    val BASE_CURRENCY_MARK by str("currency.base_mark", "base")
    val BASE_CURRENCY_MARK_AUTO by str("currency.base_mark_auto", "base, detected automatically")
    val BASE_CURRENCY_NONE by str(
        "currency.base_none",
        "No base currency detected — select a currency and click \"Set as base\". " +
            "Amounts cannot be converted without it.",
    )
    val BASE_CURRENCY_HINT by str(
        "currency.base_hint",
        "The base currency is the one other exchange rates are quoted in. " +
            "This choice is saved in Kalita settings, not in the database file.",
    )
    val RATES_LOAD_PERIOD by str("rates.period", "Period")
    val RATES_PERIOD_TODAY by str("rates.period_today", "Today")
    val RATES_PERIOD_WEEK by str("rates.period_week", "Last 7 days")
    val RATES_PERIOD_MONTH by str("rates.period_month", "Last 30 days")
    val RATES_PERIOD_CUSTOM by str("rates.period_custom", "Custom period")
    val RATES_EMPTY by str("rates.empty", "No exchange rates yet")
    val ALL by str("common.all", "All")

    val CURRENCY_RATE_TODAY by str("currency.rate_today", "Rate for today")
    val CURRENCY_RATE_FROM_INTERNET by str("currency.rate_from_internet", "From Internet")
    val CURRENCY_RATE_HINT by str(
        "currency.rate_hint",
        "How many units of the base currency one unit of this currency costs. " +
            "Without a rate, amounts in this currency are not converted.",
    )
    val CURRENCY_RATE_INVALID by str("currency.rate_invalid", "Rate must be a number greater than zero")
    val CURRENCY_NO_RATE_QUESTION by str(
        "currency.no_rate_question",
        "No rate specified — amounts in this currency will not be converted until a rate is added.\n\n" +
            "Add currency without a rate?",
    )

    val RATE_LOAD_NO_SOURCE by str("rates.no_source", "No enabled rate-source plugin (see Plugins menu).")
    val RATE_LOAD_NOTHING_NEW by str("rates.nothing_new", "No new rates")
    val RATE_LOAD_UNMATCHED by str("rates.unmatched", "Not found in source (check currency code in Currencies)")

    val IMPORT_STATEMENT by str("import.statement_menu", "Import statement…")
    val BANK_MAPPINGS by str("import.mappings_menu", "Account & currency mapping…")
    val BANK_MAPPINGS_TITLE by str("import.mappings_title", "Bank & Kalita mapping")
    val BANK_MAPPING_ACCOUNTS by str("import.mapping_accounts", "Bank client / account → Kalita account")
    val BANK_MAPPING_CURRENCIES by str("import.mapping_currencies", "Statement currency → Kalita currency")
    val BANK_MAPPING_REQUIRED by str(
        "import.mapping_required",
        "All statement accounts and currencies must be mapped before import",
    )
    val NO_MAPPINGS by str("import.no_mappings", "No mappings yet — they will appear on your first import")
    val IMPORT_TITLE by str("import.title", "Statement import")
    val IMPORT_OPEN_TITLE by str("import.open_title", "Choose statement file")
    val IMPORT_EXACT by str("import.exact_matches", "Exact matches")
    val IMPORT_SUMS by str("import.sum_matches", "Sum matches")
    val IMPORT_NEW by str("import.new_entries", "New")
    val IMPORT_NOT_IN_BANK by str("import.not_in_bank", "Not in bank")
    val IMPORT_BANK_DATE by str("import.bank_date", "Bank date")
    val IMPORT_DESCRIPTION by str("import.description", "Description")
    val IMPORT_JOURNAL_ROW by str("import.journal_row", "Journal entry")
    val IMPORT_JOURNAL_ROWS by str("import.journal_rows", "Journal entries")
    val IMPORT_ACTION by str("import.action", "Action")
    val IMPORT_ACTION_CREATE by str("import.action_create", "Create")
    val IMPORT_ACTION_SKIP by str("import.action_skip", "Skip")
    val IMPORT_ACTION_IGNORE by str("import.action_ignore", "Ignore forever")
    val IMPORT_SIMILAR by str("import.similar_elsewhere", "Similar entry on another account")
    val IMPORT_NOTHING by str("import.nothing_new", "No new posted transactions in this statement")
    val IMPORT_NOT_IN_BANK_HINT by str(
        "import.not_in_bank_hint",
        "Journal entries for this account during the statement period not shown by the bank: " +
            "cash, entry errors, wrong account.",
    )

    val IMPORT_REMEMBER_RULE by str("import.remember_rule", "Remember")
    val IMPORT_REMEMBER_RULE_HINT by str(
        "import.remember_rule_hint",
        "Save the selected category and counterparty as a rule for this merchant — " +
            "future statements will fill them automatically",
    )
    val IMPORT_AMOUNT_TOLERANCE by str("import.amount_tolerance", "Amount tolerance (currency units):")

    val RULES_MENU by str("rules.menu", "Categorization rules…")
    val RULES_TITLE by str("rules.title", "Categorization rules")
    val RULES_HINT by str(
        "rules.hint",
        "New statement operations match the first applicable rule top-to-bottom, then fall back to journal history.",
    )
    val RULE_FIELD by str("rules.col_field", "Field")
    val RULE_MATCH by str("rules.col_match", "Condition")
    val RULE_PATTERN by str("rules.col_pattern", "Text")
    val RULE_FIELD_MERCHANT by str("rules.field_merchant", "Merchant")
    val RULE_FIELD_DESCRIPTION by str("rules.field_description", "Description")
    val RULE_FIELD_MCC by str("rules.field_mcc", "MCC")
    val RULE_MATCH_CONTAINS by str("rules.match_contains", "contains")
    val RULE_MATCH_STARTS by str("rules.match_starts", "starts with")
    val RULE_MATCH_EQUALS by str("rules.match_equals", "equals")

    val DUPLICATES_TITLE by str("duplicates.title", "Duplicate control")
    val DUPLICATES_SETTINGS_MENU by str("duplicates.settings_menu", "Duplicate control…")
    val DUPLICATES_SCAN_MENU by str("duplicates.scan_menu", "Check duplicates for period…")
    val DUPLICATES_MODE by str("duplicates.mode", "Check mode")
    val DUPLICATES_MODE_ON_SAVE by str("duplicates.mode_on_save", "Check on every save")
    val DUPLICATES_MODE_MANUAL by str("duplicates.mode_manual", "Only on \"Check duplicates\" button")
    val DUPLICATES_TOLERANCE by str("duplicates.tolerance", "Amount tolerance (currency units)")
    val DUPLICATES_DAYS by str("duplicates.days_window", "Date window, days")
    val DUPLICATES_SAVE by str("duplicates.save_settings", "Save settings")
    val DUPLICATES_PERIOD by str("duplicates.period", "Period")
    val DUPLICATES_SCAN by str("duplicates.scan", "Check")
    val DUPLICATES_CHECK_BUTTON by str("duplicates.check_button", "Check duplicates")
    val DUPLICATES_NONE by str("duplicates.none_found", "No similar operations found in the journal.")
    val DUPLICATES_PREFIX by str("duplicates.prefix", "Possible duplicates in the journal (not proof):")
    val DUPLICATES_RECEIPT_HEADER by str(
        "duplicates.receipt_header",
        "Possible duplicates in the journal — whole-receipt check (not per line):",
    )
    val DUPLICATES_REPEAT_LABEL by str("duplicates.repeat_label", "Repeat:")
    val DUPLICATES_EXPAND_LABEL by str("duplicates.expand_label", "Expansion:")
    val DUPLICATES_MATCHES by str("duplicates.matches", "Similar journal entries")
    val DUPLICATES_ALTERNATIVE by str("duplicates.alternative", "…or:")
    val DUPLICATES_TRUNCATED by str(
        "duplicates.truncated",
        "Search was capped — some similar rows might have been omitted.",
    )
    val DUPLICATES_KEEP by str("duplicates.keep", "Keep")
    val DUPLICATES_LESS_DETAIL by str("duplicates.less_detailed", "less detailed entry")
    val DUPLICATES_ENRICH by str("duplicates.enrich_prompt", "Fill in when choosing \"Keep and enrich\":")
    val DUPLICATES_PERIOD_REVERSED by str("duplicates.period_reversed", "End date is earlier than start date.")
    val DUPLICATES_ACCOUNTS_DIFFER by str("duplicates.accounts_differ", "accounts differ")
    val DUPLICATES_ALL_REVIEWED by str("duplicates.all_reviewed", "All similar entries have been reviewed.")

    val INBOX_TITLE by str("inbox.title", "Pending drafts")
    val EDIT_INBOX_DRAFT by str("inbox.edit_draft", "Edit draft")
    val INBOX_POSSIBLE_DUPLICATES by str("inbox.possible_duplicates", "Similar entries")
    val INBOX_DRAFT by str("inbox.agent_draft", "Agent draft")
    val INBOX_WHOLE_RECEIPT by str("inbox.whole_receipt", "Whole receipt")
    val DUPLICATES_QUESTION by str("duplicates.question", "What should be done with the new operations?")

    val OP_KIND_INCOME by str("operation_kind.income", "Income")
    val OP_KIND_EXPENSE by str("operation_kind.expense", "Expense")
    val OP_KIND_TRANSFER by str("operation_kind.transfer", "Transfer")

    /** Localized display name for [type], replacing fixed X-Cash labels on standard kinds. */
    fun operationTypeName(type: OperationType?): String =
        when (type?.kind) {
            OperationKind.Income -> OP_KIND_INCOME
            OperationKind.Expense -> OP_KIND_EXPENSE
            OperationKind.Transfer -> OP_KIND_TRANSFER
            null -> type?.name.orEmpty()
        }

    /** Localized name for [item], translating unmodified system root categories. */
    fun budgetItemName(
        operationTypes: List<OperationType>,
        item: BudgetItem?,
    ): String {
        val linkedType =
            item?.takeIf { it.parentId == null }?.let { root ->
                operationTypes.firstOrNull { it.budgetRootId == root.id && it.kind != null }
            }
        val shouldLocalize =
            linkedType != null &&
                (item.name.isNullOrBlank() || item.name == linkedType.name)
        return if (shouldLocalize) operationTypeName(linkedType) else item?.name.orEmpty()
    }
}
