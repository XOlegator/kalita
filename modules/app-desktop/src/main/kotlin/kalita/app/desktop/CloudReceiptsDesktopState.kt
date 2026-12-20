// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.AgentSession
import kalita.agent.api.CloudReceiptService
import kalita.agent.api.InboxDisplayNode
import kalita.agent.api.ReceiptProposal
import kalita.sync.AutoCleanupRecord
import kalita.sync.CloudReceiptGroup
import kalita.sync.CloudReceiptRetentionPolicy
import kalita.sync.CloudReceiptSettings
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlin.concurrent.thread

data class CloudReceiptsDesktopState(
    val enabled: Boolean,
    val online: Boolean,
    val error: String? = null,
    val pending: List<CloudReceiptGroup> = emptyList(),
    val processed: List<CloudReceiptGroup> = emptyList(),
    val cachedPaths: Map<String, List<File>> = emptyMap(),
    val policy: CloudReceiptRetentionPolicy = CloudReceiptRetentionPolicy.DAYS_30,
    val lastAutoCleanup: AutoCleanupRecord? = null,
    val localCachePath: File? = null,
    val cacheSizeBytes: Long = 0L,
    val pendingRoot: String = "",
)

data class CloudReceiptsDesktopSummary(
    val pendingCount: Int,
    val processedCount: Int,
    val processedBytes: Long,
    val policy: CloudReceiptRetentionPolicy,
    val online: Boolean,
    val pendingDates: List<String> = emptyList(),
    val error: String? = null,
)

fun AppController.isNextcloudSession(): Boolean = activeNextcloudLocation != null

fun AppController.cloudCacheRoot(): File? = currentDataDirectory?.let { AgentSession.defaultCloudCacheRoot(it) }

fun AppController.consumeCloudSummaryUpdated(): Boolean = cloudSummaryDirty.getAndSet(false)

internal fun fetchCloudSummary(
    service: CloudReceiptService,
    runAutoCleanup: Boolean,
): CloudReceiptsDesktopSummary {
    val localPolicy = service.settingsStore.read().retentionPolicy
    return try {
        var settings =
            runCatching { service.settingsStore.sync(service.client, service.locationInfo.remotePath) }
                .getOrElse { service.settingsStore.read() }
        if (runAutoCleanup) settings = runCloudAutoCleanupIfDue(service, settings)
        val pending = service.inbox.listPending()
        val processed = service.inbox.listProcessed()
        CloudReceiptsDesktopSummary(
            pendingCount = pending.size,
            processedCount = processed.size,
            processedBytes = processed.sumOf { it.totalBytes },
            policy = settings.retentionPolicy,
            online = true,
            pendingDates = pending.map { it.dateFolder }.distinct(),
        )
    } catch (e: IOException) {
        CloudReceiptsDesktopSummary(0, 0, 0L, localPolicy, false, error = e.message ?: e.javaClass.simpleName)
    } catch (e: IllegalStateException) {
        CloudReceiptsDesktopSummary(0, 0, 0L, localPolicy, false, error = e.message ?: e.javaClass.simpleName)
    }
}

internal fun buildCloudReceiptsState(service: CloudReceiptService): CloudReceiptsDesktopState {
    val localSettings = service.settingsStore.read()
    return try {
        val syncedSettings =
            runCatching { service.settingsStore.sync(service.client, service.locationInfo.remotePath) }
                .getOrDefault(localSettings)
        val pending = service.inbox.listPending()
        val processed = service.inbox.listProcessed()
        val cached = pending.associate { it.id to service.inbox.cachedPagesFor(it) }
        CloudReceiptsDesktopState(
            enabled = true,
            online = true,
            pending = pending,
            processed = processed,
            cachedPaths = cached,
            policy = syncedSettings.retentionPolicy,
            lastAutoCleanup = syncedSettings.lastAutoCleanup,
            localCachePath = service.cacheRoot,
            cacheSizeBytes = service.inbox.cacheSizeBytes(),
            pendingRoot = service.inbox.pendingRoot,
        )
    } catch (e: IOException) {
        offlineDesktopState(service, localSettings, e.message ?: e.javaClass.simpleName)
    } catch (e: IllegalStateException) {
        offlineDesktopState(service, localSettings, e.message ?: e.javaClass.simpleName)
    }
}

internal fun runCloudAutoCleanupIfDue(
    service: CloudReceiptService,
    settings: CloudReceiptSettings,
    today: LocalDate = LocalDate.now(),
): CloudReceiptSettings {
    val days = settings.retentionPolicy.days
    val todayText = today.toString()
    return if (days == null || settings.lastAutoCleanup?.date == todayText) {
        settings
    } else {
        val deleteAll = settings.retentionPolicy == CloudReceiptRetentionPolicy.DELETE_IMMEDIATELY
        val result =
            service.inbox.cleanupProcessed(
                olderThanDays = if (deleteAll) null else days,
                deleteAll = deleteAll,
                removeEmptyFoldersAndCache = true,
                today = today,
            )
        service.settingsStore.recordAutoCleanup(
            AutoCleanupRecord(date = todayText, deletedCount = result.deletedGroups, freedBytes = result.freedBytes),
        )
    }
}

internal fun resolveCloudReceiptId(
    service: CloudReceiptService,
    proposal: ReceiptProposal,
): String? =
    proposal.cloudReceiptId?.takeIf { it.isNotBlank() }
        ?: proposal.imagePath?.let { service.groupIdFromCachePath(it) }

internal fun AppController.collectCloudCandidatesForEntryIds(ids: List<String>): List<ReceiptProposal> {
    if (!isNextcloudSession() || ids.isEmpty()) return emptyList()
    val idSet = ids.toSet()
    val results = ArrayList<ReceiptProposal>()
    for (node in unifiedInbox()?.nodes.orEmpty()) {
        when (node) {
            is InboxDisplayNode.ReceiptGroup -> if (node.entryIds.any { it in idSet }) results += node.proposal
            is InboxDisplayNode.SingleEntry -> if (node.id in idSet) inboxEntryProposal(node.id)?.let(results::add)
        }
    }
    return results
}

internal fun AppController.autoProcessCompletedCloudTargets(candidates: List<ReceiptProposal>) {
    if (candidates.isEmpty() || !isNextcloudSession()) return
    val nodes = unifiedInbox()?.nodes.orEmpty()
    val pendingEntries = nodes.flatMapTo(HashSet()) { it.entryIds }
    val pendingGroups = nodes.filterIsInstance<InboxDisplayNode.ReceiptGroup>().mapTo(HashSet()) { it.groupId }
    for (proposal in candidates) {
        if (proposal.id !in pendingGroups && proposal.id !in pendingEntries) {
            autoProcessCloudReceiptAfterReview(proposal)
        }
    }
}

internal fun AppController.launchCloudWorker(
    name: String,
    block: () -> Unit,
) {
    lastCloudTaskThread.set(thread(isDaemon = true, name = name) { block() })
}

/** Test hook to wait for background cloud receipt sync or move tasks to finish deterministically. */
internal fun AppController.awaitCloudTasksForTest() {
    lastCloudTaskThread.getAndSet(null)?.join()
}
