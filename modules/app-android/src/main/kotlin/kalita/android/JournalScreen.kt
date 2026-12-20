// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kalita.core.Dataset
import kalita.core.JournalRow
import kalita.presentation.AndroidScreenStrings
import kalita.presentation.JournalState
import kalita.presentation.Strings
import kalita.storage.api.SyncStatus

private const val OLDER_ROWS_PAGE_SIZE = 50
private const val SCROLL_PREFETCH_THRESHOLD = 3
private const val DOT_GRID_STEP_DP = 16
private const val DOT_RADIUS_DP = 0.4f
private const val DOT_ALPHA = 0.06f
private const val JOURNAL_DARK_BG_ARGB = 0xFF24272CL

internal data class JournalScreenState(
    val dataset: Dataset,
    val journalState: JournalState,
    val chips: JournalChipSelection,
    val readOnly: Boolean,
    val syncStatus: SyncStatus?,
    val syncing: Boolean,
    val pendingInboxCount: Int,
    val scrollToOperationId: Long? = null,
    val localDatabaseCount: Int = 1,
    val isNextcloud: Boolean = false,
)

internal data class JournalScreenActions(
    val onChipsChange: (JournalChipSelection) -> Unit,
    val onSearchChange: (String) -> Unit,
    val onShowDeletedChange: (Boolean) -> Unit,
    val onExport: () -> Unit,
    val onAddOperation: () -> Unit,
    val onEditOperation: (JournalRow) -> Unit,
    val onCopyOperation: (JournalRow) -> Unit,
    val onDeleteOperation: (Long) -> Unit,
    val onRestoreOperation: (Long) -> Unit,
    val onOpenSaldo: () -> Unit,
    val onSync: () -> Unit,
    val onImportReceipt: () -> Unit,
    val onCaptureReceipt: () -> Unit,
    val onOpenDictionaries: () -> Unit,
    val onOpenStatement: () -> Unit,
    val onOpenInbox: () -> Unit,
    val onOpenCloudReceipts: () -> Unit = {},
    val onOpenRules: () -> Unit,
    val onOpenMappings: () -> Unit,
    val onOpenReceiptRules: () -> Unit,
    val onOpenDuplicateCheck: () -> Unit,
    val onMoveToNextcloud: () -> Unit,
    val onOpenFromNextcloud: () -> Unit,
    val onCreateInNextcloud: () -> Unit = {},
    val onCreateNewDatabase: () -> Unit = {},
    val onOpenOtherDatabase: () -> Unit = {},
    val onOpenLanguage: () -> Unit,
    val onScrolledToOperation: () -> Unit = {},
)

/**
 * Shared screen background matching the main journal surface (`0xFF24272CL` in dark theme,
 * [MaterialTheme.colorScheme]'s background in light theme).
 */
@Composable
internal fun kalitaScreenBackground(): Color =
    if (isSystemInDarkTheme()) Color(JOURNAL_DARK_BG_ARGB) else MaterialTheme.colorScheme.background

@Composable
internal fun JournalScreen(
    state: JournalScreenState,
    actions: JournalScreenActions,
) {
    check(LocalTranslationRevision.current >= 0L)
    // Confirms before a destructive soft-delete (FR-A4), same as the desktop grid's own QMessageBox.
    var confirmDelete by remember { mutableStateOf<JournalRow?>(null) }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var showSummary by rememberSaveable { mutableStateOf(false) }
    val darkJournal = isSystemInDarkTheme()
    val journalBackground = kalitaScreenBackground()

    Column(modifier = Modifier.fillMaxSize().journalBackground(journalBackground, darkJournal)) {
        JournalTopBar(
            state = state,
            actions = actions,
            showSummary = showSummary,
            onToggleFilters = { filtersOpen = !filtersOpen },
            onToggleSummary = { showSummary = !showSummary },
        )
        JournalSyncAndFilters(state, actions, filtersOpen)
        Text(
            AndroidScreenStrings.INCOME_EXPENSES_TITLE,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            periodLabel(state.chips.period),
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
            style = MaterialTheme.typography.labelMedium,
        )
        if (showSummary) PeriodSummaryPanel(state.dataset, state.journalState)
        HorizontalDivider()
        if (state.readOnly) {
            Text(
                AndroidScreenStrings.JOURNAL_READ_ONLY_BANNER,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                style = MaterialTheme.typography.labelMedium,
            )
            HorizontalDivider()
        }
        JournalOperationsList(
            state = state,
            actions = actions,
            journalBackground = journalBackground,
            onRequestDelete = { row -> confirmDelete = row },
        )
    }
    confirmDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(Strings.CONFIRM_DELETE_TITLE) },
            text = { Text(Strings.confirmDeleteOperations(1)) },
            confirmButton = {
                TextButton(onClick = {
                    actions.onDeleteOperation(row.operation.id)
                    confirmDelete = null
                }) { Text(Strings.DELETE) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(Strings.CANCEL) } },
        )
    }
}

private fun Modifier.journalBackground(
    journalBackground: Color,
    darkJournal: Boolean,
): Modifier =
    background(journalBackground).drawBehind {
        if (!darkJournal) return@drawBehind
        val step = DOT_GRID_STEP_DP.dp.toPx()
        var y = step / 2
        while (y < size.height) {
            var x = step / 2
            while (x < size.width) {
                drawCircle(Color.White.copy(alpha = DOT_ALPHA), radius = DOT_RADIUS_DP.dp.toPx(), center = Offset(x, y))
                x += step
            }
            y += step
        }
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JournalOperationsList(
    state: JournalScreenState,
    actions: JournalScreenActions,
    journalBackground: Color,
    onRequestDelete: (JournalRow) -> Unit,
) {
    val jState = state.journalState
    val olderRows = rememberOlderRows(state.dataset, jState)
    var olderCount by remember(jState.filter, jState.textFilter, jState.showDeleted, state.dataset) {
        mutableIntStateOf(0)
    }
    val listState = rememberLazyListState()
    LaunchedEffect(jState.filter, jState.textFilter) { listState.scrollToItem(0) }
    PrefetchOlderRowsOnScroll(listState, olderRows.size, olderCount) { olderCount = it }
    val targetId = state.scrollToOperationId
    val olderIndex =
        remember(targetId, olderRows) {
            if (targetId == null) -1 else olderRows.indexOfFirst { it.operation.id == targetId }
        }
    val requiredOlder = requiredOlderRowsCount(olderIndex, OLDER_ROWS_PAGE_SIZE, olderRows.size)
    LaunchedEffect(requiredOlder) {
        if (requiredOlder > olderCount) olderCount = requiredOlder
    }
    val rowActions =
        JournalRowActions(
            onEdit = actions.onEditOperation,
            onCopy = actions.onCopyOperation,
            onDelete = onRequestDelete,
            onRestore = { row -> actions.onRestoreOperation(row.operation.id) },
        )
    val visibleRows = remember(jState.rows, olderRows, olderCount) { jState.rows + olderRows.take(olderCount) }
    val groups = remember(visibleRows) { groupByDay(visibleRows) }
    ScrollJournalToOperation(
        operationId = targetId,
        groups = groups,
        listState = listState,
        pendingOlderLoad = requiredOlder > olderCount,
        onScrolled = actions.onScrolledToOperation,
    )
    LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
        groups.forEach { group ->
            stickyHeader(key = "header-${group.date}") { DayHeader(group, journalBackground) }
            items(group.rows, key = { it.operation.id }) { row ->
                JournalRowItem(state.dataset, row, state.readOnly, rowActions)
                HorizontalDivider()
            }
        }
        if (olderCount < olderRows.size) {
            item(key = "older-operations") {
                TextButton(
                    onClick = { olderCount = (olderCount + OLDER_ROWS_PAGE_SIZE).coerceAtMost(olderRows.size) },
                ) {
                    Text(AndroidScreenStrings.JOURNAL_SHOW_OLDER)
                }
            }
        }
    }
}

@Composable
private fun PrefetchOlderRowsOnScroll(
    listState: LazyListState,
    totalOlder: Int,
    olderCount: Int,
    onUpdateCount: (Int) -> Unit,
) {
    LaunchedEffect(listState, totalOlder) {
        snapshotFlow {
            Triple(
                listState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: -1,
                olderCount,
                listState.isScrollInProgress,
            )
        }.collect { (last, count, scrolling) ->
            val nearBottom = last >= 0 && last >= listState.layoutInfo.totalItemsCount - SCROLL_PREFETCH_THRESHOLD
            if (scrolling && nearBottom && count < totalOlder) {
                onUpdateCount((count + OLDER_ROWS_PAGE_SIZE).coerceAtMost(totalOlder))
            }
        }
    }
}

@Composable
private fun ScrollJournalToOperation(
    operationId: Long?,
    groups: List<JournalDayGroup>,
    listState: LazyListState,
    pendingOlderLoad: Boolean,
    onScrolled: () -> Unit,
) {
    LaunchedEffect(operationId, groups, pendingOlderLoad) {
        if (operationId == null || pendingOlderLoad) return@LaunchedEffect
        journalLazyItemIndex(groups, operationId)?.let { index ->
            listState.scrollToItem(index)
        }
        onScrolled()
    }
}

@Composable
private fun rememberOlderRows(
    dataset: Dataset,
    jState: JournalState,
): List<JournalRow> {
    val translationRevision = LocalTranslationRevision.current
    return remember(
        dataset,
        jState.filter,
        jState.textFilter,
        jState.showDeleted,
        jState.reductionCurrencyId,
        translationRevision,
    ) {
        olderJournalRows(dataset, jState)
    }
}

@Composable
private fun JournalSyncAndFilters(
    state: JournalScreenState,
    actions: JournalScreenActions,
    filtersOpen: Boolean,
) {
    check(LocalTranslationRevision.current >= 0L)
    val syncText = syncStatusText(state.syncStatus)
    if (syncText != null) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (state.syncing) AndroidScreenStrings.JOURNAL_SYNCING else syncText,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = actions.onSync, enabled = !state.syncing) {
                Text(AndroidScreenStrings.JOURNAL_SYNC)
            }
        }
    }
    AnimatedVisibility(visible = filtersOpen) {
        Column {
            OutlinedTextField(
                value = state.journalState.textFilter,
                onValueChange = actions.onSearchChange,
                placeholder = { Text(Strings.SEARCH) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            FilterChipsRow(dataset = state.dataset, chips = state.chips, onChipsChange = actions.onChipsChange)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = state.journalState.showDeleted,
                    onClick = { actions.onShowDeletedChange(!state.journalState.showDeleted) },
                    label = { Text(Strings.SHOW_DELETED) },
                )
            }
        }
    }
}
