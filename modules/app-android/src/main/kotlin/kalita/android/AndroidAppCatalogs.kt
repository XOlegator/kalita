// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.core.CurrencyCatalog
import kalita.presentation.HistoryStrings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import java.time.LocalDate

/**
 * Adds a currency with a code (derived from the name when [cbId] is blank — a rate source finds
 * the currency by it) and, when [rate] is given, its first `Course` row on [rateDate], in the
 * same change set — mirrors the desktop controller's `addCurrency`.
 */
fun AndroidAppController.addCurrency(
    name: String,
    cbId: String?,
    rate: Double? = null,
    rateDate: LocalDate = LocalDate.now(),
): SubmitResult =
    submitChange(HistoryStrings.histAddCurrency(name)) { builder ->
        val key = builder.nextTempKey()
        builder.insert(
            Table.Currencies,
            key,
            mapOf("Name" to name, "CB_ID" to CurrencyCatalog.codeOrSuggestion(name, cbId)),
        )
        if (rate != null && rate > 0.0) {
            builder.insert(
                Table.Rates,
                builder.nextTempKey(),
                mapOf("Currency_ID" to key, "Date" to rateDate.atStartOfDay(), "Course" to rate),
            )
        }
    }

fun AndroidAppController.updateCurrency(
    id: Long,
    name: String,
    cbId: String?,
): SubmitResult =
    submitChange(HistoryStrings.HIST_EDIT_CURRENCY) { builder ->
        builder.update(Table.Currencies, id, mapOf("Name" to name, "CB_ID" to cbId))
    }

fun AndroidAppController.softDeleteCurrency(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_DELETE_CURRENCY) { builder ->
        builder.softDelete(Table.Currencies, id)
    }

fun AndroidAppController.restoreCurrency(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_RESTORE_CURRENCY) { builder ->
        builder.restore(Table.Currencies, id)
    }

fun AndroidAppController.addBudgetItem(
    parentId: Long?,
    name: String,
): SubmitResult =
    submitChange(HistoryStrings.histAddCategory(name)) { builder ->
        builder.insert(Table.BudgetItems, builder.nextTempKey(), mapOf("Name" to name, "Parent_ID" to parentId))
    }

fun AndroidAppController.updateBudgetItem(
    id: Long,
    name: String,
): SubmitResult =
    submitChange(HistoryStrings.HIST_EDIT_CATEGORY) { builder ->
        builder.update(Table.BudgetItems, id, mapOf("Name" to name))
    }

fun AndroidAppController.softDeleteBudgetItem(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_DELETE_CATEGORY) { builder ->
        builder.softDelete(Table.BudgetItems, id)
    }

fun AndroidAppController.restoreBudgetItem(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_RESTORE_CATEGORY) { builder ->
        builder.restore(Table.BudgetItems, id)
    }
