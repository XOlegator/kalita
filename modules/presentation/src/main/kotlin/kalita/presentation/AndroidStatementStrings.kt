// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl

/** Android statement import, reconciliation, bank mapping, and CSV preview strings. */
object AndroidStatementStrings {
    val STATEMENT_PICK_FILE by str("android.stmt_pick_file", "Choose CSV / OFX / QFX / XLS")
    val STATEMENT_EMPTY by str("android.stmt_empty", "No operations in this statement")
    val STATEMENT_DONE by str("android.stmt_done", "Import finished")
    val STATEMENT_MAPPINGS_UNAVAILABLE by str(
        "android.stmt_mappings_unavailable",
        "Mappings are unavailable",
    )
    val STATEMENT_RATE_TOLERANCE_LABEL by str(
        "android.stmt_rate_tolerance",
        "Rate tolerance, % (0–100)",
    )
    val STATEMENT_AMOUNT_TOLERANCE_LABEL by str(
        "android.stmt_amount_tolerance",
        "Amount tolerance (currency units)",
    )
    val STATEMENT_RECONCILE_BUTTON by str("android.stmt_reconcile", "Reconcile")
    val STATEMENT_CONFLICTS by str("android.stmt_conflicts", "Data changed, please retry import")
    val CSV_READ_BUTTON by str("android.csv_read_button", "Read")
    val STATEMENT_NOT_IN_FILE by str("android.stmt_not_in_file", "Not in statement:")
    val STATEMENT_SKIP_GROUP by str("android.stmt_skip_group", "Skip group")
    val STATEMENT_CLEAR_COUNTERPARTIES by str("android.stmt_clear_counterparties", "Clear counterparties")
    val STATEMENT_CLEAR_ASSIGNMENTS by str("android.stmt_clear_assignments", "Clear assignments")
    val STATEMENT_DUPLICATE_ROW by str(
        "android.stmt_duplicate_row",
        "The same operation was selected for multiple statement rows",
    )
    val BANK_ACCOUNTS_TITLE by str("android.bank_accounts_title", "Bank accounts")
    val BANK_CURRENCIES_TITLE by str("android.bank_currencies_title", "Statement currencies")
    val UNAVAILABLE by str("android.unavailable", "Unavailable")
    val SAVED_MAPPINGS_NONE by str("android.saved_mappings_none", "No saved mappings")

    private val tplAlreadyLinked by tpl(
        "android.stmt_already_linked",
        "Already linked: {linked}; pending: {pending}",
    )
    private val tplLinkSingle by tpl("android.stmt_link_single", "Link #{id}")
    private val tplLinkGroup by tpl("android.stmt_link_group", "Link group {ids}")
    private val tplMove by tpl("android.stmt_move", "Move #{id}")
    private val tplRuleNumber by tpl("android.rule_number", "Rule {index}")
    private val tplRulesInvalid by tpl("android.rules_invalid_list", "Complete rules: {items}")

    fun alreadyLinked(
        linked: Int,
        pending: Int,
    ): String = tplAlreadyLinked.format("linked" to linked, "pending" to pending)

    fun linkSingle(id: Long): String = tplLinkSingle.format("id" to id)

    fun linkGroup(ids: String): String = tplLinkGroup.format("ids" to ids)

    fun moveOperation(id: Long): String = tplMove.format("id" to id)

    fun ruleNumber(index: Int): String = tplRuleNumber.format("index" to index)

    fun rulesInvalid(items: String): String = tplRulesInvalid.format("items" to items)
}
