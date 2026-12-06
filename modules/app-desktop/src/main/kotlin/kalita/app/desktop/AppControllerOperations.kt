// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.core.DuplicateCheckOptions
import kalita.core.DuplicateControl
import kalita.core.DuplicatePlan
import kalita.core.DuplicateScan
import kalita.core.OperationDraft
import kalita.storage.api.ChangeSetBuilder
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kalita.storage.api.toOperationColumns
import kalita.storage.local.DatabaseSettings
import java.time.LocalDate

/**
 * Adds a new operation; [plan] is the duplicate control's plan (`DuplicateSession.plan`).
 */
fun AppController.addOperation(
    draft: OperationDraft,
    plan: DuplicatePlan = DuplicatePlan(inserts = setOf(0)),
): SubmitResult =
    submitChange(
        if (plan.updates.isEmpty() && plan.softDeletes.isEmpty()) {
            "Добавить операцию"
        } else {
            "Добавить операцию (контроль дублей)"
        },
    ) { builder ->
        if (0 in plan.inserts || plan.isEmpty) {
            builder.insert(Table.Operations, builder.nextTempKey(), draft.toOperationColumns())
        }
        applyDuplicatePlan(builder, plan)
    }

fun AppController.updateOperation(
    id: Long,
    draft: OperationDraft,
    plan: DuplicatePlan = DuplicatePlan(),
): SubmitResult =
    submitChange(
        if (plan.updates.isEmpty() && plan.softDeletes.isEmpty()) {
            "Изменить операцию"
        } else {
            "Изменить операцию (контроль дублей)"
        },
    ) { builder ->
        builder.update(Table.Operations, id, draft.toOperationColumns())
        applyDuplicatePlan(builder, plan)
    }

internal fun applyDuplicatePlan(
    builder: ChangeSetBuilder,
    plan: DuplicatePlan,
) {
    for (row in plan.softDeletes) builder.softDelete(Table.Operations, row)
    for ((row, fields) in plan.updates) builder.update(Table.Operations, row, fields.mapKeys { it.key.column })
}

fun AppController.softDeleteOperations(ids: List<Long>): SubmitResult =
    submitChange("Удалить операции (${ids.size})") { builder ->
        for (id in ids) builder.softDelete(Table.Operations, id)
    }

fun AppController.restoreOperations(ids: List<Long>): SubmitResult =
    submitChange("Восстановить операции (${ids.size})") { builder ->
        for (id in ids) builder.restore(Table.Operations, id)
    }

/** The open database's duplicate control options, or the defaults when none is open. */
fun AppController.duplicateOptions(): DuplicateCheckOptions =
    currentDataDirectory?.let { DatabaseSettings(it).duplicateOptions() } ?: DuplicateCheckOptions.DEFAULT

fun AppController.setDuplicateOptions(options: DuplicateCheckOptions) {
    synchronized(this) {
        currentDataDirectory?.let { DatabaseSettings(it).setDuplicateOptions(options) }
    }
}

/** Every purchase in [from]..[to] that looks like it was entered more than once. */
fun AppController.scanDuplicates(
    from: LocalDate,
    to: LocalDate,
): DuplicateScan =
    currentDataset()?.let { DuplicateControl.scan(it, from, to, duplicateOptions()) }
        ?: DuplicateScan(emptyList(), false)
