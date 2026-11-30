// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateCheckOptions
import kalita.core.DuplicateControl
import kalita.core.DuplicateOperation
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.DuplicateSource
import kalita.core.OperationDraft
import kalita.core.OperationRules
import kalita.presentation.Formatter
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kalita.storage.local.DatabaseSettings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

/** The `list_inbox` entry field naming the journal rows that look like the draft's purchase. */
const val POSSIBLE_DUPLICATES = "possibleDuplicates"

/** The `list_inbox` entry field that is `true` when [POSSIBLE_DUPLICATES] matches the receipt the draft belongs to, not the line itself. */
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
class ListInboxTool(private val session: AgentSession) {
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
private fun receiptMatches(entries: List<InboxEntry>, dataset: Dataset, options: DuplicateCheckOptions): Map<String, JsonArray> {
    val out = HashMap<String, JsonArray>()
    for (receipt in entries.groupBy { it.clientRequestId }.values) {
        if (receipt.size < 2) continue
        val candidates = receipt.map { DuplicateCandidate(Strings.INBOX_DRAFT, it.draft) }
        val report = DuplicateControl.check(dataset, candidates, DuplicateSource.INBOX, options = options, sumTotal = true)
        val whole = report.findings.firstOrNull { it.candidates.size > 1 } ?: continue
        val askedAbout = report.findings.filter { it.candidates.size == 1 }.flatMap { it.candidates }.toSet()
        receipt.indices.filter { it !in askedAbout }.forEach { out[receipt[it].id] = rows(whole.rows) }
    }
    return out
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
    val total = rows.fold(BigDecimal.ZERO) { sum, row -> sum.add(row.text("amount").toBigDecimalOrNull() ?: BigDecimal.ZERO) }
    return buildString {
        if (entry[WHOLE_RECEIPT]?.jsonPrimitive?.booleanOrNull == true) append(Strings.INBOX_WHOLE_RECEIPT).append(": ")
        append(rows.joinToString(" + ") { "#" + it.text("id") })
        if (date.isNotEmpty()) append(" ").append(runCatching { Formatter.date(LocalDate.parse(date)) }.getOrDefault(date))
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
internal fun inboxDuplicateReport(draft: OperationDraft, dataset: Dataset, options: DuplicateCheckOptions): DuplicateReport =
    DuplicateControl.check(dataset, listOf(DuplicateCandidate(Strings.INBOX_DRAFT, draft)), DuplicateSource.INBOX, options = options)

/**
 * The report's best match as `list_inbox` shows it — one object per row (`id`, `date`, `amount`,
 * `comment`, `accountsDiffer`); `null` when nothing looks alike.
 */
private fun possibleDuplicates(draft: OperationDraft, dataset: Dataset, options: DuplicateCheckOptions): JsonArray? =
    inboxDuplicateReport(draft, dataset, options).findings.firstOrNull()?.let { rows(it.rows) }

/** Matched journal rows as `list_inbox` names them, by ID. */
private fun rows(found: List<DuplicateOperation>): JsonArray = JsonArray(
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
private fun AgentSession.duplicateOptions(): DuplicateCheckOptions = DatabaseSettings(dataDirectory).duplicateOptions()

/**
 * `approve_inbox` (dev_plan.md §12.13, FR-AG4): commits one pending draft straight to the database,
 * re-validating it against the *current* dataset first — it may be stale (the person may have
 * deleted the budget item it names since the agent drafted it).
 *
 * The duplicate control (dev_plan.md «Контроль дублей») has its say through [execute] with a
 * [DuplicatePlan]: the draft itself is written only while the plan still lists it, and the old rows
 * it replaces or fills in go into the same change set.
 */
class ApproveInboxTool(private val session: AgentSession) {
    fun execute(inboxId: String): JsonObject = executeWithHook(inboxId) {}

    /**
     * The same confirmation with the person's answers to the duplicate control — [plan] is a
     * [DuplicateSession.plan]. A draft answered «оставить старую» is not written at all: the journal
     * already has the purchase, and only the plan's enrichment is written.
     */
    fun execute(inboxId: String, plan: DuplicatePlan): JsonObject = executeWithHook(inboxId, plan) {}

    /** The draft of the pending entry [inboxId]; `null` when there is no such pending entry. */
    fun pendingDraft(inboxId: String): OperationDraft? =
        InboxStore(session.dataDirectory).readAll().firstOrNull { it.id == inboxId && it.status == INBOX_STATUS_PENDING }?.draft

    /** What the duplicate control asks about that draft before it is confirmed; `null` when there is no such pending entry. */
    fun duplicateReport(inboxId: String): DuplicateReport? =
        pendingDraft(inboxId)?.let { inboxDuplicateReport(it, session.dataset, session.duplicateOptions()) }

    internal fun executeWithHook(
        inboxId: String,
        plan: DuplicatePlan = DuplicatePlan(inserts = setOf(0)),
        afterSubmit: () -> Unit = {},
    ): JsonObject {
        val store = InboxStore(session.dataDirectory)
        return store.locked {
            val entry = find(inboxId) ?: return@locked errorResult("no such inbox entry: $inboxId")
            if (entry.status != INBOX_STATUS_PENDING) return@locked errorResult("inbox entry $inboxId is already ${entry.status}")

            val dataset = session.dataset
            val errors = OperationRules(dataset).validate(entry.draft)
            if (errors.isNotEmpty()) {
                return@locked buildJsonObject {
                    put("ok", false)
                    put("error", "validation_failed")
                    put("errors", JsonArray(errors.map { JsonPrimitive(it.name) }))
                }
            }

            // The answer was given against the journal as it was a moment ago: rows it names that are
            // gone since would fail inside the commit and leave the entry «applying».
            val known = dataset.operations.associateBy { it.id }
            val gone = (plan.softDeletes + plan.updates.keys).distinct().filter { it !in known }.sorted()
            if (gone.isNotEmpty()) return@locked errorResult("journal rows $gone changed since the duplicate check; review the draft again")

            val writeDraft = 0 in plan.inserts
            updateStatus(inboxId, INBOX_STATUS_APPLYING)
            var changeSetId: UUID? = null
            if (writeDraft || plan.softDeletes.isNotEmpty() || plan.updates.isNotEmpty()) {
                val outcome = session.submit(description(entry.device, writeDraft, plan), entry.device) { builder ->
                    if (writeDraft) builder.insert(Table.Operations, builder.nextTempKey(), draftToColumns(entry.draft))
                    for (row in plan.softDeletes) builder.softDelete(Table.Operations, row)
                    for ((row, fields) in plan.updates) builder.update(Table.Operations, row, fields.mapKeys { it.key.column })
                }
                afterSubmit()
                when (val result = outcome.result) {
                    is SubmitResult.Applied -> changeSetId = outcome.changeSetId
                    is SubmitResult.Conflicts -> return@locked errorResult("conflicts: ${result.conflicts.size} field(s) changed since read; inbox recovery required")
                    is SubmitResult.Failed -> return@locked errorResult("${result.reason}; inbox recovery required")
                }
            } else {
                // Nothing to write: the purchase is already in the journal exactly as it should be.
                afterSubmit()
            }
            updateStatus(inboxId, INBOX_STATUS_APPROVED)
            buildJsonObject {
                put("ok", true)
                put("id", inboxId)
                changeSetId?.let { put("changeSetId", it.toString()) }
                // `written` is false when the draft gave way to rows already in the journal.
                put("written", writeDraft)
                put("replacedRows", JsonArray(plan.softDeletes.sorted().map(::JsonPrimitive)))
                put("enrichedRows", JsonArray(plan.updates.keys.sorted().map(::JsonPrimitive)))
                put("preview", previewOf(dataset, entry.draft))
            }
        }
    }

    private fun description(device: String, writeDraft: Boolean, plan: DuplicatePlan): String = buildString {
        append("Агент ($device): ")
        append(if (writeDraft) "подтверждена операция из «Входящих»" else "черновик из «Входящих» уже есть в журнале")
        if (plan.softDeletes.isNotEmpty()) append("; заменено записей ${plan.softDeletes.size}")
        if (plan.updates.isNotEmpty()) append("; дополнено записей ${plan.updates.size}")
    }
}
/** `reject_inbox` — not named separately in §12.13's table, but cheap and obviously needed next to
 * [ApproveInboxTool]: leaves a draft's `.mdb` untouched, just marks it rejected so it stops showing
 * up in [ListInboxTool]. */
class RejectInboxTool(private val session: AgentSession) {
    fun execute(inboxId: String): JsonObject {
        val store = InboxStore(session.dataDirectory)
        return store.locked {
            val entry = find(inboxId) ?: return@locked errorResult("no such inbox entry: $inboxId")
            if (entry.status != INBOX_STATUS_PENDING) return@locked errorResult("inbox entry $inboxId is already ${entry.status}")
            updateStatus(inboxId, INBOX_STATUS_REJECTED)
            buildJsonObject {
                put("ok", true)
                put("id", inboxId)
            }
        }
    }
}

/** Human-only recovery of an interrupted or uncertain approval, after inspecting the database. */
class InboxRecovery(private val session: AgentSession) {
    fun list(): JsonObject {
        val dataset = session.dataset
        val entries = InboxStore(session.dataDirectory).readAll().filter { it.status == INBOX_STATUS_APPLYING }
        return buildJsonObject {
            put("entries", JsonArray(entries.map { entry ->
                buildJsonObject {
                    put("id", entry.id)
                    put("createdAt", entry.createdAt.toString())
                    put("device", entry.device)
                    put("clientRequestId", entry.clientRequestId)
                    put("preview", previewOf(dataset, entry.draft))
                }
            }))
        }
    }

    /** Set [committed] only after verifying whether the operation was applied. Never submits a change. */
    fun resolve(inboxId: String, committed: Boolean): JsonObject = InboxStore(session.dataDirectory).locked {
        val entry = find(inboxId) ?: return@locked errorResult("no such inbox entry: $inboxId")
        if (entry.status != INBOX_STATUS_APPLYING) return@locked errorResult("inbox entry $inboxId is ${entry.status}, not applying")
        updateStatus(inboxId, if (committed) INBOX_STATUS_APPROVED else INBOX_STATUS_PENDING)
        buildJsonObject { put("ok", true); put("id", inboxId) }
    }
}
