// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.core.DuplicateAction
import java.math.BigDecimal

/** Duplicate detection and resolution message formatters. */
object DuplicateStrings {
    private const val PAUCAL_MAX = 4

    fun duplicatesProgress(
        number: Int,
        total: Int,
    ): String = "Вопрос $number из $total"

    fun duplicateDiff(difference: BigDecimal): String =
        if (difference.signum() == 0) "суммы сходятся" else "разница ${Formatter.amount(difference)}"

    fun duplicateActionLabel(action: DuplicateAction): String =
        when (action) {
            DuplicateAction.REPLACE -> "Заменить старые записи новыми"
            DuplicateAction.KEEP_OLD -> "Оставить записи журнала и дополнить их"
            DuplicateAction.KEEP_BOTH -> "Всё равно записать — это другая покупка"
            DuplicateAction.LATER -> "Отложить проверку"
            DuplicateAction.DISCARD -> "Отказаться от записи"
        }

    fun duplicatesDeleteSuggested(ids: List<Long>): String = "Удалить менее подробные записи (#${ids.joinToString()})"

    fun duplicatesFound(count: Int): String =
        when {
            count == 1 -> "Найдена 1 похожая запись."
            count in 2..PAUCAL_MAX -> "Найдено $count похожих записи."
            else -> "Найдено $count похожих записей."
        }
}
