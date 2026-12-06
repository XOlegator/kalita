// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateCheckOptions
import kalita.core.DuplicateControl
import kalita.core.DuplicateOperation
import kalita.core.DuplicateReport
import kalita.core.OperationDraft
import kalita.presentation.Formatter
import kalita.presentation.Strings
import kalita.storage.local.DatabaseSettings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** The `list_inbox` entry field naming the journal rows that look like the draft's purchase. */
const val POSSIBLE_DUPLICATES = "possibleDuplicates"

/**
 * The `list_inbox` entry field that is `true` when [POSSIBLE_DUPLICATES] matches the receipt the
 * draft belongs to, not the line itself.
 */
const val WHOLE_RECEIPT = "wholeReceipt"

/**
 * `list_inbox` (dev_plan.md §12.13, FR-AG4): pending drafts awaiting a human's confirmation.
 *
 * dev_plan.md §12.14 / «Контроль дублей»: a draft that looks like a purchase already in the journal
 * is flagged, for the person — or a write-mode agent — to look at before confirming. The drafts an
 * agent made of one receipt share a `clientRequestId`, and line by line each is only a line: the
 * receipt as a whole is what may already sit in the journal, so their total is compared too, and a
 * draft without a match of its own is flagged with [WHOLE_RECEIPT].
 */
class ListInboxTool(
    private val session: AgentSession,
) {
    fun execute(): JsonObject {
        val dataset = session.dataset
        val options = session.duplicateOptions()
        val entries = InboxStore(session.dataDirectory).readAll().filter { it.status == INBOX_STATUS_PENDING }
        val receipts = receiptMatches(entries, dataset, options)
        return buildJsonObject {
            put(
                "entries",
                JsonArray(
                    entries.map { e ->
                        buildJsonObject {
                            put("id", e.id)
                            put("createdAt", e.createdAt.toString())
                            put("device", e.device)
                            put("clientRequestId", e.clientRequestId)
                            put("preview", previewOf(dataset, e.draft))
                            possibleDuplicates(e.draft, dataset, options)?.let { put(POSSIBLE_DUPLICATES, it) }
                            receipts[e.id]?.let {
                                put(POSSIBLE_DUPLICATES, it)
                                put(WHOLE_RECEIPT, true)
                            }
                        }
                    },
                ),
            )
        }
    }
}

/**
 * The journal rows that look like the receipt the drafts of one request add up to, for every draft
 * of that request that has no match of its own — `#id` to the rows. Only a request with two or more
 * complete drafts is a receipt; a single draft is compared as it is.
 */
private fun receiptMatches(
    entries: List<InboxEntry>,
    dataset: Dataset,
    options: DuplicateCheckOptions,
): Map<String, JsonArray> {
    val out = HashMap<String, JsonArray>()
    for (receipt in entries.groupBy { it.clientRequestId }.values) {
        if (receipt.size >= 2) {
            collectWholeReceiptMatches(receipt, dataset, options, out)
        }
    }
    return out
}

private fun collectWholeReceiptMatches(
    receipt: List<InboxEntry>,
    dataset: Dataset,
    options: DuplicateCheckOptions,
    out: MutableMap<String, JsonArray>,
) {
    val candidates = receipt.map { DuplicateCandidate(Strings.INBOX_DRAFT, it.draft) }
    val report = DuplicateControl.check(dataset, candidates, options = options, sumTotal = true)
    val whole = report.findings.firstOrNull { it.candidates.size > 1 } ?: return
    val askedAbout =
        report.findings
            .filter { it.candidates.size == 1 }
            .flatMap { it.candidates }
            .toSet()
    receipt.indices.filter { it !in askedAbout }.forEach { out[receipt[it].id] = rows(whole.rows) }
}

/**
 * The «похожие записи» cell of one `list_inbox` entry for a shell's list: the rows of the best
 * match as `#12 05.01.2026 · 350,00` — a receipt's rows as `#12 + #13 05.01.2026 · 350,00`, their
 * total, and «счета отличаются» when a row sits on another account than the draft; «Чек целиком:»
 * in front when it is the draft's whole receipt that matches — or empty when nothing looks alike.
 */
fun inboxDuplicatesHint(entry: JsonObject): String {
    val rows = (entry[POSSIBLE_DUPLICATES] as? JsonArray)?.map { it.jsonObject }.orEmpty()
    if (rows.isEmpty()) return ""
    val date = rows.first().text("date")
    val total =
        rows.fold(BigDecimal.ZERO) { sum, row ->
            sum.add(
                row.text("amount").toBigDecimalOrNull() ?: BigDecimal.ZERO,
            )
        }
    return buildString {
        if (entry[WHOLE_RECEIPT]?.jsonPrimitive?.booleanOrNull == true) append(Strings.INBOX_WHOLE_RECEIPT).append(": ")
        append(rows.joinToString(" + ") { "#" + it.text("id") })
        if (date.isNotEmpty()) {
            append(
                " ",
            ).append(runCatching { Formatter.date(LocalDate.parse(date)) }.getOrDefault(date))
        }
        append(" · ").append(Formatter.amount(total))
        if (rows.any { it["accountsDiffer"]?.jsonPrimitive?.booleanOrNull == true }) {
            append(" (").append(Strings.DUPLICATES_ACCOUNTS_DIFFER).append(")")
        }
    }
}

private fun JsonObject.text(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

/**
 * The duplicate control's report on a pending draft before it is confirmed (dev_plan.md
 * «Контроль дублей»): the journal rows that look like the same purchase.
 */
internal fun inboxDuplicateReport(
    draft: OperationDraft,
    dataset: Dataset,
    options: DuplicateCheckOptions,
): DuplicateReport =
    DuplicateControl.check(
        dataset,
        listOf(DuplicateCandidate(Strings.INBOX_DRAFT, draft)),
        options = options,
    )

/**
 * The report's best match as `list_inbox` shows it — one object per row (`id`, `date`, `amount`,
 * `comment`, `accountsDiffer`); `null` when nothing looks alike.
 */
private fun possibleDuplicates(
    draft: OperationDraft,
    dataset: Dataset,
    options: DuplicateCheckOptions,
): JsonArray? = inboxDuplicateReport(draft, dataset, options).findings.firstOrNull()?.let { rows(it.rows) }

/** Matched journal rows as `list_inbox` names them, by ID. */
private fun rows(found: List<DuplicateOperation>): JsonArray =
    JsonArray(
        found.sortedBy { it.operation.id }.map { matched ->
            val op = matched.operation
            buildJsonObject {
                put("id", op.id)
                put("date", op.date?.toString())
                // Money as the tools always show it: a string with two decimals.
                put("amount", op.amount?.setScale(2, RoundingMode.HALF_UP)?.toPlainString())
                put("comment", op.comment)
                put("accountsDiffer", matched.accountFromMismatch || matched.accountToMismatch)
            }
        },
    )

/** The database's own duplicate control settings, kept outside the `.mdb` like the base currency. */
internal fun AgentSession.duplicateOptions(): DuplicateCheckOptions = DatabaseSettings(dataDirectory).duplicateOptions()
