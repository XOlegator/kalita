// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

/** Receipt rules and custom dictionary message formatters. */
object ReceiptStrings {
    fun receiptUnavailableItem(id: Long): String = "Недоступная статья (id: $id)"

    fun receiptDictionaryInvalid(rows: List<Int>): String =
        "Проверьте строки словаря ${rows.joinToString()}: укажите фразу и действительную статью расхода."

    fun receiptBuiltInInvalid(rows: List<Int>): String =
        "Проверьте встроенные записи ${rows.joinToString()}: " +
            "выберите действительную статью расходов или отключите запись."
}
