// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.tpl

/** Bank statement import and categorization-rule message formatters. */
object ImportStrings {
    private val tplMove by tpl("import.action_move", "Move entry from {date} from account \"{account}\"")
    private val tplPeriod by tpl("import.summary_period", "Period: {period}. ")
    private val tplPosted by tpl("import.summary_posted", "Posted transactions: {count}")
    private val tplLinked by tpl("import.summary_linked", ", already linked earlier: {count}")
    private val tplPending by tpl("import.summary_pending", ", pending (skipped): {count}")
    private val tplRulesIncomplete by tpl(
        "rules.incomplete_rows",
        "Rows {rows} need text and at least a category or counterparty.",
    )
    private val tplRulesRemembered by tpl("rules.remembered", "Rules saved: {count}.")
    private val tplImportApplied by tpl(
        "import.applied_summary",
        "Done. Operations created: {created}, moved to account: {moved}, " +
            "linked to journal: {linked}, ignored: {ignored}.",
    )

    fun importActionMove(
        date: String,
        account: String,
    ): String = tplMove.format("date" to date, "account" to account)

    fun importSummary(
        period: String?,
        posted: Int,
        linked: Int,
        pending: Int,
    ): String =
        buildString {
            if (period != null) append(tplPeriod.format("period" to period))
            append(tplPosted.format("count" to posted))
            if (linked > 0) append(tplLinked.format("count" to linked))
            if (pending > 0) append(tplPending.format("count" to pending))
            append('.')
        }

    fun rulesIncomplete(rows: List<Int>): String = tplRulesIncomplete.format("rows" to rows.joinToString(", "))

    fun rulesRemembered(count: Int): String = tplRulesRemembered.format("count" to count)

    fun importApplied(
        created: Int,
        moved: Int,
        linked: Int,
        ignored: Int,
    ): String =
        tplImportApplied.format(
            "created" to created,
            "moved" to moved,
            "linked" to linked,
            "ignored" to ignored,
        )
}
