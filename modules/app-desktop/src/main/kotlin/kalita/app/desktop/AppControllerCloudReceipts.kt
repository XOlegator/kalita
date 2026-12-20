// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.AgentSession
import kalita.agent.api.CloudReceiptService
import kalita.agent.api.ReceiptProposal
import kalita.sync.CloudReceiptCleanupResult
import kalita.sync.CloudReceiptGroup
import kalita.sync.CloudReceiptRetentionPolicy
import kalita.sync.CloudReceiptSettings
import kalita.sync.NextcloudLocationInfo
import java.io.File
import java.io.IOException

internal fun AppController.cloudReceiptService(): CloudReceiptService? {
    val (location, dir) = synchronized(this) { activeNextcloudLocation to currentDataDirectory }
    if (location == null || dir == null) return null
    val info = NextcloudLocationInfo(location.server, location.loginName, location.remotePath)
    return CloudReceiptService(
        locationInfo = info,
        appPassword = location.appPassword,
        cacheRoot = AgentSession.defaultCloudCacheRoot(dir),
        dataDirectory = dir,
    )
}

fun AppController.cloudReceiptsSummary(): CloudReceiptsDesktopSummary? = cloudSummaryState.get()

fun AppController.refreshCloudSummaryAsync(runAutoCleanup: Boolean = false) {
    val expectedLocation = synchronized(this) { activeNextcloudLocation } ?: return
    val service = cloudReceiptService() ?: return
    launchCloudWorker("kalita-cloud-summary") {
        val summary = fetchCloudSummary(service, runAutoCleanup)
        if (synchronized(this) { activeNextcloudLocation == expectedLocation }) {
            cloudSummaryState.set(summary)
            cloudSummaryDirty.set(true)
        }
    }
}

fun AppController.loadCloudReceiptsState(): CloudReceiptsDesktopState {
    val service = cloudReceiptService() ?: return CloudReceiptsDesktopState(enabled = false, online = false)
    val state = buildCloudReceiptsState(service)
    if (state.enabled) {
        cloudSummaryState.set(
            CloudReceiptsDesktopSummary(
                pendingCount = state.pending.size,
                processedCount = state.processed.size,
                processedBytes = state.processed.sumOf { it.totalBytes },
                policy = state.policy,
                online = state.online,
                pendingDates = state.pending.map { it.dateFolder }.distinct(),
                error = state.error,
            ),
        )
        cloudSummaryDirty.set(true)
    }
    return state
}

fun AppController.downloadCloudReceiptToCache(group: CloudReceiptGroup): List<File> {
    val service = cloudReceiptService() ?: return emptyList()
    return service.inbox.downloadToCache(group)
}

fun AppController.markCloudReceiptProcessed(groupId: String): Boolean {
    val service = cloudReceiptService() ?: return false
    val settings =
        runCatching { service.settingsStore.sync(service.client, service.locationInfo.remotePath) }
            .getOrElse { service.settingsStore.read() }
    val moved = service.inbox.moveToProcessed(groupId, settings.retentionPolicy)
    if (moved) {
        cloudSummaryState.set(fetchCloudSummary(service, runAutoCleanup = false))
        cloudSummaryDirty.set(true)
    }
    return moved
}

fun AppController.deletePendingCloudReceipt(groupId: String): Boolean {
    val service = cloudReceiptService() ?: return false
    val deleted = service.inbox.deletePendingGroup(groupId)
    if (deleted) {
        cloudSummaryState.set(fetchCloudSummary(service, runAutoCleanup = false))
        cloudSummaryDirty.set(true)
    }
    return deleted
}

fun AppController.setCloudRetentionPolicy(policy: CloudReceiptRetentionPolicy): CloudReceiptSettings {
    val service = cloudReceiptService() ?: return CloudReceiptSettings(retentionPolicy = policy)
    val saved = service.settingsStore.pushPolicy(service.client, service.locationInfo.remotePath, policy)
    val current = cloudSummaryState.get()
    if (current != null) {
        cloudSummaryState.set(current.copy(policy = saved.retentionPolicy))
        cloudSummaryDirty.set(true)
    }
    return saved
}

fun AppController.cleanupProcessedCloudReceipts(
    olderThanDays: Int?,
    deleteAll: Boolean,
    removeEmptyFoldersAndCache: Boolean,
): CloudReceiptCleanupResult? {
    val service = cloudReceiptService() ?: return null
    val result =
        service.inbox.cleanupProcessed(
            olderThanDays = olderThanDays,
            deleteAll = deleteAll,
            removeEmptyFoldersAndCache = removeEmptyFoldersAndCache,
        )
    cloudSummaryState.set(fetchCloudSummary(service, runAutoCleanup = false))
    cloudSummaryDirty.set(true)
    return result
}

internal fun AppController.autoProcessCloudReceiptAfterReview(proposal: ReceiptProposal) {
    val expectedLocation = synchronized(this) { activeNextcloudLocation }
    val service = cloudReceiptService()
    val groupId = if (expectedLocation != null && service != null) resolveCloudReceiptId(service, proposal) else null
    if (expectedLocation == null || service == null || groupId == null) return
    launchCloudWorker("kalita-cloud-move") {
        val policy =
            runCatching { service.settingsStore.sync(service.client, service.locationInfo.remotePath) }
                .getOrElse { service.settingsStore.read() }
                .retentionPolicy
        try {
            val ignored = service.inbox.moveToProcessed(groupId, policy)
            check(ignored || !ignored)
        } catch (_: IOException) {
        } catch (_: IllegalStateException) {
        }
        val summary = fetchCloudSummary(service, runAutoCleanup = false)
        if (synchronized(this) { activeNextcloudLocation == expectedLocation }) {
            cloudSummaryState.set(summary)
            cloudSummaryDirty.set(true)
        }
    }
}

internal fun offlineDesktopState(
    service: CloudReceiptService,
    settings: CloudReceiptSettings,
    error: String,
): CloudReceiptsDesktopState =
    CloudReceiptsDesktopState(
        enabled = true,
        online = false,
        error = error,
        policy = settings.retentionPolicy,
        lastAutoCleanup = settings.lastAutoCleanup,
        localCachePath = service.cacheRoot,
        cacheSizeBytes = service.inbox.cacheSizeBytes(),
        pendingRoot = service.inbox.pendingRoot,
    )
