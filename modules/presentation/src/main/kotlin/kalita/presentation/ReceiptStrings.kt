// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl

/** Receipt rules and custom dictionary message formatters. */
object ReceiptStrings {
    val RECEIPT_FISCAL_UNREACHABLE by str(
        "receipt.fiscal_unreachable",
        "Could not reach the receipt verification service",
    )
    private val tplOperationLabel by tpl("receipt.operation_label", "Operation {index}")
    private val tplUnavailableItem by tpl("receipt.unavailable_item", "Unavailable category (id: {id})")
    private val tplDictionaryInvalid by tpl(
        "receipt.dictionary_invalid",
        "Check dictionary rows {rows}: enter a phrase and a valid expense category.",
    )
    private val tplBuiltInInvalid by tpl(
        "receipt.builtin_rows_invalid",
        "Check built-in rows {rows}: choose a valid expense category or disable the entry.",
    )

    fun operationLabel(index: Int): String = tplOperationLabel.format("index" to index)

    fun receiptUnavailableItem(id: Long): String = tplUnavailableItem.format("id" to id)

    fun receiptDictionaryInvalid(rows: List<Int>): String = tplDictionaryInvalid.format("rows" to rows.joinToString())

    fun receiptBuiltInInvalid(rows: List<Int>): String = tplBuiltInInvalid.format("rows" to rows.joinToString())
}
