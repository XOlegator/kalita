// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.sync

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.LocalDateTime

/** Sidecar `.meta.json` stored next to `HH-MM-SS_rNN_p*.jpg` in `receipt-inbox/YYYY-MM-DD/`. */
data class CloudReceiptMeta(
    val receiptGroupId: String,
    val capturedAt: String,
    val device: String,
    val pages: List<String>,
    val accountHint: String? = null,
    val accountIdHint: Long? = null,
    val note: String? = null,
    val qrUrl: String? = null,
)

data class CloudReceiptPage(
    val fileName: String,
    val remotePath: String,
    val sizeBytes: Long,
    val etag: String?,
)

data class CloudReceiptGroup(
    val id: String,
    val dateFolder: String,
    val prefix: String,
    val processed: Boolean,
    val pages: List<CloudReceiptPage>,
    val metaPath: String?,
    val meta: CloudReceiptMeta?,
    val totalBytes: Long,
) {
    val parsedDate: LocalDate?
        get() = runCatching { LocalDate.parse(dateFolder) }.getOrNull()
}

data class CloudReceiptUploadFrame(
    val bytes: ByteArray,
    val extension: String = "jpg",
) {
    override fun equals(other: Any?): Boolean =
        this === other ||
            (other is CloudReceiptUploadFrame && extension == other.extension && bytes.contentEquals(other.bytes))

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + extension.hashCode()
}

data class CloudReceiptMetaInput(
    val device: String,
    val capturedAt: LocalDateTime = LocalDateTime.now(),
    val accountHint: String? = null,
    val accountIdHint: Long? = null,
    val note: String? = null,
    val qrUrl: String? = null,
)

data class CloudReceiptCleanupResult(
    val deletedGroups: Int,
    val deletedFiles: Int,
    val freedBytes: Long,
    val removedEmptyFolders: Int,
    val removedCacheFiles: Int,
)

internal data class CleanupOptions(
    val olderThanDays: Int?,
    val deleteAll: Boolean,
    val removeEmptyFoldersAndCache: Boolean,
    val today: LocalDate,
)

internal object CloudReceiptMetaJson {
    fun encode(meta: CloudReceiptMeta): String =
        buildJsonObject {
            put("receiptGroupId", meta.receiptGroupId)
            put("capturedAt", meta.capturedAt)
            put("device", meta.device)
            put("pages", JsonArray(meta.pages.map(::JsonPrimitive)))
            meta.accountHint?.let { put("accountHint", it) }
            meta.accountIdHint?.let { put("accountIdHint", it) }
            meta.note?.let { put("note", it) }
            meta.qrUrl?.let { put("qrUrl", it) }
        }.toString()

    fun decode(raw: String): CloudReceiptMeta? =
        try {
            val obj = Json.parseToJsonElement(raw).jsonObject
            val groupId = obj["receiptGroupId"]?.jsonPrimitive?.contentOrNull ?: return null
            val capturedAt = obj["capturedAt"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val device = obj["device"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val pages =
                obj["pages"]
                    ?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    .orEmpty()
            CloudReceiptMeta(
                receiptGroupId = groupId,
                capturedAt = capturedAt,
                device = device,
                pages = pages,
                accountHint = obj["accountHint"]?.jsonPrimitive?.contentOrNull,
                accountIdHint = obj["accountIdHint"]?.jsonPrimitive?.longOrNull,
                note = obj["note"]?.jsonPrimitive?.contentOrNull,
                qrUrl = obj["qrUrl"]?.jsonPrimitive?.contentOrNull,
            )
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
}
