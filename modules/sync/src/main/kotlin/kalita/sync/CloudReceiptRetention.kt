// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.sync

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant

private const val POLICY_DAYS_7 = 7
private const val POLICY_DAYS_30 = 30
private const val POLICY_DAYS_90 = 90

/**
 * Retention policy for processed cloud receipts in `receipt-inbox/processed/` (dev_plan.md §CR).
 * Stored locally in `<dataDirectory>/cloud-receipt-settings.json` and synced with
 * `<remoteFolder>/Data.kalita/cloud-receipt-settings.json` on Nextcloud.
 */
enum class CloudReceiptRetentionPolicy(
    val id: String,
    val days: Int?,
) {
    DELETE_IMMEDIATELY("delete_immediately", 0),
    DAYS_7("7_days", POLICY_DAYS_7),
    DAYS_30("30_days", POLICY_DAYS_30),
    DAYS_90("90_days", POLICY_DAYS_90),
    MANUAL_ONLY("manual_only", null),
    ;

    companion object {
        fun fromId(id: String?): CloudReceiptRetentionPolicy = entries.firstOrNull { it.id == id } ?: DAYS_30
    }
}

data class AutoCleanupRecord(
    val date: String,
    val deletedCount: Int,
    val freedBytes: Long,
)

data class CloudReceiptSettings(
    val retentionPolicy: CloudReceiptRetentionPolicy = CloudReceiptRetentionPolicy.DAYS_30,
    val updatedAt: String = "",
    val lastAutoCleanup: AutoCleanupRecord? = null,
)

class CloudReceiptSettingsStore(
    private val dataDirectory: File,
) {
    private val file: File get() = File(dataDirectory, LOCAL_FILE_NAME)

    fun read(): CloudReceiptSettings =
        if (!file.isFile) {
            CloudReceiptSettings()
        } else {
            parseSettings(runCatching { file.readText(Charsets.UTF_8) }.getOrNull())
        }

    fun writePolicy(
        policy: CloudReceiptRetentionPolicy,
        now: Instant = Instant.now(),
    ): CloudReceiptSettings {
        val updated =
            read().copy(
                retentionPolicy = policy,
                updatedAt = now.toString(),
            )
        writeLocal(updated)
        return updated
    }

    fun recordAutoCleanup(record: AutoCleanupRecord): CloudReceiptSettings {
        val updated = read().copy(lastAutoCleanup = record)
        writeLocal(updated)
        return updated
    }

    /**
     * Pulls `<remoteFolder>/Data.kalita/cloud-receipt-settings.json` and merges by `updatedAt`
     * timestamp (last-write-wins). If the local copy is newer, pushes it back to Nextcloud.
     */
    fun sync(
        client: NextcloudClient,
        dbRemotePath: String,
    ): CloudReceiptSettings {
        val local = read()
        val remotePath = remoteSettingsPath(dbRemotePath)
        val remoteFile = client.get(remotePath)
        val remote = remoteFile?.let { parseSettings(it.bytes.toString(Charsets.UTF_8)) }
        val chosen = resolveLatestSettings(local, remote)
        if (chosen != local) {
            writeLocal(chosen)
        }
        if (remoteFile == null || chosen.updatedAt != remote?.updatedAt) {
            uploadSettings(client, dbRemotePath, remotePath, chosen, remoteFile?.etag)
        }
        return chosen
    }

    fun pushPolicy(
        client: NextcloudClient,
        dbRemotePath: String,
        policy: CloudReceiptRetentionPolicy,
        now: Instant = Instant.now(),
    ): CloudReceiptSettings {
        val updated = writePolicy(policy, now)
        val remotePath = remoteSettingsPath(dbRemotePath)
        val currentEtag = client.stat(remotePath)?.etag
        uploadSettings(client, dbRemotePath, remotePath, updated, currentEtag)
        return updated
    }

    private fun uploadSettings(
        client: NextcloudClient,
        dbRemotePath: String,
        remotePath: String,
        settings: CloudReceiptSettings,
        etag: String?,
    ) {
        val folder = remoteKalitaDataFolder(dbRemotePath)
        client.ensureFolder(folder)
        val payload = encodeSharedJson(settings).toByteArray(Charsets.UTF_8)
        val result =
            if (etag != null) {
                client.put(remotePath, payload, etag)
            } else {
                client.putIfAbsent(remotePath, payload)
            }
        if (result is NextcloudPutResult.PreconditionFailed) {
            val latest = client.get(remotePath) ?: return
            client.put(remotePath, payload, latest.etag)
        }
    }

    private fun writeLocal(settings: CloudReceiptSettings) {
        dataDirectory.mkdirs()
        val tmp = File(dataDirectory, "$LOCAL_FILE_NAME.tmp")
        tmp.writeText(encodeLocalJson(settings), Charsets.UTF_8)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        private const val LOCAL_FILE_NAME = "cloud-receipt-settings.json"
        private const val SHARED_FILE_NAME = "cloud-receipt-settings.json"

        fun remoteKalitaDataFolder(dbRemotePath: String): String {
            val parent =
                dbRemotePath
                    .trim('/')
                    .substringBeforeLast('/', "")
            return if (parent.isEmpty()) "Data.kalita" else "$parent/Data.kalita"
        }

        private fun remoteSettingsPath(dbRemotePath: String): String =
            "${remoteKalitaDataFolder(dbRemotePath)}/$SHARED_FILE_NAME"
    }
}

private fun resolveLatestSettings(
    local: CloudReceiptSettings,
    remote: CloudReceiptSettings?,
): CloudReceiptSettings =
    when {
        remote == null -> local
        local.updatedAt.isBlank() && remote.updatedAt.isNotBlank() ->
            local.copy(retentionPolicy = remote.retentionPolicy, updatedAt = remote.updatedAt)
        remote.updatedAt > local.updatedAt ->
            local.copy(retentionPolicy = remote.retentionPolicy, updatedAt = remote.updatedAt)
        else -> local
    }

private fun parseSettings(raw: String?): CloudReceiptSettings {
    if (raw.isNullOrBlank()) return CloudReceiptSettings()
    return try {
        val obj = Json.parseToJsonElement(raw).jsonObject
        val policy = CloudReceiptRetentionPolicy.fromId(obj["retentionPolicy"]?.jsonPrimitive?.contentOrNull)
        val updatedAt = obj["updatedAt"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val lastCleanup = parseAutoCleanup(obj["lastAutoCleanup"] as? JsonObject)
        CloudReceiptSettings(policy, updatedAt, lastCleanup)
    } catch (_: SerializationException) {
        CloudReceiptSettings()
    } catch (_: IllegalArgumentException) {
        CloudReceiptSettings()
    }
}

private fun parseAutoCleanup(obj: JsonObject?): AutoCleanupRecord? {
    val date = obj?.get("date")?.jsonPrimitive?.contentOrNull ?: return null
    val count = obj["deletedCount"]?.jsonPrimitive?.intOrNull ?: 0
    val bytes = obj["freedBytes"]?.jsonPrimitive?.longOrNull ?: 0L
    return AutoCleanupRecord(date, count, bytes)
}

private fun encodeSharedJson(settings: CloudReceiptSettings): String =
    buildJsonObject {
        put("retentionPolicy", settings.retentionPolicy.id)
        put("updatedAt", settings.updatedAt.ifBlank { Instant.now().toString() })
    }.toString()

private fun encodeLocalJson(settings: CloudReceiptSettings): String =
    buildJsonObject {
        put("retentionPolicy", settings.retentionPolicy.id)
        put("updatedAt", settings.updatedAt)
        settings.lastAutoCleanup?.let { rec ->
            put(
                "lastAutoCleanup",
                buildJsonObject {
                    put("date", rec.date)
                    put("deletedCount", rec.deletedCount)
                    put("freedBytes", rec.freedBytes)
                },
            )
        }
    }.toString()

internal fun runCatchingIoSettings(block: () -> CloudReceiptSettings): CloudReceiptSettings? =
    try {
        block()
    } catch (_: IOException) {
        null
    }
