// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.core.DuplicateAction
import kalita.core.EnrichField
import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl
import kalita.presentation.MsgRegistry.tplPlural
import java.math.BigDecimal

/** Duplicate detection and resolution message formatters. */
object DuplicateStrings {
    private val tplProgress by tpl("duplicates.progress", "Question {number} of {total}")
    private val amountsMatch by str("duplicates.amounts_match", "amounts match")
    private val tplDiff by tpl("duplicates.diff", "difference {diff}")
    private val actionReplace by str("duplicates.action_replace", "Replace old entries with new ones")
    private val actionKeepOld by str("duplicates.action_keep_old", "Keep journal entries and enrich them")
    private val actionKeepBoth by str("duplicates.action_keep_both", "Save anyway — this is a different purchase")
    private val actionLater by str("duplicates.action_later", "Decide later")
    private val actionDiscard by str("duplicates.action_discard", "Cancel saving")
    private val tplDeleteSuggested by tpl("duplicates.delete_suggested", "Delete less detailed entries (#{ids})")
    private val tplFound by tplPlural(
        "duplicates.found_count",
        "Found {count} similar entry.",
        "Found {count} similar entries.",
    )

    fun duplicatesProgress(
        number: Int,
        total: Int,
    ): String = tplProgress.format("number" to number, "total" to total)

    fun duplicateDiff(difference: BigDecimal): String =
        if (difference.signum() == 0) amountsMatch else tplDiff.format("diff" to Formatter.amount(difference))

    fun duplicateActionLabel(action: DuplicateAction): String =
        when (action) {
            DuplicateAction.REPLACE -> actionReplace
            DuplicateAction.KEEP_OLD -> actionKeepOld
            DuplicateAction.KEEP_BOTH -> actionKeepBoth
            DuplicateAction.LATER -> actionLater
            DuplicateAction.DISCARD -> actionDiscard
        }

    fun enrichFieldLabel(field: EnrichField): String =
        when (field) {
            EnrichField.ACCOUNT_FROM -> Strings.ACCOUNT_FROM
            EnrichField.ACCOUNT_TO -> Strings.ACCOUNT_TO
            EnrichField.COUNTERPARTY -> Strings.COUNTERPARTY
            EnrichField.BUDGET_ITEM -> Strings.BUDGET_ITEM
            EnrichField.COMMENT -> Strings.COMMENT
        }

    fun duplicatesDeleteSuggested(ids: List<Long>): String = tplDeleteSuggested.format("ids" to ids.joinToString())

    fun duplicatesFound(count: Int): String = tplFound.format(count, "count" to count)
}
