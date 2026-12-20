// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

const val RECEIPT_STATUS_PENDING = "pending"
const val RECEIPT_STATUS_SAVED = "saved"
const val RECEIPT_STATUS_REJECTED = "rejected"

/** One position of a receipt as the agent read it, with the budget item the agent picked (if any). */
data class ReceiptLine(
    val text: String,
    val amount: BigDecimal,
    val budgetItemId: Long?,
)

/**
 * A line as the person left it. [originIndex] is the index of the agent's line it came from,
 * `null` for a line the person added.
 */
data class ReceiptFinalLine(
    val text: String,
    val amount: BigDecimal,
    val budgetItemId: Long?,
    val originIndex: Int?,
)

/** An unfinished review, including incomplete rows. It never replaces the recognized receipt. */
data class ReceiptReviewRow(
    val text: String,
    val amount: BigDecimal?,
    val budgetItemId: Long?,
    val originIndex: Int?,
)

data class ReceiptReviewDraft(
    val merchant: String?,
    val date: LocalDate?,
    val accountFromId: Long?,
    val currencyId: Long?,
    val mergeByItem: Boolean,
    val rows: List<ReceiptReviewRow>,
    val duplicateWarning: String? = null,
)

/**
 * The person's decision on a [ReceiptProposal]: either the lines that were saved, or a rejection
 * with an optional [reason].
 */
data class ReceiptResolution(
    val resolvedAt: Instant,
    val merchant: String?,
    val date: LocalDate?,
    val accountFromId: Long?,
    val currencyId: Long?,
    val lines: List<ReceiptFinalLine>,
    val savedOperations: Int,
    val changeSetId: String?,
    val reason: String?,
)

/**
 * A receipt an agent asks the person to review before anything is written (the «окно чека»,
 * dev_plan.md §12.19). It lives outside `Data.mdb`, in `<dataDirectory>/receipt-proposals/<id>.json`:
 * the running program shows it, the person corrects the budget items and decides, and the agent
 * reads the outcome back through `get_receipt_proposal`.
 */
data class ReceiptProposal(
    val id: String,
    val createdAt: Instant,
    val device: String,
    val clientRequestId: String,
    val merchant: String?,
    val date: LocalDate?,
    val currencyId: Long?,
    val accountFromId: Long?,
    /** The grand total printed on the receipt — the window compares it with the sum of the lines. */
    val total: BigDecimal?,
    val note: String?,
    /** Path to the receipt photo/scan on this machine, if the agent knows it — the window can show it. */
    val imagePath: String?,
    val lines: List<ReceiptLine>,
    val status: String,
    val resolution: ReceiptResolution?,
    val reviewDraft: ReceiptReviewDraft? = null,
    val cloudReceiptId: String? = null,
)

/**
 * Receipt proposals backed by the unified [InboxStore] (`<dataDirectory>/inbox.jsonl`), keeping the
 * existing proposal API so callers and tests work against one shared draft store.
 */
class ReceiptProposalStore(
    dataDirectory: File,
) {
    private val inbox = InboxStore(dataDirectory)
    private val learning = ReceiptLearningStore(dataDirectory)

    fun all(): List<ReceiptProposal> = inbox.readGroups().map { it.toProposal() }.sortedBy { it.createdAt }

    fun pending(): List<ReceiptProposal> = all().filter { it.status == RECEIPT_STATUS_PENDING }

    fun find(id: String): ReceiptProposal? = inbox.locked { findGroup(id)?.toProposal() }

    fun findByClientRequestId(clientRequestId: String): ReceiptProposal? =
        inbox.locked { findGroupByClientRequestId(clientRequestId)?.toProposal() }

    fun add(
        proposal: ReceiptProposal,
        dataset: Dataset? = null,
    ): ReceiptProposal = inbox.locked { upsertReceiptProposal(proposal, dataset = dataset) }

    /** Publish a new proposal without replacing any existing group, even on an id collision. */
    fun addNew(
        proposal: ReceiptProposal,
        dataset: Dataset? = null,
    ): ReceiptProposal = inbox.locked { upsertReceiptProposal(proposal, failOnDuplicateId = true, dataset = dataset) }

    fun newId(): String = UUID.randomUUID().toString()

    /** Save or clear an unfinished review. Only an existing pending proposal can be edited. */
    fun saveReviewDraft(
        id: String,
        draft: ReceiptReviewDraft?,
        dataset: Dataset? = null,
    ): ReceiptProposal = inbox.locked { updateReceiptDraft(id, draft, dataset) }

    /**
     * Takes a `receipt-proposals/<id>.json` brought from another machine (Android has no agent on the
     * phone, §12.19): stores it as pending. A proposal whose id is already here is returned as it is —
     * a re-import never reopens a decided receipt. `null` when [text] is not a proposal file.
     */
    fun import(text: String): ReceiptProposal? {
        val parsed =
            runCatching {
                ReceiptProposalCodec.decodeProposal(Json.parseToJsonElement(text).jsonObject)
            }.getOrNull() ?: return null
        return inbox.locked {
            findGroup(parsed.id)?.toProposal()
                ?: upsertReceiptProposal(parsed.copy(status = RECEIPT_STATUS_PENDING, resolution = null))
        }
    }

    /** Marks [proposal] saved with [resolution] and appends what was learned from it to [ReceiptLearningStore]. */
    fun complete(
        proposal: ReceiptProposal,
        resolution: ReceiptResolution,
        dataset: Dataset,
    ): ReceiptProposal {
        val saved =
            inbox.locked {
                if (findGroup(proposal.id) == null) upsertReceiptProposal(proposal, dataset = dataset)
                resolveReceiptGroup(proposal.id, RECEIPT_STATUS_SAVED, resolution)
            }
        learning.append(ReceiptFeedback.record(saved, dataset))
        return saved
    }

    fun reject(
        proposal: ReceiptProposal,
        reason: String?,
        dataset: Dataset,
        now: Instant = Instant.now(),
    ): ReceiptProposal {
        val resolution =
            ReceiptResolution(
                now,
                proposal.merchant,
                proposal.date,
                proposal.accountFromId,
                proposal.currencyId,
                emptyList(),
                0,
                null,
                reason,
            )
        val rejected =
            inbox.locked {
                if (findGroup(proposal.id) == null) upsertReceiptProposal(proposal, dataset = dataset)
                resolveReceiptGroup(proposal.id, RECEIPT_STATUS_REJECTED, resolution)
            }
        learning.append(ReceiptFeedback.record(rejected, dataset))
        return rejected
    }
}

/** Encodes [proposal] as a standalone shareable JSON proposal file (matching legacy import format). */
fun ReceiptProposalStore.exportJson(proposal: ReceiptProposal): String =
    ReceiptProposalCodec.encodeProposal(proposal).toString()

/** Possible duplicates, not proof: same nonblank merchant, date and printed total, excluding rejected receipts. */
fun ReceiptProposalStore.possibleDuplicates(proposal: ReceiptProposal): List<ReceiptProposal> {
    val merchant =
        (if (proposal.reviewDraft != null) proposal.reviewDraft.merchant else proposal.merchant)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    val date = if (proposal.reviewDraft != null) proposal.reviewDraft.date else proposal.date
    val total = proposal.total
    if (merchant == null || date == null || total == null) return emptyList()
    return all().filter { other ->
        val otherMerchant = if (other.reviewDraft != null) other.reviewDraft.merchant else other.merchant
        val otherDate = if (other.reviewDraft != null) other.reviewDraft.date else other.date
        other.id != proposal.id &&
            other.status != RECEIPT_STATUS_REJECTED &&
            otherMerchant?.trim()?.equals(merchant, ignoreCase = true) == true &&
            otherDate == date &&
            other.total?.compareTo(total) == 0
    }
}

/** What happened to one agent line (or one line the person added) once the person was done. */
enum class LineOutcomeKind { Confirmed, Corrected, Added, Removed }

data class LineOutcome(
    val kind: LineOutcomeKind,
    val text: String,
    val amount: BigDecimal,
    val agentBudgetItemId: Long?,
    val finalBudgetItemId: Long?,
)

/** Compares what the agent proposed with what the person saved (dev_plan.md §12.19, «обучающий слой»). */
object ReceiptFeedback {
    fun outcomes(p: ReceiptProposal): List<LineOutcome> {
        val r = p.resolution
        if (r == null || p.status == RECEIPT_STATUS_REJECTED) return emptyList()
        val result = ArrayList<LineOutcome>()
        val seen = HashSet<Int>()
        for (line in r.lines) {
            val origin = line.originIndex?.let { p.lines.getOrNull(it) }
            if (origin == null) {
                result += LineOutcome(LineOutcomeKind.Added, line.text, line.amount, null, line.budgetItemId)
            } else {
                seen += line.originIndex
                val kind =
                    if (origin.budgetItemId ==
                        line.budgetItemId
                    ) {
                        LineOutcomeKind.Confirmed
                    } else {
                        LineOutcomeKind.Corrected
                    }
                result += LineOutcome(kind, origin.text, line.amount, origin.budgetItemId, line.budgetItemId)
            }
        }
        p.lines.forEachIndexed { i, l ->
            if (i !in
                seen
            ) {
                result += LineOutcome(LineOutcomeKind.Removed, l.text, l.amount, l.budgetItemId, null)
            }
        }
        return result
    }

    fun record(
        p: ReceiptProposal,
        dataset: Dataset,
    ): JsonObject =
        buildJsonObject {
            val r = p.resolution
            put("at", (r?.resolvedAt ?: Instant.now()).toString())
            put("proposalId", p.id)
            put("device", p.device)
            put("merchant", r?.merchant ?: p.merchant)
            put("status", p.status)
            put("reason", r?.reason)
            put(
                "lines",
                JsonArray(
                    outcomes(p).map { o ->
                        buildJsonObject {
                            put("kind", o.kind.name.lowercase())
                            put("text", o.text)
                            put("amount", o.amount.toPlainString())
                            put("agentItemId", o.agentBudgetItemId)
                            put("agentItem", dataset.budgetItem(o.agentBudgetItemId)?.name)
                            put("finalItemId", o.finalBudgetItemId)
                            put("finalItem", dataset.budgetItem(o.finalBudgetItemId)?.name)
                        }
                    },
                ),
            )
        }
}

/** What the learning layer suggests for one receipt line text. */
data class ReceiptHint(
    val text: String,
    val budgetItemId: Long?,
    val budgetItemName: String?,
    val path: String?,
    /** How many earlier, person-approved lines back this suggestion. */
    val evidence: Int,
    /** Share of the evidence (corrections weigh double) that points at [budgetItemId], 0…1. */
    val confidence: Double,
    /**
     * What backs the suggestion: `exact` (the person chose for the same normalized text), `similar`
     * (for a line sharing words), `rule` (their own rule), `journal` (the item their earlier
     * operations file this product under), `dictionary` (a name match — their own entry or the
     * built-in vocabulary) or `none`.
     */
    val basis: String,
    /** The item the agent proposed earlier and the person changed away from, if that happened for this text. */
    val oftenCorrectedFrom: String?,
)

/**
 * The learning layer: `<dataDirectory>/receipt-learning.jsonl`, append-only, **outside `Data.mdb`**
 * (dev_plan.md §12.19). One line per resolved receipt with, for every line, what the agent proposed
 * and what the person finally chose. Only the person's final choices count as evidence.
 */
class ReceiptLearningStore(
    dataDirectory: File,
) {
    private val file = File(dataDirectory, "receipt-learning.jsonl")

    fun append(record: JsonObject) {
        file.parentFile.mkdirs()
        file.appendText(record.toString() + "\n")
    }

    private class Sample(
        val text: String,
        val merchant: String,
        val itemId: Long,
        val corrected: Boolean,
        val correctedFrom: String?,
    )

    private fun samples(): List<Sample> {
        if (!file.isFile) return emptyList()
        val out = ArrayList<Sample>()
        for (line in file.readLines()) {
            if (line.isNotBlank()) parseReceiptSamples(line, out)
        }
        return out
    }

    private fun parseReceiptSamples(
        line: String,
        out: MutableList<Sample>,
    ) {
        val o = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
        if (o["status"]?.jsonPrimitive?.contentOrNull != RECEIPT_STATUS_SAVED) return
        val merchant = normalize(o["merchant"]?.jsonPrimitive?.contentOrNull.orEmpty())
        for (l in o["lines"]?.jsonArray.orEmpty()) {
            val lo = l.jsonObject
            val kind = lo["kind"]?.jsonPrimitive?.contentOrNull
            val itemId = lo["finalItemId"]?.jsonPrimitive?.longOrNull
            if (kind != "removed" && itemId != null) {
                out +=
                    Sample(
                        normalize(lo["text"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                        merchant,
                        itemId,
                        kind == "corrected",
                        lo["agentItem"]?.jsonPrimitive?.contentOrNull,
                    )
            }
        }
    }

    fun hints(
        texts: List<String>,
        merchant: String?,
        dataset: Dataset,
    ): List<ReceiptHint> {
        val all = samples().filter { dataset.budgetItem(it.itemId)?.deleted == false }
        val shop = normalize(merchant.orEmpty())
        return texts.map { text -> hintForText(text, shop, all, dataset) }
    }

    private fun hintForText(
        text: String,
        shop: String,
        all: List<Sample>,
        dataset: Dataset,
    ): ReceiptHint {
        val (pool, basis) = findSamplePool(text, all)
        if (pool.isEmpty()) return ReceiptHint(text, null, null, null, 0, 0.0, "none", null)

        // A correction is a stronger signal than a confirmation; the same shop counts a bit more.
        fun weight(s: Sample) =
            (if (s.corrected) 2.0 else 1.0) *
                (if (sameShop(shop, s.merchant)) SAME_SHOP_WEIGHT else 1.0)

        val votes = pool.groupBy { it.itemId }.mapValues { (_, v) -> v.sumOf(::weight) }
        val best = votes.maxBy { it.value }
        val chosen = pool.filter { it.itemId == best.key }
        return ReceiptHint(
            text = text,
            budgetItemId = best.key,
            budgetItemName = dataset.budgetItem(best.key)?.name,
            path = budgetPath(dataset, best.key),
            evidence = chosen.size,
            confidence = best.value / votes.values.sum(),
            basis = basis,
            oftenCorrectedFrom =
                chosen
                    .filter { it.corrected }
                    .mapNotNull { it.correctedFrom }
                    .groupingBy { it }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key,
        )
    }

    private fun findSamplePool(
        text: String,
        all: List<Sample>,
    ): Pair<List<Sample>, String> {
        val key = normalize(text)
        val exact = if (key.isEmpty()) emptyList() else all.filter { it.text == key }
        val serbianKey = normalizeSerbian(text)
        val crossScript =
            if (serbianKey.isEmpty()) emptyList() else all.filter { normalizeSerbian(it.text) == serbianKey }
        return when {
            exact.isNotEmpty() -> exact to "exact"
            key.isEmpty() -> emptyList<Sample>() to "none"
            crossScript.isNotEmpty() -> crossScript to "exact"
            else ->
                all
                    .filter { similar(key, it.text) || similar(serbianKey, normalizeSerbian(it.text)) }
                    .let { it to if (it.isEmpty()) "none" else "similar" }
        }
    }

    private fun sameShop(
        shop: String,
        sampleMerchant: String,
    ): Boolean =
        shop.isNotEmpty() && (sampleMerchant == shop || normalizeSerbian(sampleMerchant) == normalizeSerbian(shop))

    companion object {
        private const val SAME_SHOP_WEIGHT = 1.5
        private const val MIN_TOKEN_SIMILARITY = 0.5
        private val serbianLatin =
            mapOf(
                'а' to "a",
                'б' to "b",
                'в' to "v",
                'г' to "g",
                'д' to "d",
                'ђ' to "đ",
                'е' to "e",
                'ж' to "ž",
                'з' to "z",
                'и' to "i",
                'ј' to "j",
                'к' to "k",
                'л' to "l",
                'љ' to "lj",
                'м' to "m",
                'н' to "n",
                'њ' to "nj",
                'о' to "o",
                'п' to "p",
                'р' to "r",
                'с' to "s",
                'т' to "t",
                'ћ' to "ć",
                'у' to "u",
                'ф' to "f",
                'х' to "h",
                'ц' to "c",
                'ч' to "č",
                'џ' to "dž",
                'ш' to "š",
            )

        internal fun normalizeSerbian(s: String): String =
            normalize(
                normalize(s)
                    .map {
                        serbianLatin[it]
                            ?: it.toString()
                    }.joinToString(""),
            )

        /** Lower-cases, drops punctuation and every token containing a digit (weights, prices, sizes). */
        fun normalize(s: String): String =
            java.text.Normalizer
                .normalize(
                    s.lowercase(),
                    java.text.Normalizer.Form.NFC,
                ).split(Regex("[^\\p{L}\\p{N}]+"))
                .filter { it.length >= 2 && it.none(Char::isDigit) }
                .joinToString(" ")

        private fun similar(
            a: String,
            b: String,
        ): Boolean {
            val ta = a.split(' ').toSet()
            val tb = b.split(' ').toSet()
            if (ta.isEmpty() || tb.isEmpty()) return false
            val common = ta.intersect(tb).size
            return common.toDouble() / (ta.size + tb.size - common) >= MIN_TOKEN_SIMILARITY
        }
    }
}

/** «Расход / Продукты / Еда» — the chain of names from the root down to the item. */
fun budgetPath(
    dataset: Dataset,
    id: Long?,
): String? {
    var item = dataset.budgetItem(id) ?: return null
    val names = ArrayList<String>()
    val seen = HashSet<Long>()
    while (seen.add(item.id)) {
        names += item.name ?: "?"
        item = dataset.budgetItem(item.parentId) ?: break
    }
    return names.asReversed().joinToString(" / ")
}
