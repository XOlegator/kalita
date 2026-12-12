// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.agent.api.ReceiptReviewModel
import kalita.agent.api.receiptTotalDraft
import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateCheckOptions
import kalita.core.DuplicateControl
import kalita.core.DuplicateReport
import kalita.core.DuplicateScan
import kalita.core.OperationDraft
import kalita.core.ReceiptDuplicateCheck
import kalita.plugin.reconcile.Decision
import kalita.presentation.Strings
import kalita.storage.local.DatabaseSettings
import kalita.storage.local.defaultDataDirectory
import java.time.LocalDate

/** The open database's duplicate control options, or the defaults when none is open. */
fun AndroidAppController.duplicateOptions(): DuplicateCheckOptions =
    DatabaseSettings(defaultDataDirectory(databaseFile)).duplicateOptions()

fun AndroidAppController.setDuplicateOptions(options: DuplicateCheckOptions) {
    DatabaseSettings(defaultDataDirectory(databaseFile)).setDuplicateOptions(options)
}

/** What the duplicate control would ask about a receipt the person is reviewing. */
fun AndroidAppController.receiptDuplicateReport(
    model: ReceiptReviewModel,
    includeIncompleteTotal: Boolean = false,
): DuplicateReport {
    val dataset = (state.value as? AndroidAppState.Ready)?.dataset ?: Dataset.EMPTY
    return ReceiptDuplicateCheck.check(
        dataset,
        model.duplicateCandidates(),
        options = duplicateOptions(),
        totalDraftOverride = if (includeIncompleteTotal) model.receiptTotalDraft() else null,
    )
}

/** What the duplicate control would ask about the operation form's [draft] ([editingId] for an edit). */
fun AndroidAppController.manualDuplicateReport(
    draft: OperationDraft,
    editingId: Long?,
): DuplicateReport {
    val dataset = (state.value as? AndroidAppState.Ready)?.dataset ?: Dataset.EMPTY
    return DuplicateControl.check(
        dataset,
        listOf(DuplicateCandidate(Strings.OPERATION_TITLE, draft)),
        editingId = editingId,
        options = duplicateOptions(),
    )
}

/** What the duplicate control would ask about the import's new rows ([Decision.Create]). */
fun AndroidAppController.importDuplicateReport(decisions: List<Decision>): DuplicateReport? {
    val dataset = (state.value as? AndroidAppState.Ready)?.dataset ?: return null
    val creates = decisions.filterIsInstance<Decision.Create>()
    return if (creates.isEmpty()) {
        null
    } else {
        val candidates =
            creates.map { d ->
                val tx = d.proposal.transaction
                DuplicateCandidate("${tx.postedAt} ${tx.amount} · ${tx.description}", d.draft)
            }
        DuplicateControl.check(dataset, candidates, options = duplicateOptions())
    }
}

/** Every purchase in [from]..[to] that looks like it was entered more than once (dev_plan.md «Проверка периода»). */
fun AndroidAppController.scanDuplicates(
    from: LocalDate,
    to: LocalDate,
): DuplicateScan {
    val dataset = (state.value as? AndroidAppState.Ready)?.dataset
    return if (dataset == null) {
        DuplicateScan(emptyList(), false)
    } else {
        DuplicateControl.scan(dataset, from, to, duplicateOptions())
    }
}
