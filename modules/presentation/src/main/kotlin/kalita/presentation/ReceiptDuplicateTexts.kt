// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.core.Dataset
import kalita.core.DuplicateFinding
import kalita.core.DuplicateOperation
import kalita.core.DuplicateReport
import kalita.core.Operation
import java.math.BigDecimal

/** Kind of whole-receipt duplicate match shown in the receipt review window. */
enum class ReceiptDuplicateKind {
    /** The receipt is already entered in the journal (by positions, or as a matching receipt). */
    REPEAT,

    /** A single journal row matches the receipt total and will be expanded into the receipt's lines. */
    EXPAND,
}

/** One line of the receipt review duplicate summary block (2026-12-12 mockup). */
data class ReceiptDuplicateLine(
    val kind: ReceiptDuplicateKind,
    val label: String,
    val text: String,
)

/**
 * Formats whole-receipt duplicate findings for the receipt review block and draft warnings,
 * shared by the desktop and Android shells.
 */
object ReceiptDuplicateTexts {
    fun lines(
        dataset: Dataset,
        report: DuplicateReport,
        receiptLineCount: Int = 0,
    ): List<ReceiptDuplicateLine> =
        report.findings
            .filter { it.rows.isNotEmpty() }
            .map { finding ->
                when (classify(finding, receiptLineCount)) {
                    ReceiptDuplicateKind.REPEAT ->
                        ReceiptDuplicateLine(
                            kind = ReceiptDuplicateKind.REPEAT,
                            label = Strings.DUPLICATES_REPEAT_LABEL,
                            text = formatRepeat(dataset, finding),
                        )
                    ReceiptDuplicateKind.EXPAND ->
                        ReceiptDuplicateLine(
                            kind = ReceiptDuplicateKind.EXPAND,
                            label = Strings.DUPLICATES_EXPAND_LABEL,
                            text = formatExpand(dataset, finding),
                        )
                }
            }

    fun report(
        dataset: Dataset,
        report: DuplicateReport,
        receiptLineCount: Int = 0,
    ): String {
        val entries = lines(dataset, report, receiptLineCount)
        if (entries.isEmpty()) return ""
        return buildString {
            append(Strings.DUPLICATES_RECEIPT_HEADER)
            for (entry in entries) {
                append("\n").append(entry.label).append(" ").append(entry.text)
            }
            if (report.truncated) {
                append("\n").append(Strings.DUPLICATES_TRUNCATED)
            }
        }
    }

    private fun classify(
        finding: DuplicateFinding,
        receiptLineCount: Int,
    ): ReceiptDuplicateKind {
        val op = finding.rows.singleOrNull()?.operation
        val candidateCount = finding.candidates.size
        val liveMulti = candidateCount == 0 && receiptLineCount > 1
        val sparseExpand = candidateCount == 1 && receiptLineCount > 1 && op != null && isSparseRow(op)
        return when {
            finding.rows.size > 1 -> ReceiptDuplicateKind.REPEAT
            candidateCount > 1 || liveMulti || sparseExpand -> ReceiptDuplicateKind.EXPAND
            else -> ReceiptDuplicateKind.REPEAT
        }
    }

    private fun isSparseRow(op: Operation): Boolean = op.budgetItemId == null || op.comment.isNullOrBlank()

    private fun formatRepeat(
        dataset: Dataset,
        finding: DuplicateFinding,
    ): String =
        buildString {
            val first = finding.rows.first().operation
            val total = finding.rows.fold(BigDecimal.ZERO) { sum, d -> sum + (d.operation.amount ?: BigDecimal.ZERO) }
            append("операция от ").append(first.date?.let(Formatter::date) ?: "—")
            append(" · ").append(Formatter.amount(total))
            appendAccount(dataset, first)
            sourceLabel(dataset, finding.rows)?.let { append(" · ").append(it) }
            appendDifference(finding.difference)
            append(
                if (finding.rows.size > 1) {
                    " — чек уже занесён по позициям, повторное сохранение нежелательно."
                } else {
                    " — чек уже занесён, повторное сохранение нежелательно."
                },
            )
        }

    private fun formatExpand(
        dataset: Dataset,
        finding: DuplicateFinding,
    ): String =
        buildString {
            val op = finding.rows.single().operation
            append("запись №").append(op.id)
            append(" от ").append(op.date?.let(Formatter::date) ?: "—")
            append(" · ").append(Formatter.amount(op.amount ?: BigDecimal.ZERO))
            val itemName = op.budgetItemId?.let { nameOrId(dataset.budgetItem(it)?.name, it) }
            if (itemName != null) {
                append(" · ").append(itemName)
            } else {
                op.comment
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { append(" · ").append(it) }
            }
            appendAccount(dataset, op)
            appendDifference(finding.difference)
            append(" — будет раскрыта на отдельные строки этого чека.")
        }

    private fun StringBuilder.appendAccount(
        dataset: Dataset,
        op: Operation,
    ) {
        op.accountFrom?.let { append(" · со счёта ").append(nameOrId(dataset.account(it)?.name, it)) }
        op.accountTo?.let { append(" · на счёт ").append(nameOrId(dataset.account(it)?.name, it)) }
    }

    private fun StringBuilder.appendDifference(difference: BigDecimal) {
        if (difference.signum() != 0) {
            append(" (").append(DuplicateStrings.duplicateDiff(difference)).append(")")
        }
    }

    private fun sourceLabel(
        dataset: Dataset,
        rows: List<DuplicateOperation>,
    ): String? {
        val op = rows.firstOrNull()?.operation
        val party =
            op
                ?.counterpartyId
                ?.let { dataset.counterparty(it)?.name }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val comment = op?.comment?.trim().orEmpty()
        val colon = comment.indexOf(':')
        val fromComment = (if (colon < 0) comment else comment.substring(0, colon)).trim().takeIf { it.isNotEmpty() }
        return party ?: fromComment
    }

    private fun nameOrId(
        name: String?,
        id: Long?,
    ): String =
        when {
            name != null -> name
            id != null -> "id:$id"
            else -> "—"
        }
}
