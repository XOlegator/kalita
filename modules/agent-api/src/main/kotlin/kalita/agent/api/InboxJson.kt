// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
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
import java.time.LocalDateTime

internal object InboxJson {
    fun encodeEntry(e: InboxEntry): JsonObject =
        buildJsonObject {
            put("kind", "entry")
            put("id", e.id)
            put("createdAt", e.createdAt.toString())
            put("device", e.device)
            put("clientRequestId", e.clientRequestId)
            put("draft", OperationDraftJson.encode(e.draft))
            put("status", e.status)
            e.groupId?.let { put("groupId", it) }
            e.agentBudgetItemId?.let { put("agentBudgetItemId", it) }
            e.originIndex?.let { put("originIndex", it) }
            e.bankTx?.let { put("bankTx", encodeBankTx(it)) }
        }

    fun decodeEntry(o: JsonObject): InboxEntry =
        InboxEntry(
            id = o.getValue("id").jsonPrimitive.content,
            createdAt = Instant.parse(o.getValue("createdAt").jsonPrimitive.content),
            device = o.getValue("device").jsonPrimitive.content,
            clientRequestId = o.getValue("clientRequestId").jsonPrimitive.content,
            draft = OperationDraftJson.decode(o.getValue("draft").jsonObject),
            status = o.getValue("status").jsonPrimitive.content,
            groupId = o["groupId"]?.jsonPrimitive?.contentOrNull,
            agentBudgetItemId = o["agentBudgetItemId"]?.jsonPrimitive?.longOrNull,
            originIndex = o["originIndex"]?.jsonPrimitive?.intOrNull,
            bankTx = o["bankTx"]?.takeIf { it !is JsonNull }?.jsonObject?.let(::decodeBankTx),
        )

    fun encodeGroup(g: ReceiptGroupMeta): JsonObject =
        buildJsonObject {
            put("kind", "group")
            put("groupId", g.groupId)
            put("createdAt", g.createdAt.toString())
            put("device", g.device)
            put("clientRequestId", g.clientRequestId)
            put("merchant", g.merchant)
            put("date", g.date?.toString())
            put("currencyId", g.currencyId)
            put("accountFromId", g.accountFromId)
            put("total", g.total?.toPlainString())
            put("note", g.note)
            put("imagePath", g.imagePath)
            g.cloudReceiptId?.let { put("cloudReceiptId", it) }
            put("mergeByItem", g.mergeByItem)
            put("duplicateWarning", g.duplicateWarning)
            put("lines", ReceiptProposalCodec.encodeLines(g.lines))
            put("status", g.status)
            g.reviewDraft?.let { put("reviewDraft", ReceiptProposalCodec.encodeReviewDraft(it)) }
            g.resolution?.let { put("resolution", ReceiptProposalCodec.encodeResolution(it)) }
        }

    fun decodeGroup(o: JsonObject): ReceiptGroupMeta =
        ReceiptGroupMeta(
            groupId = o.getValue("groupId").jsonPrimitive.content,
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
            mergeByItem = o["mergeByItem"]?.jsonPrimitive?.booleanOrNull ?: true,
            duplicateWarning = o["duplicateWarning"]?.jsonPrimitive?.contentOrNull,
            lines = ReceiptProposalCodec.decodeLines(o.getValue("lines").jsonArray),
            status = o["status"]?.jsonPrimitive?.contentOrNull ?: RECEIPT_STATUS_PENDING,
            reviewDraft =
                o["reviewDraft"]
                    ?.takeIf { it !is JsonNull }
                    ?.jsonObject
                    ?.let(ReceiptProposalCodec::decodeReviewDraft),
            resolution =
                o["resolution"]
                    ?.takeIf { it !is JsonNull }
                    ?.jsonObject
                    ?.let(ReceiptProposalCodec::decodeResolution),
        )

    private fun encodeBankTx(tx: BankTxMeta): JsonObject =
        buildJsonObject {
            put("source", tx.source)
            put("externalId", tx.externalId)
            put("bankAccount", tx.bankAccount)
            put("postedAt", tx.postedAt.toString())
            put("operationAt", tx.operationAt?.toString())
            put("amount", tx.amount.toPlainString())
            put("currency", tx.currency)
            put("originalAmount", tx.originalAmount?.toPlainString())
            put("originalCurrency", tx.originalCurrency)
            put("description", tx.description)
            put("merchant", tx.merchant)
            put("mcc", tx.mcc)
        }

    private fun decodeBankTx(o: JsonObject): BankTxMeta =
        BankTxMeta(
            source = o.getValue("source").jsonPrimitive.content,
            externalId = o.getValue("externalId").jsonPrimitive.content,
            bankAccount = o.getValue("bankAccount").jsonPrimitive.content,
            postedAt = LocalDate.parse(o.getValue("postedAt").jsonPrimitive.content),
            operationAt = o["operationAt"]?.jsonPrimitive?.contentOrNull?.let(LocalDateTime::parse),
            amount = BigDecimal(o.getValue("amount").jsonPrimitive.content),
            currency = o.getValue("currency").jsonPrimitive.content,
            originalAmount = o["originalAmount"]?.jsonPrimitive?.contentOrNull?.let(::BigDecimal),
            originalCurrency = o["originalCurrency"]?.jsonPrimitive?.contentOrNull,
            description = o.getValue("description").jsonPrimitive.content,
            merchant = o["merchant"]?.jsonPrimitive?.contentOrNull,
            mcc = o["mcc"]?.jsonPrimitive?.contentOrNull,
        )
}
