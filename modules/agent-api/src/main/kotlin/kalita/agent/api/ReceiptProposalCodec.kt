// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

internal object ReceiptProposalCodec {
    fun encodeProposal(p: ReceiptProposal): JsonObject =
        buildJsonObject {
            put("id", p.id)
            put("createdAt", p.createdAt.toString())
            put("device", p.device)
            put("clientRequestId", p.clientRequestId)
            put("merchant", p.merchant)
            put("date", p.date?.toString())
            put("currencyId", p.currencyId)
            put("accountFromId", p.accountFromId)
            put("total", p.total?.toPlainString())
            put("note", p.note)
            put("imagePath", p.imagePath)
            p.cloudReceiptId?.let { put("cloudReceiptId", it) }
            put("lines", encodeLines(p.lines))
            put("status", p.status)
            p.reviewDraft?.let { put("reviewDraft", encodeReviewDraft(it)) }
            p.resolution?.let { put("resolution", encodeResolution(it)) }
        }

    fun decodeProposal(o: JsonObject): ReceiptProposal =
        ReceiptProposal(
            id = o.getValue("id").jsonPrimitive.content,
            createdAt = Instant.parse(o.getValue("createdAt").jsonPrimitive.content),
            device = o.getValue("device").jsonPrimitive.content,
            clientRequestId = o.getValue("clientRequestId").jsonPrimitive.content,
            merchant = o["merchant"]?.jsonPrimitive?.contentOrNull,
            date = o["date"]?.jsonPrimitive?.contentOrNull?.let(LocalDate::parse),
            currencyId = o["currencyId"]?.jsonPrimitive?.longOrNull,
            accountFromId = o["accountFromId"]?.jsonPrimitive?.longOrNull,
            total = o["total"]?.jsonPrimitive?.contentOrNull?.let(::BigDecimal),
            note = o["note"]?.jsonPrimitive?.contentOrNull,
            imagePath = o["imagePath"]?.jsonPrimitive?.contentOrNull,
            cloudReceiptId = o["cloudReceiptId"]?.jsonPrimitive?.contentOrNull,
            lines = decodeLines(o.getValue("lines").jsonArray),
            status = o.getValue("status").jsonPrimitive.content,
            reviewDraft = o["reviewDraft"]?.takeIf { it !is JsonNull }?.jsonObject?.let(::decodeReviewDraft),
            resolution = o["resolution"]?.takeIf { it !is JsonNull }?.jsonObject?.let(::decodeResolution),
        )

    fun encodeLines(lines: List<ReceiptLine>): JsonArray =
        JsonArray(
            lines.map { l ->
                buildJsonObject {
                    put("text", l.text)
                    put("amount", l.amount.toPlainString())
                    put("budgetItemId", l.budgetItemId)
                }
            },
        )

    fun decodeLines(array: JsonArray): List<ReceiptLine> =
        array.map {
            val l = it.jsonObject
            ReceiptLine(
                l.getValue("text").jsonPrimitive.content,
                BigDecimal(l.getValue("amount").jsonPrimitive.content),
                l["budgetItemId"]?.jsonPrimitive?.longOrNull,
            )
        }

    fun encodeReviewDraft(d: ReceiptReviewDraft): JsonObject =
        buildJsonObject {
            put("merchant", d.merchant)
            put("date", d.date?.toString())
            put("accountFromId", d.accountFromId)
            put("currencyId", d.currencyId)
            put("mergeByItem", d.mergeByItem)
            put("duplicateWarning", d.duplicateWarning)
            put(
                "rows",
                JsonArray(
                    d.rows.map { l ->
                        buildJsonObject {
                            put("text", l.text)
                            put("amount", l.amount?.toPlainString())
                            put("budgetItemId", l.budgetItemId)
                            put("originIndex", l.originIndex)
                        }
                    },
                ),
            )
        }

    fun decodeReviewDraft(d: JsonObject): ReceiptReviewDraft =
        ReceiptReviewDraft(
            merchant = d["merchant"]?.jsonPrimitive?.contentOrNull,
            date = d["date"]?.jsonPrimitive?.contentOrNull?.let(LocalDate::parse),
            accountFromId = d["accountFromId"]?.jsonPrimitive?.longOrNull,
            currencyId = d["currencyId"]?.jsonPrimitive?.longOrNull,
            mergeByItem =
                d
                    .getValue("mergeByItem")
                    .jsonPrimitive.content
                    .toBooleanStrict(),
            duplicateWarning = d["duplicateWarning"]?.jsonPrimitive?.contentOrNull,
            rows =
                d.getValue("rows").jsonArray.map {
                    val l = it.jsonObject
                    ReceiptReviewRow(
                        l.getValue("text").jsonPrimitive.content,
                        l["amount"]?.jsonPrimitive?.contentOrNull?.let(::BigDecimal),
                        l["budgetItemId"]?.jsonPrimitive?.longOrNull,
                        l["originIndex"]?.jsonPrimitive?.intOrNull,
                    )
                },
        )

    fun encodeResolution(r: ReceiptResolution): JsonObject =
        buildJsonObject {
            put("resolvedAt", r.resolvedAt.toString())
            put("merchant", r.merchant)
            put("date", r.date?.toString())
            put("accountFromId", r.accountFromId)
            put("currencyId", r.currencyId)
            put(
                "lines",
                JsonArray(
                    r.lines.map { l ->
                        buildJsonObject {
                            put("text", l.text)
                            put("amount", l.amount.toPlainString())
                            put("budgetItemId", l.budgetItemId)
                            put("originIndex", l.originIndex)
                        }
                    },
                ),
            )
            put("savedOperations", r.savedOperations)
            put("changeSetId", r.changeSetId)
            put("reason", r.reason)
        }

    fun decodeResolution(r: JsonObject): ReceiptResolution =
        ReceiptResolution(
            resolvedAt = Instant.parse(r.getValue("resolvedAt").jsonPrimitive.content),
            merchant = r["merchant"]?.jsonPrimitive?.contentOrNull,
            date = r["date"]?.jsonPrimitive?.contentOrNull?.let(LocalDate::parse),
            accountFromId = r["accountFromId"]?.jsonPrimitive?.longOrNull,
            currencyId = r["currencyId"]?.jsonPrimitive?.longOrNull,
            lines =
                r.getValue("lines").jsonArray.map {
                    val l = it.jsonObject
                    ReceiptFinalLine(
                        l.getValue("text").jsonPrimitive.content,
                        BigDecimal(l.getValue("amount").jsonPrimitive.content),
                        l["budgetItemId"]?.jsonPrimitive?.longOrNull,
                        l["originIndex"]?.jsonPrimitive?.intOrNull,
                    )
                },
            savedOperations =
                r
                    .getValue("savedOperations")
                    .jsonPrimitive.content
                    .toInt(),
            changeSetId = r["changeSetId"]?.jsonPrimitive?.contentOrNull,
            reason = r["reason"]?.jsonPrimitive?.contentOrNull,
        )
}
