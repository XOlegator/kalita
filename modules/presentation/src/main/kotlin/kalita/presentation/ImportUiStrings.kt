// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.tpl
import kalita.presentation.MsgRegistry.tplPlural

/** Additional parameterized message formatters for statement import, rates, and inbox receipts. */
object ImportUiStrings {
    private val tplRateSaveFailed by tpl("rates.save_failed", "Not saved: {reason}")
    private val tplRateSourceSummary by tpl(
        "rates.source_summary",
        "{source}, rates in \"{currency}\"",
    )
    private val tplRateNothingNew by tpl("rates.nothing_new_summary", "{label} (unchanged: {count})")
    private val tplImportRecoverFailed by tpl(
        "import.recover_failed",
        "Failed to recover import; check journal and links: {reason}",
    )
    private val tplImportMissingRequired by tplPlural(
        "import.missing_required_ops",
        "Required fields are missing on {count} new operation",
        "Required fields are missing on {count} new operations",
    )
    private val tplImportNewOps by tplPlural(
        "import.detail_new_ops",
        "{count} new operation",
        "{count} new operations",
    )
    private val tplImportTransferred by tplPlural(
        "import.detail_transferred",
        "transferred to account {count}",
        "transferred to account {count}",
    )
    private val tplImportReplacedDup by tplPlural(
        "import.detail_replaced_dup",
        "replaced {count} duplicate",
        "replaced {count} duplicates",
    )
    private val tplImportSupplemented by tplPlural(
        "import.detail_supplemented",
        "supplemented {count} entry",
        "supplemented {count} entries",
    )
    private val tplImportSummary by tpl("import.summary_with_details", "{title} ({details})")
    private val tplImportUnexpectedResult by tpl(
        "import.unexpected_result",
        "Import result: {result}. Check journal and links before recovering.",
    )
    private val tplImportInterrupted by tpl(
        "import.interrupted",
        "Import interrupted; check journal and bank links: {reason}",
    )
    private val tplImporterNotActive by tpl("import.plugin_not_active", "Import plugin \"{id}\" is not active")
    private val tplReceiptGroupLabel by tpl("inbox.receipt_group_label", "Receipt ({count} pos.)")

    fun rateSaveFailed(reason: String): String = tplRateSaveFailed.format("reason" to reason)

    fun rateSourceSummary(
        sourceName: String,
        currencyName: String,
    ): String = tplRateSourceSummary.format("source" to sourceName, "currency" to currencyName)

    fun rateNothingNew(
        nothingNewLabel: String,
        unchanged: Int,
    ): String = tplRateNothingNew.format("label" to nothingNewLabel, "count" to unchanged)

    fun importRecoverFailed(reason: String): String = tplImportRecoverFailed.format("reason" to reason)

    fun importMissingRequired(count: Int): String = tplImportMissingRequired.format(count, "count" to count)

    fun importSummary(
        insertCount: Int,
        updateCount: Int,
        replacedCount: Int,
        supplementedCount: Int,
    ): String {
        val parts =
            buildList {
                if (insertCount > 0) add(tplImportNewOps.format(insertCount, "count" to insertCount))
                if (updateCount > 0) add(tplImportTransferred.format(updateCount, "count" to updateCount))
                if (replacedCount > 0) add(tplImportReplacedDup.format(replacedCount, "count" to replacedCount))
                if (supplementedCount > 0) {
                    add(tplImportSupplemented.format(supplementedCount, "count" to supplementedCount))
                }
            }
        val title = HistoryStrings.HIST_IMPORT_STMT
        return if (parts.isEmpty()) {
            title
        } else {
            tplImportSummary.format("title" to title, "details" to parts.joinToString(", "))
        }
    }

    fun importUnexpectedResult(result: String): String = tplImportUnexpectedResult.format("result" to result)

    fun importInterrupted(reason: String): String = tplImportInterrupted.format("reason" to reason)

    fun importerNotActive(importerId: String): String = tplImporterNotActive.format("id" to importerId)

    fun receiptGroupLabel(count: Int): String = tplReceiptGroupLabel.format("count" to count)
}
