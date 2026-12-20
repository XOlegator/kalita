// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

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
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

enum class CloudCaptureMode {
    CLOUD,
    RECOGNIZE,
}

sealed interface CloudSaveOutcome {
    data class Uploaded(
        val group: kalita.sync.CloudReceiptGroup,
    ) : CloudSaveOutcome

    data class Queued(
        val item: QueuedCloudReceipt,
        val reason: String?,
    ) : CloudSaveOutcome
}

data class CloudReceiptsOverview(
    val remoteInboxFolder: String,
    val pending: List<kalita.sync.CloudReceiptGroup>,
    val processed: List<kalita.sync.CloudReceiptGroup>,
    val queued: List<QueuedCloudReceipt>,
    val settings: kalita.sync.CloudReceiptSettings,
    val cacheBytes: Long,
    val online: Boolean,
    val error: String? = null,
)

internal class CloudCapturePreferenceStore(
    private val filesDir: File,
) {
    private val file: File get() = File(filesDir, "cloud-receipt-prefs.json")

    fun rememberedMode(): CloudCaptureMode? {
        if (!file.isFile) return null
        return try {
            val obj = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
            val raw = obj["rememberedMode"]?.jsonPrimitive?.contentOrNull
            CloudCaptureMode.entries.firstOrNull { it.name == raw }
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun setRememberedMode(mode: CloudCaptureMode?) {
        filesDir.mkdirs()
        if (mode == null) {
            file.delete()
            return
        }
        val tmp = File(filesDir, "cloud-receipt-prefs.json.tmp")
        tmp.writeText(buildJsonObject { put("rememberedMode", mode.name) }.toString(), Charsets.UTF_8)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}

data class QueuedCloudReceipt(
    val id: String,
    val capturedAt: String,
    val device: String,
    val accountHint: String?,
    val accountIdHint: Long?,
    val note: String?,
    val frameFiles: List<File>,
    val totalBytes: Long,
    val lastError: String?,
)

internal data class NewCloudReceiptUpload(
    val capturedAt: String,
    val device: String,
    val accountHint: String?,
    val accountIdHint: Long?,
    val note: String?,
    val frames: List<Pair<ByteArray, String>>,
)

/**
 * Persistent local queue of cloud receipt photo groups waiting to upload to `receipt-inbox/`
 * when offline or after a transient network error.
 */
internal class CloudReceiptUploadQueue(
    private val queueDir: File,
) {
    fun list(): List<QueuedCloudReceipt> {
        if (!queueDir.isDirectory) return emptyList()
        return queueDir
            .listFiles { f -> f.isDirectory }
            .orEmpty()
            .mapNotNull(::readEntry)
            .sortedByDescending { it.capturedAt }
    }

    fun enqueue(upload: NewCloudReceiptUpload): QueuedCloudReceipt {
        val id = UUID.randomUUID().toString()
        val entryDir = File(queueDir, id).apply { mkdirs() }
        val savedFiles =
            upload.frames.mapIndexed { idx, (bytes, ext) ->
                val cleanExt = ext.trimStart('.').ifBlank { "jpg" }
                val f = File(entryDir, "p${idx + 1}.$cleanExt")
                f.writeBytes(bytes)
                f
            }
        val totalBytes = savedFiles.sumOf { it.length() }
        val entry =
            QueuedCloudReceipt(
                id = id,
                capturedAt = upload.capturedAt,
                device = upload.device,
                accountHint = upload.accountHint,
                accountIdHint = upload.accountIdHint,
                note = upload.note,
                frameFiles = savedFiles,
                totalBytes = totalBytes,
                lastError = null,
            )
        writeMeta(entryDir, entry)
        return entry
    }

    fun updateError(
        id: String,
        error: String?,
    ) {
        val entryDir = File(queueDir, id)
        val current = readEntry(entryDir) ?: return
        writeMeta(entryDir, current.copy(lastError = error))
    }

    fun remove(id: String) {
        val entryDir = File(queueDir, id)
        if (entryDir.exists()) entryDir.deleteRecursively()
    }

    private fun readEntry(entryDir: File): QueuedCloudReceipt? {
        val metaFile = File(entryDir, "meta.json")
        return if (!metaFile.isFile) {
            null
        } else {
            try {
                val obj = Json.parseToJsonElement(metaFile.readText(Charsets.UTF_8)).jsonObject
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: entryDir.name
                val capturedAt = obj["capturedAt"]?.jsonPrimitive?.contentOrNull
                val frameNames = obj["frames"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                val files = frameNames.map { File(entryDir, it) }.filter { it.isFile }
                if (capturedAt == null || files.isEmpty()) {
                    null
                } else {
                    QueuedCloudReceipt(
                        id = id,
                        capturedAt = capturedAt,
                        device = obj["device"]?.jsonPrimitive?.contentOrNull ?: "android",
                        accountHint = obj["accountHint"]?.jsonPrimitive?.contentOrNull,
                        accountIdHint = obj["accountIdHint"]?.jsonPrimitive?.longOrNull,
                        note = obj["note"]?.jsonPrimitive?.contentOrNull,
                        frameFiles = files,
                        totalBytes = files.sumOf { it.length() },
                        lastError = obj["lastError"]?.jsonPrimitive?.contentOrNull,
                    )
                }
            } catch (_: IOException) {
                null
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    private fun writeMeta(
        entryDir: File,
        entry: QueuedCloudReceipt,
    ) {
        val json =
            buildJsonObject {
                put("id", entry.id)
                put("capturedAt", entry.capturedAt)
                put("device", entry.device)
                put("frames", JsonArray(entry.frameFiles.map { JsonPrimitive(it.name) }))
                entry.accountHint?.let { put("accountHint", it) }
                entry.accountIdHint?.let { put("accountIdHint", it) }
                entry.note?.let { put("note", it) }
                entry.lastError?.let { put("lastError", it) }
            }.toString()
        val tmp = File(entryDir, "meta.json.tmp")
        tmp.writeText(json, Charsets.UTF_8)
        Files.move(
            tmp.toPath(),
            File(entryDir, "meta.json").toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }
}
