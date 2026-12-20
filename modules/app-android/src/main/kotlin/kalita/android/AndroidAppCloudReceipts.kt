// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.sync.CloudReceiptCleanupResult
import kalita.sync.CloudReceiptInbox
import kalita.sync.CloudReceiptRetentionPolicy
import kalita.sync.CloudReceiptSettings
import kalita.sync.CloudReceiptSettingsStore
import kalita.sync.NextcloudClient
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

fun AndroidAppController.isNextcloudSession(): Boolean = activeNextcloudLocation != null

internal fun AndroidAppController.cloudReceiptSettings(): CloudReceiptSettings {
    val dir = activeNextcloudLocation?.dataDirectory ?: receiptDirectory()
    return CloudReceiptSettingsStore(dir).read()
}

internal suspend fun AndroidAppController.syncCloudReceiptSettings(): CloudReceiptSettings =
    withContext(ioDispatcher) {
        val loc = activeNextcloudLocation ?: return@withContext CloudReceiptSettings()
        val store = CloudReceiptSettingsStore(loc.dataDirectory)
        val client = NextcloudClient(loc.server, loc.loginName, loc.appPassword)
        try {
            store.sync(client, loc.remotePath)
        } catch (_: IOException) {
            store.read()
        }
    }

internal suspend fun AndroidAppController.setCloudRetentionPolicy(
    policy: CloudReceiptRetentionPolicy,
): CloudReceiptSettings =
    withContext(ioDispatcher) {
        val loc = activeNextcloudLocation ?: error("Nextcloud database is not open")
        val store = CloudReceiptSettingsStore(loc.dataDirectory)
        val client = NextcloudClient(loc.server, loc.loginName, loc.appPassword)
        try {
            store.pushPolicy(client, loc.remotePath, policy)
        } catch (_: IOException) {
            store.writePolicy(policy)
        }
    }

internal suspend fun AndroidAppController.loadCloudReceiptsOverview(): CloudReceiptsOverview =
    withContext(ioDispatcher) {
        val loc = activeNextcloudLocation ?: error("Nextcloud database is not open")
        val queue = CloudReceiptUploadQueue(File(loc.dataDirectory, "cloud-receipt-queue")).list()
        val settingsStore = CloudReceiptSettingsStore(loc.dataDirectory)
        val client = NextcloudClient(loc.server, loc.loginName, loc.appPassword)
        val inbox = CloudReceiptInbox(client, loc.remotePath, File(loc.dataDirectory, "cloud-receipts"))
        try {
            val syncedSettings =
                runCatching {
                    settingsStore.sync(
                        client,
                        loc.remotePath,
                    )
                }.getOrElse { settingsStore.read() }
            val pending = inbox.listPending()
            val processed = inbox.listProcessed()
            CloudReceiptsOverview(
                remoteInboxFolder = "/${inbox.pendingRoot}",
                pending = pending,
                processed = processed,
                queued = queue,
                settings = syncedSettings,
                cacheBytes = inbox.cacheSizeBytes(),
                online = true,
            )
        } catch (e: IOException) {
            CloudReceiptsOverview(
                remoteInboxFolder = "/${inbox.pendingRoot}",
                pending = emptyList(),
                processed = emptyList(),
                queued = queue,
                settings = settingsStore.read(),
                cacheBytes = inbox.cacheSizeBytes(),
                online = false,
                error = e.message ?: e.javaClass.simpleName,
            )
        }
    }

internal suspend fun AndroidAppController.deletePendingCloudReceipt(groupId: String): Boolean =
    withContext(ioDispatcher) {
        val loc = activeNextcloudLocation ?: error("Nextcloud database is not open")
        cloudInboxFor(loc).deletePendingGroup(groupId)
    }

internal suspend fun AndroidAppController.cleanupProcessedCloudReceipts(
    olderThanDays: Int?,
    deleteAll: Boolean,
): CloudReceiptCleanupResult =
    withContext(ioDispatcher) {
        val loc = activeNextcloudLocation ?: error("Nextcloud database is not open")
        cloudInboxFor(loc).cleanupProcessed(
            olderThanDays = olderThanDays,
            deleteAll = deleteAll,
            removeEmptyFoldersAndCache = true,
        )
    }
