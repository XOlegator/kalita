// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.core.DuplicatePlan
import kalita.core.OperationDraft
import kalita.presentation.HistoryStrings
import kalita.storage.api.ChangeSetBuilder
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table

/**
 * Adds a new operation from [draft]; [plan] is the duplicate control's answer
 * ([kalita.core.DuplicateSession.plan]) — the draft is skipped when the person chose «оставить
 * старую», and the plan's row deletions and enrichment go into the same change set. Same
 * [ChangeSetBuilder]/audit path as the desktop app, device tag `"android"` instead of
 * `"desktop"` — so `history.jsonl`/`Editor` tell the two apart (dev_plan.md §10.6).
 */
fun AndroidAppController.addOperation(
    draft: OperationDraft,
    plan: DuplicatePlan = DuplicatePlan(inserts = setOf(0)),
): SubmitResult =
    submitChange(
        if (plan.updates.isEmpty() && plan.softDeletes.isEmpty()) {
            HistoryStrings.HIST_ADD_OP
        } else {
            HistoryStrings.HIST_ADD_OP_DUP
        },
    ) { builder ->
        if (0 in plan.inserts || plan.isEmpty) {
            builder.insert(Table.Operations, builder.nextTempKey(), draftToColumns(draft))
        }
        applyDuplicatePlan(builder, plan)
    }

/** FR-A4: overwrites an existing operation's fields in place — [id] stays the same row. */
fun AndroidAppController.updateOperation(
    id: Long,
    draft: OperationDraft,
    plan: DuplicatePlan = DuplicatePlan(),
): SubmitResult =
    submitChange(
        if (plan.updates.isEmpty() && plan.softDeletes.isEmpty()) {
            HistoryStrings.HIST_EDIT_OP
        } else {
            HistoryStrings.HIST_EDIT_OP_DUP
        },
    ) { builder ->
        builder.update(Table.Operations, id, draftToColumns(draft))
        applyDuplicatePlan(builder, plan)
    }

/** FR-A4: soft-deletes — [ChangeSetBuilder.softDelete], not a hard delete,
 * same as the desktop app and reversible via [restoreOperations]. */
fun AndroidAppController.softDeleteOperations(ids: List<Long>): SubmitResult =
    submitChange(HistoryStrings.histDeleteOperations(ids.size)) { builder ->
        for (id in ids) builder.softDelete(Table.Operations, id)
    }

/** FR-A4: undoes [softDeleteOperations]. */
fun AndroidAppController.restoreOperations(ids: List<Long>): SubmitResult =
    submitChange(HistoryStrings.histRestoreOperations(ids.size)) { builder ->
        for (id in ids) builder.restore(Table.Operations, id)
    }

internal fun applyDuplicatePlan(
    builder: ChangeSetBuilder,
    plan: DuplicatePlan,
) {
    for (row in plan.softDeletes) builder.softDelete(Table.Operations, row)
    for ((row, fields) in plan.updates) builder.update(Table.Operations, row, fields.mapKeys { it.key.column })
}

private fun draftToColumns(draft: OperationDraft): Map<String, Any?> =
    mapOf(
        "Date" to draft.date?.atStartOfDay(),
        "Summa" to draft.amount,
        "Currency_ID" to draft.currencyId,
        "GroupBudget_ID" to draft.budgetItemId,
        "TypeOper_ID" to draft.typeId,
        "Comment" to draft.comment,
        "People_ID" to draft.counterpartyId,
        "AccountFrom" to draft.accountFrom,
        "AccountTo" to draft.accountTo,
    )
