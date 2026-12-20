// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kalita.presentation.CompanionCleanupStrings
import kalita.presentation.CompanionFormatStrings
import kalita.presentation.CompanionStrings
import kalita.presentation.Strings
import kalita.sync.CloudReceiptGroup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private class CloudReceiptsUiState {
    var overview by mutableStateOf<CloudReceiptsOverview?>(null)
    var selectedTab by mutableIntStateOf(0)
    var loading by mutableStateOf(true)
    var busy by mutableStateOf(false)
    var feedback by mutableStateOf<String?>(null)
    var confirmDeletePending by mutableStateOf<CloudReceiptGroup?>(null)
    var confirmDeleteAll by mutableStateOf(false)
}

@Composable
internal fun CloudReceiptsScreen(
    controller: AndroidAppController,
    onBack: () -> Unit,
) {
    val ui = remember { CloudReceiptsUiState() }
    val scope = rememberCoroutineScope()
    val reload: () -> Unit = {
        scope.launch {
            ui.loading = true
            ui.overview = runCatching { controller.loadCloudReceiptsOverview() }.getOrNull()
            ui.loading = false
        }
    }
    LaunchedEffect(Unit) { reload() }

    Column(modifier = Modifier.fillMaxSize()) {
        CloudReceiptsTopBar(ui.loading || ui.busy, onBack, reload)
        HorizontalDivider()
        val overview = ui.overview
        if (overview == null && ui.loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp))
            }
        } else if (overview != null) {
            CloudReceiptsTabBar(ui.selectedTab, overview.pending.size + overview.queued.size, overview.processed.size) {
                ui.selectedTab = it
            }
            CloudReceiptsListContent(controller, overview, ui, scope, reload)
        }
    }
    CloudReceiptsDialogs(controller, ui, scope, reload)
}

@Composable
private fun CloudReceiptsTopBar(
    busy: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("←") }
            Text(CompanionStrings.CLOUD_RECEIPTS_TITLE, style = MaterialTheme.typography.titleLarge)
        }
        TextButton(onClick = onRefresh, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("⟳", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun CloudReceiptsTabBar(
    selectedTab: Int,
    pendingCount: Int,
    processedCount: Int,
    onSelect: (Int) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        SegmentedButton(
            selected = selectedTab == 0,
            onClick = { onSelect(0) },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
        ) {
            Text(CompanionFormatStrings.tabPending(pendingCount), maxLines = 1)
        }
        SegmentedButton(
            selected = selectedTab == 1,
            onClick = { onSelect(1) },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
        ) {
            Text(CompanionFormatStrings.tabProcessed(processedCount), maxLines = 1)
        }
    }
}

@Composable
private fun CloudReceiptsListContent(
    controller: AndroidAppController,
    overview: CloudReceiptsOverview,
    ui: CloudReceiptsUiState,
    scope: CoroutineScope,
    reload: () -> Unit,
) {
    val activeList = if (ui.selectedTab == 0) overview.pending else overview.processed
    val grouped = remember(activeList) { activeList.groupBy { it.dateFolder }.toSortedMap(compareByDescending { it }) }
    val policyDays =
        overview.settings.retentionPolicy.days
            ?.takeIf { it > 0 }
    val today = LocalDate.now()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        cloudFeedbackAndQueueItems(controller, overview, ui, scope, reload)
        cloudReceiptGroupItems(
            CloudGroupListModel(activeList, grouped, overview, policyDays, today),
            ui,
        )
        item(key = "cleanup") {
            ProcessedCleanupCard(
                state = CleanupCardState(overview.processed, overview.settings.retentionPolicy, ui.busy),
                onSelectPolicy = { policy ->
                    runCloudAction(ui, scope, reload) { controller.setCloudRetentionPolicy(policy) }
                },
                onDeleteOlder = { days ->
                    runCleanupAction(
                        controller,
                        ui,
                        scope,
                        reload,
                        CleanupRequest(olderThanDays = days, deleteAll = false),
                    )
                },
                onRequestDeleteAll = { ui.confirmDeleteAll = true },
            )
        }
    }
}

private data class CloudGroupListModel(
    val activeList: List<CloudReceiptGroup>,
    val grouped: Map<String, List<CloudReceiptGroup>>,
    val overview: CloudReceiptsOverview,
    val policyDays: Int?,
    val today: LocalDate,
)

private data class CleanupRequest(
    val olderThanDays: Int?,
    val deleteAll: Boolean,
)

private fun androidx.compose.foundation.lazy.LazyListScope.cloudFeedbackAndQueueItems(
    controller: AndroidAppController,
    overview: CloudReceiptsOverview,
    ui: CloudReceiptsUiState,
    scope: CoroutineScope,
    reload: () -> Unit,
) {
    ui.feedback?.let { msg ->
        item(key = "feedback") {
            Text(msg, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        }
    }
    overview.error?.let { err ->
        item(key = "error") {
            Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (ui.selectedTab == 0 && overview.queued.isNotEmpty()) {
        item(key = "queue") {
            OfflineUploadQueueCard(overview.queued, overview.remoteInboxFolder, ui.busy) {
                runCloudAction(ui, scope, reload) { controller.flushCloudReceiptQueue() }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.cloudReceiptGroupItems(
    model: CloudGroupListModel,
    ui: CloudReceiptsUiState,
) {
    val overview = model.overview
    val policyDays = model.policyDays
    if (model.activeList.isEmpty() && (ui.selectedTab == 1 || overview.queued.isEmpty())) {
        item(key = "empty") {
            val emptyText =
                if (ui.selectedTab ==
                    0
                ) {
                    CompanionStrings.EMPTY_PENDING_CLOUD
                } else {
                    CompanionStrings.EMPTY_PROCESSED_CLOUD
                }
            Text(emptyText, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    for ((dateFolder, groups) in model.grouped) {
        item(key = "hdr-$dateFolder-${ui.selectedTab}") {
            DateGroupHeader(dateFolder, groups.size, overview.remoteInboxFolder, ui.selectedTab == 1)
        }
        items(groups, key = { "${ui.selectedTab}:${it.id}" }) { group ->
            val isCandidate =
                ui.selectedTab == 1 &&
                    policyDays != null &&
                    group.parsedDate?.let { ChronoUnit.DAYS.between(it, model.today) > policyDays } == true
            CloudReceiptCard(
                group = group,
                highlightCandidate = isCandidate,
                busy = ui.busy,
                onDelete =
                    if (ui.selectedTab == 0) {
                        { ui.confirmDeletePending = group }
                    } else {
                        null
                    },
            )
        }
    }
}

@Composable
private fun DateGroupHeader(
    dateFolder: String,
    count: Int,
    remoteInboxFolder: String,
    processed: Boolean,
) {
    val subPath = if (processed) "$remoteInboxFolder/processed/$dateFolder" else "$remoteInboxFolder/$dateFolder"
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "📁 $dateFolder · ${CompanionStrings.receiptsCount(count)}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            subPath.trimStart('/'),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CloudReceiptsDialogs(
    controller: AndroidAppController,
    ui: CloudReceiptsUiState,
    scope: CoroutineScope,
    reload: () -> Unit,
) {
    ui.confirmDeletePending?.let { target ->
        AlertDialog(
            onDismissRequest = { ui.confirmDeletePending = null },
            title = { Text(CompanionStrings.DELETE_PENDING_CONFIRM_TITLE) },
            text = { Text("${target.id}\n\n${CompanionStrings.DELETE_PENDING_CONFIRM_BODY}") },
            confirmButton = {
                TextButton(onClick = {
                    ui.confirmDeletePending = null
                    runCloudAction(ui, scope, reload) { controller.deletePendingCloudReceipt(target.id) }
                }) { Text(Strings.DELETE) }
            },
            dismissButton = { TextButton(onClick = { ui.confirmDeletePending = null }) { Text(Strings.CANCEL) } },
        )
    }
    if (ui.confirmDeleteAll) {
        val processed = ui.overview?.processed.orEmpty()
        val totalBytes = processed.sumOf { it.totalBytes }
        AlertDialog(
            onDismissRequest = { ui.confirmDeleteAll = false },
            title = { Text(CompanionStrings.CLEANUP_ALL_CONFIRM_TITLE) },
            text = {
                Text(
                    CompanionCleanupStrings.cleanupAllBody(
                        processed.size,
                        CompanionStrings.formatByteSize(totalBytes),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    ui.confirmDeleteAll = false
                    runCleanupAction(
                        controller,
                        ui,
                        scope,
                        reload,
                        CleanupRequest(olderThanDays = null, deleteAll = true),
                    )
                }) { Text(Strings.DELETE) }
            },
            dismissButton = { TextButton(onClick = { ui.confirmDeleteAll = false }) { Text(Strings.CANCEL) } },
        )
    }
}

private fun runCloudAction(
    ui: CloudReceiptsUiState,
    scope: CoroutineScope,
    reload: () -> Unit,
    block: suspend () -> Unit,
) {
    scope.launch {
        ui.busy = true
        runCatching { block() }.onFailure { ui.feedback = it.message }
        ui.busy = false
        reload()
    }
}

private fun runCleanupAction(
    controller: AndroidAppController,
    ui: CloudReceiptsUiState,
    scope: CoroutineScope,
    reload: () -> Unit,
    request: CleanupRequest,
) {
    scope.launch {
        ui.busy = true
        val result =
            runCatching {
                controller.cleanupProcessedCloudReceipts(request.olderThanDays, request.deleteAll)
            }.getOrNull()
        ui.busy = false
        if (result != null) {
            ui.feedback =
                CompanionCleanupStrings.cleanupDone(
                    result.deletedGroups,
                    CompanionStrings.formatByteSize(result.freedBytes),
                )
        }
        reload()
    }
}
