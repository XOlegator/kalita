// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.core.BudgetTreeService
import kalita.core.MoveResult
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table

fun AppController.addBudgetItem(
    parentId: Long?,
    name: String,
): SubmitResult =
    submitChange("Добавить статью «$name»") { builder ->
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
    submitChange("Изменить статью") { builder ->
        builder.update(Table.BudgetItems, id, mapOf("Name" to name))
    }

fun AppController.softDeleteBudgetItem(id: Long): SubmitResult =
    submitChange("Удалить статью") { builder ->
        builder.softDelete(Table.BudgetItems, id)
    }

fun AppController.restoreBudgetItem(id: Long): SubmitResult =
    submitChange("Восстановить статью") { builder ->
        builder.restore(Table.BudgetItems, id)
    }

fun AppController.moveBudgetItemUp(id: Long): SubmitResult =
    handleBudgetMove("Переместить статью вверх", "Элемент уже вверху") { service -> service.moveUp(id) }

fun AppController.moveBudgetItemDown(id: Long): SubmitResult =
    handleBudgetMove("Переместить статью вниз", "Элемент уже внизу") { service -> service.moveDown(id) }

fun AppController.moveBudgetItem(
    id: Long,
    newParentId: Long?,
): SubmitResult =
    handleBudgetMove("Переместить статью", "Элемент уже в этом узле") { service -> service.move(id, newParentId) }

private fun AppController.handleBudgetMove(
    description: String,
    boundMessage: String,
    move: (BudgetTreeService) -> MoveResult,
): SubmitResult {
    val dataset = currentDataset() ?: return SubmitResult.Failed("Нет открытой базы")
    return when (val result = move(BudgetTreeService(dataset))) {
        is MoveResult.Ok ->
            submitChange(description) { builder ->
                builder.applyTreeChanges(result.changes)
            }
        MoveResult.AlreadyAtBound, MoveResult.SameParent -> SubmitResult.Failed(boundMessage)
        MoveResult.WouldCycle -> SubmitResult.Failed("Нельзя переместить в собственное поддерево")
        MoveResult.Protected -> SubmitResult.Failed("Корневая статья типа операции защищена")
        MoveResult.ItemNotFound -> SubmitResult.Failed("Элемент не найден")
    }
}
