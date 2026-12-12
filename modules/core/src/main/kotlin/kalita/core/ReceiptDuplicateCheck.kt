// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.core

import java.math.BigDecimal

/**
 * Whole-receipt duplicate check before anything is written: checks ONLY the receipt's grand
 * total, never individual receipt lines.
 *
 * Matches from [DuplicateSearch] are separated into:
 * - itemized repeats (`rows.size > 1` — the receipt is already in the journal by positions), and
 * - single-row entries (`rows.size == 1` — either a sparse summary row that saving this receipt
 *   will expand into itemized lines, or a 1-to-1 repeat when the receipt itself has a single line).
 *
 * Partial matches of individual receipt lines against unrelated journal rows are never reported.
 */
object ReceiptDuplicateCheck {
    fun check(
        dataset: Dataset,
        candidates: List<DuplicateCandidate>,
        options: DuplicateCheckOptions = DuplicateCheckOptions.DEFAULT,
        totalDraftOverride: OperationDraft? = null,
    ): DuplicateReport {
        val complete = candidates.indices.filter { isComplete(candidates[it].draft) }
        val totalDraft = resolveTotalDraft(candidates, complete, totalDraftOverride)
        return if (totalDraft == null) {
            DuplicateReport(emptyList(), false)
        } else {
            val searchOptions =
                DuplicateSearchOptions(
                    daysWindow = options.daysWindow,
                    amountTolerance = options.amountTolerance,
                    kindOf = { dataset.operationType(it)?.kind },
                )
            val result = DuplicateSearch.find(totalDraft, dataset.operations, searchOptions)
            val repeats = result.matches.filter { it.operations.size > 1 }
            val singles = result.matches.filter { it.operations.size == 1 }
            val findings =
                buildList {
                    repeats.firstOrNull()?.let { best ->
                        add(
                            DuplicateFinding(
                                candidates = complete,
                                rows = best.operations,
                                difference = best.amountDifference,
                                alternatives = repeats.drop(1).take(DuplicateControl.MAX_ALTERNATIVES),
                            ),
                        )
                    }
                    singles.firstOrNull()?.let { best ->
                        add(
                            DuplicateFinding(
                                candidates = complete,
                                rows = best.operations,
                                difference = best.amountDifference,
                                alternatives = singles.drop(1).take(DuplicateControl.MAX_ALTERNATIVES),
                            ),
                        )
                    }
                }
            DuplicateReport(findings, result.truncated)
        }
    }

    private fun resolveTotalDraft(
        candidates: List<DuplicateCandidate>,
        complete: List<Int>,
        totalDraftOverride: OperationDraft?,
    ): OperationDraft? =
        when {
            totalDraftOverride != null && isComplete(totalDraftOverride) -> totalDraftOverride
            complete.isEmpty() -> null
            else -> {
                val sumAmount =
                    complete.mapNotNull { candidates[it].draft.amount }.fold(BigDecimal.ZERO, BigDecimal::add)
                candidates[complete.first()].draft.copy(
                    amount = sumAmount,
                    budgetItemId = null,
                    comment = null,
                )
            }
        }

    private fun isComplete(draft: OperationDraft): Boolean =
        draft.date != null && draft.amount?.signum() == 1 && draft.typeId != null && draft.currencyId != null
}
