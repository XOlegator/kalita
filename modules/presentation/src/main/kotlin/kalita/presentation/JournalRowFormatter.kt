// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.core.Dataset
import kalita.core.JournalColumn
import kalita.core.JournalRow
import kalita.core.Operation

/**
 * Display text of a journal row's cells (dev_plan.md §6.2), shared by the grid itself and the
 * substring filter (FR-27), which matches against the same text the grid shows — not raw ids.
 */
object JournalRowFormatter {
    fun cellText(
        dataset: Dataset,
        row: JournalRow,
        column: JournalColumn,
    ): String {
        val op = row.operation
        val v = row.values
        return when (column) {
            JournalColumn.Date -> op.date?.let(Formatter::date).orEmpty()
            JournalColumn.Amount -> v.signedAmount?.let(Formatter::amount).orEmpty()
            JournalColumn.ConvertedAmount -> v.convertedAmount?.let(Formatter::amount).orEmpty()
            JournalColumn.Comment -> op.comment.orEmpty()
            JournalColumn.Rate -> v.rate?.let(Formatter::rate).orEmpty()
            else -> referenceCellText(dataset, op, column)
        }
    }

    private fun referenceCellText(
        dataset: Dataset,
        op: Operation,
        column: JournalColumn,
    ): String =
        when (column) {
            JournalColumn.AccountFrom -> dataset.account(op.accountFrom)?.name.orEmpty()
            JournalColumn.OperationType -> Strings.operationTypeName(dataset.operationType(op.typeId))
            JournalColumn.BudgetItem ->
                Strings.budgetItemName(dataset.operationTypes, dataset.budgetItem(op.budgetItemId))
            JournalColumn.Currency -> dataset.currency(op.currencyId)?.name.orEmpty()
            JournalColumn.Counterparty -> dataset.counterparty(op.counterpartyId)?.name.orEmpty()
            JournalColumn.AccountTo -> dataset.account(op.accountTo)?.name.orEmpty()
            else -> ""
        }

    /** Every column's [cellText] joined, for a substring search/filter over the whole row. */
    fun allText(
        dataset: Dataset,
        row: JournalRow,
    ): String = JournalColumn.entries.joinToString(" \u0000 ") { cellText(dataset, row, it) }
}
