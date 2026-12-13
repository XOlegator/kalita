// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl
import kalita.presentation.MsgRegistry.tplPlural

/** Localized descriptions written into the local ChangeSet history log. */
object HistoryStrings {
    private val tplHistAddAccount by tpl("history.add_account", "Add account \"{name}\"")
    val HIST_EDIT_ACCOUNT by str("history.edit_account", "Edit account")
    val HIST_DELETE_ACCOUNT by str("history.delete_account", "Delete account")
    val HIST_RESTORE_ACCOUNT by str("history.restore_account", "Restore account")
    private val tplHistAddParty by tpl("history.add_counterparty", "Add counterparty \"{name}\"")
    val HIST_EDIT_PARTY by str("history.edit_counterparty", "Edit counterparty")
    val HIST_DELETE_PARTY by str("history.delete_counterparty", "Delete counterparty")
    val HIST_RESTORE_PARTY by str("history.restore_counterparty", "Restore counterparty")
    private val tplHistAddCategory by tpl("history.add_category", "Add category \"{name}\"")
    val HIST_EDIT_CATEGORY by str("history.edit_category", "Edit category")
    val HIST_DELETE_CATEGORY by str("history.delete_category", "Delete category")
    val HIST_RESTORE_CATEGORY by str("history.restore_category", "Restore category")
    val HIST_MOVE_UP_CATEGORY by str("history.move_up_category", "Move category up")
    val HIST_MOVE_DOWN_CATEGORY by str("history.move_down_category", "Move category down")
    val HIST_MOVE_CATEGORY by str("history.move_category", "Move category")
    private val tplHistAddCurrency by tpl("history.add_currency", "Add currency \"{name}\"")
    val HIST_EDIT_CURRENCY by str("history.edit_currency", "Edit currency")
    val HIST_DELETE_CURRENCY by str("history.delete_currency", "Delete currency")
    val HIST_RESTORE_CURRENCY by str("history.restore_currency", "Restore currency")
    val HIST_ADD_OP by str("history.add_op", "Add operation")
    val HIST_ADD_OP_DUP by str("history.add_op_dup", "Add operation (duplicate control)")
    val HIST_EDIT_OP by str("history.edit_op", "Edit operation")
    val HIST_EDIT_OP_DUP by str("history.edit_op_dup", "Edit operation (duplicate control)")
    private val tplHistDeleteOps by tplPlural(
        "history.delete_ops",
        "Delete {count} operation",
        "Delete {count} operations",
    )
    private val tplHistRestoreOps by tplPlural(
        "history.restore_ops",
        "Restore {count} operation",
        "Restore {count} operations",
    )
    val HIST_ADD_RATE by str("history.add_rate", "Add exchange rate")
    val HIST_EDIT_RATE by str("history.edit_rate", "Edit exchange rate")
    val HIST_DELETE_RATE by str("history.delete_rate", "Delete exchange rate")
    val HIST_LOAD_RATES by str("history.load_rates", "Download exchange rates")
    val HIST_IMPORT_STMT by str("history.import_statement", "Statement import")
    private val tplHistReceipt by tpl("history.receipt", "Receipt: {title} ({count}){note}")
    val HIST_RECEIPT_UNTITLED by str("history.receipt_untitled", "untitled")
    val HIST_DUP_NOTE by str("history.dup_note", " (duplicate control)")

    fun histAddAccount(name: String): String = tplHistAddAccount.format("name" to name)

    fun histAddCounterparty(name: String): String = tplHistAddParty.format("name" to name)

    fun histAddCategory(name: String): String = tplHistAddCategory.format("name" to name)

    fun histAddCurrency(name: String): String = tplHistAddCurrency.format("name" to name)

    fun histDeleteOperations(count: Int): String = tplHistDeleteOps.format(count, "count" to count)

    fun histRestoreOperations(count: Int): String = tplHistRestoreOps.format(count, "count" to count)

    fun histReceipt(
        title: String,
        count: Int,
        withDuplicates: Boolean,
    ): String =
        tplHistReceipt.format(
            "title" to title,
            "count" to count,
            "note" to if (withDuplicates) HIST_DUP_NOTE else "",
        )
}
