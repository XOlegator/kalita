// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

/** Bank statement import and categorization-rule message formatters. */
object ImportStrings {
    fun importActionMove(
        date: String,
        account: String,
    ): String = "Перенести запись от $date со счёта «$account»"

    fun importSummary(
        period: String?,
        posted: Int,
        linked: Int,
        pending: Int,
    ): String =
        buildString {
            if (period != null) append("Период: $period. ")
            append("Проведённых операций: $posted")
            if (linked > 0) append(", уже сопоставлено ранее: $linked")
            if (pending > 0) append(", не проведено (пропущено): $pending")
            append('.')
        }

    fun rulesIncomplete(rows: List<Int>): String =
        "В строках ${rows.joinToString(", ")} нужен текст и хотя бы статья или «Кто/кому»."

    fun rulesRemembered(count: Int): String = "Запомнено правил: $count."

    fun importApplied(
        created: Int,
        moved: Int,
        linked: Int,
        ignored: Int,
    ): String =
        "Готово. Создано операций: $created, перенесено на счёт: $moved, " +
            "связано с журналом: $linked, игнорировано: $ignored."
}
