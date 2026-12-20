// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.platform.SecretStore
import kalita.sync.CloudReceiptGroup
import kalita.sync.CloudReceiptInbox
import kalita.sync.CloudReceiptRetentionPolicy
import kalita.sync.CloudReceiptSettingsStore
import kalita.sync.NextcloudClient
import kalita.sync.NextcloudLocationInfo
import kalita.sync.NextcloudLocationInfoStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException

/**
 * Connects [AgentSession] (or any shell holding Nextcloud location + credentials) to the
 * `receipt-inbox/` folder in Nextcloud without touching `Data.mdb`.
 */
class CloudReceiptService(
    val locationInfo: NextcloudLocationInfo,
    appPassword: String,
    val cacheRoot: File,
    val dataDirectory: File,
) {
    val client: NextcloudClient = NextcloudClient(locationInfo.server, locationInfo.loginName, appPassword)
    val inbox: CloudReceiptInbox = CloudReceiptInbox(client, locationInfo.remotePath, cacheRoot)
    val settingsStore: CloudReceiptSettingsStore = CloudReceiptSettingsStore(dataDirectory)

    fun groupIdFromCachePath(path: String): String? = inbox.groupIdFromCachePath(path)

    fun contextJson(): JsonObject {
        val localPolicy = settingsStore.read().retentionPolicy
        return try {
            val synced = runCatching { settingsStore.sync(client, locationInfo.remotePath) }.getOrNull()
            val policy = synced?.retentionPolicy ?: localPolicy
            val pending = inbox.listPending()
            val processed = inbox.listProcessed()
            buildJsonObject {
                put("enabled", true)
                put("online", true)
                put("folder", "receipt-inbox")
                put("remotePath", "/${inbox.pendingRoot}")
                put(
                    "structure",
                    "receipt-inbox/YYYY-MM-DD/HH-MM-SS_rNN_p1.jpg + HH-MM-SS_rNN.meta.json; processed/YYYY-MM-DD/",
                )
                put("pendingCount", pending.size)
                put("pendingDates", JsonArray(pending.map { it.dateFolder }.distinct().map(::JsonPrimitive)))
                put("processedCount", processed.size)
                put("processedBytes", processed.sumOf { it.totalBytes })
                put("retentionPolicy", policy.id)
                put("localCachePath", cacheRoot.absolutePath)
            }
        } catch (e: IOException) {
            buildJsonObject {
                put("enabled", true)
                put("online", false)
                put("folder", "receipt-inbox")
                put("remotePath", "/${inbox.pendingRoot}")
                put("retentionPolicy", localPolicy.id)
                put("localCachePath", cacheRoot.absolutePath)
                put("error", e.message ?: e.javaClass.simpleName)
            }
        }
    }

    companion object {
        private const val ENV_PASSWORD = "KALITA_NEXTCLOUD_PASSWORD"

        fun fromSession(session: AgentSession): CloudReceiptService? =
            fromDirectory(session.dataDirectory, session.secretStore, session.cloudCacheRoot)

        fun fromDirectory(
            dataDirectory: File,
            secretStore: SecretStore,
            cloudCacheRoot: File,
        ): CloudReceiptService? {
            val info = NextcloudLocationInfoStore.read(dataDirectory) ?: return null
            val secretKey = "nextcloud|${info.server}|${info.loginName}"
            val password = secretStore.get(secretKey) ?: System.getenv(ENV_PASSWORD)?.takeIf { it.isNotBlank() }
            return password?.let { CloudReceiptService(info, it, cloudCacheRoot, dataDirectory) }
        }
    }
}

class ListCloudReceiptsTool(
    private val session: AgentSession,
) {
    fun execute(includeProcessed: Boolean = false): JsonObject {
        val service =
            CloudReceiptService.fromSession(session)
                ?: return cloudUnavailableError(session)
        return try {
            val pending = service.inbox.listPending()
            val processed = if (includeProcessed) service.inbox.listProcessed() else emptyList()
            buildJsonObject {
                put("ok", true)
                put("remotePath", "/${service.inbox.pendingRoot}")
                put("localCachePath", service.cacheRoot.absolutePath)
                put("pending", JsonArray(pending.map { encodeGroup(service, it) }))
                if (includeProcessed) {
                    put("processed", JsonArray(processed.map { encodeGroup(service, it) }))
                }
            }
        } catch (e: IOException) {
            errorResult("Nextcloud request failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

class FetchCloudReceiptTool(
    private val session: AgentSession,
) {
    fun execute(groupId: String): JsonObject {
        val service = CloudReceiptService.fromSession(session) ?: return cloudUnavailableError(session)
        return try {
            val group = (service.inbox.listPending() + service.inbox.listProcessed()).firstOrNull { it.id == groupId }
            if (group == null) {
                errorResult("no such cloud receipt: $groupId")
            } else {
                val localFiles = service.inbox.downloadToCache(group)
                val suggestedAccountId =
                    group.meta?.accountIdHint
                        ?: group.meta?.accountHint?.let { hint ->
                            session.dataset.accounts
                                .firstOrNull { !it.deleted && it.name.equals(hint, ignoreCase = true) }
                                ?.id
                        }
                buildJsonObject {
                    put("ok", true)
                    put("groupId", group.id)
                    put("date", group.dateFolder)
                    put("processed", group.processed)
                    put("files", JsonArray(localFiles.map { JsonPrimitive(it.absolutePath) }))
                    localFiles.firstOrNull()?.let { put("imagePath", it.absolutePath) }
                    suggestedAccountId?.let { put("suggestedAccountId", it) }
                    put("meta", encodeMeta(group))
                }
            }
        } catch (e: IOException) {
            errorResult("Failed to fetch cloud receipt: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

class MarkCloudReceiptProcessedTool(
    private val session: AgentSession,
) {
    fun execute(groupId: String): JsonObject {
        val service =
            CloudReceiptService.fromSession(session)
                ?: return cloudUnavailableError(session)
        return try {
            val settings =
                runCatching { service.settingsStore.sync(service.client, service.locationInfo.remotePath) }
                    .getOrElse { service.settingsStore.read() }
            val moved = service.inbox.moveToProcessed(groupId, settings.retentionPolicy)
            if (!moved) {
                errorResult("no such pending cloud receipt: $groupId")
            } else {
                val action =
                    if (settings.retentionPolicy == CloudReceiptRetentionPolicy.DELETE_IMMEDIATELY) {
                        "deleted"
                    } else {
                        "moved_to_processed"
                    }
                buildJsonObject {
                    put("ok", true)
                    put("groupId", groupId)
                    put("action", action)
                    put("retentionPolicy", settings.retentionPolicy.id)
                }
            }
        } catch (e: IOException) {
            errorResult("Failed to mark cloud receipt processed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

class CleanupCloudReceiptsTool(
    private val session: AgentSession,
) {
    fun execute(
        olderThanDays: Int? = null,
        deleteAll: Boolean = false,
        removeEmptyFoldersAndCache: Boolean = true,
    ): JsonObject {
        val service =
            CloudReceiptService.fromSession(session)
                ?: return cloudUnavailableError(session)
        return try {
            val policyDays =
                service.settingsStore
                    .read()
                    .retentionPolicy.days
            val effectiveDays = olderThanDays ?: policyDays?.takeIf { it > 0 }
            val res =
                service.inbox.cleanupProcessed(
                    olderThanDays = effectiveDays,
                    deleteAll = deleteAll,
                    removeEmptyFoldersAndCache = removeEmptyFoldersAndCache,
                )
            buildJsonObject {
                put("ok", true)
                put("deletedGroups", res.deletedGroups)
                put("deletedFiles", res.deletedFiles)
                put("freedBytes", res.freedBytes)
                put("removedEmptyFolders", res.removedEmptyFolders)
                put("removedCacheFiles", res.removedCacheFiles)
            }
        } catch (e: IOException) {
            errorResult("Failed to clean up processed cloud receipts: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

private fun cloudUnavailableError(session: AgentSession): JsonObject =
    if (NextcloudLocationInfoStore.read(session.dataDirectory) == null) {
        errorResult("cloud receipt inbox is only available for Nextcloud databases")
    } else {
        errorResult(
            "Nextcloud credentials are not available in SecretStore or KALITA_NEXTCLOUD_PASSWORD",
        )
    }

private fun encodeGroup(
    service: CloudReceiptService,
    group: CloudReceiptGroup,
): JsonObject {
    val cachedFiles = service.inbox.cachedPagesFor(group).associateBy { it.name }
    return buildJsonObject {
        put("groupId", group.id)
        put("date", group.dateFolder)
        put("prefix", group.prefix)
        put("processed", group.processed)
        put("totalBytes", group.totalBytes)
        put(
            "pages",
            JsonArray(
                group.pages.map { p ->
                    buildJsonObject {
                        put("fileName", p.fileName)
                        put("sizeBytes", p.sizeBytes)
                        cachedFiles[p.fileName]?.let { put("cachedPath", it.absolutePath) }
                    }
                },
            ),
        )
        put("meta", encodeMeta(group))
    }
}

private fun encodeMeta(group: CloudReceiptGroup): JsonObject =
    buildJsonObject {
        val m = group.meta
        if (m != null) {
            put("capturedAt", m.capturedAt)
            put("device", m.device)
            m.accountHint?.let { put("accountHint", it) }
            m.accountIdHint?.let { put("accountIdHint", it) }
            m.note?.let { put("note", it) }
            m.qrUrl?.let { put("qrUrl", it) }
        }
    }
