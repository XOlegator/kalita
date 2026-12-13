// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.core.BudgetTreeService
import kalita.core.MoveResult
import kalita.presentation.AppStrings
import kalita.presentation.HistoryStrings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table

fun AppController.addBudgetItem(
    parentId: Long?,
    name: String,
): SubmitResult =
    submitChange(HistoryStrings.histAddCategory(name)) { builder ->
        builder.insert(
            Table.BudgetItems,
            builder.nextTempKey(),
            buildMap {
                put("Name", name)
                put("Parent_ID", parentId)
            },
        )
    }

fun AppController.updateBudgetItem(
    id: Long,
    name: String,
): SubmitResult =
    submitChange(HistoryStrings.HIST_EDIT_CATEGORY) { builder ->
        builder.update(Table.BudgetItems, id, mapOf("Name" to name))
    }

fun AppController.softDeleteBudgetItem(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_DELETE_CATEGORY) { builder ->
        builder.softDelete(Table.BudgetItems, id)
    }

fun AppController.restoreBudgetItem(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_RESTORE_CATEGORY) { builder ->
        builder.restore(Table.BudgetItems, id)
    }

fun AppController.moveBudgetItemUp(id: Long): SubmitResult =
    handleBudgetMove(HistoryStrings.HIST_MOVE_UP_CATEGORY, AppStrings.BUDGET_MOVE_UP_FAIL) { it.moveUp(id) }

fun AppController.moveBudgetItemDown(id: Long): SubmitResult =
    handleBudgetMove(HistoryStrings.HIST_MOVE_DOWN_CATEGORY, AppStrings.BUDGET_MOVE_DOWN_FAIL) { it.moveDown(id) }

fun AppController.moveBudgetItem(
    id: Long,
    newParentId: Long?,
): SubmitResult =
    handleBudgetMove(HistoryStrings.HIST_MOVE_CATEGORY, AppStrings.BUDGET_MOVE_SAME_PARENT) {
        it.move(id, newParentId)
    }

private fun AppController.handleBudgetMove(
    description: String,
    boundMessage: String,
    move: (BudgetTreeService) -> MoveResult,
): SubmitResult {
    val dataset = currentDataset() ?: return SubmitResult.Failed(AppStrings.NO_DATABASE_OPEN)
    return when (val result = move(BudgetTreeService(dataset))) {
        is MoveResult.Ok ->
            submitChange(description) { builder ->
                builder.applyTreeChanges(result.changes)
            }
        MoveResult.AlreadyAtBound, MoveResult.SameParent -> SubmitResult.Failed(boundMessage)
        MoveResult.WouldCycle -> SubmitResult.Failed(AppStrings.BUDGET_MOVE_CYCLE)
        MoveResult.Protected -> SubmitResult.Failed(AppStrings.BUDGET_MOVE_PROTECTED)
        MoveResult.ItemNotFound -> SubmitResult.Failed(AppStrings.BUDGET_MOVE_NOT_FOUND)
    }
}
