// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kalita.core.Dataset
import kalita.presentation.Formatter
import kalita.presentation.Strings

private const val MENU_DARK_CONTAINER_ARGB = 0xFF353A41L

private data class MultiSelectChipModel<T>(
    val label: String,
    val items: List<T>,
    val idOf: (T) -> Long,
    val nameOf: (T) -> String,
    val selectedIds: Set<Long>,
)

@Composable
internal fun JournalTopBar(
    state: JournalScreenState,
    actions: JournalScreenActions,
    showSummary: Boolean,
    onToggleFilters: () -> Unit,
    onToggleSummary: () -> Unit,
) {
    val darkJournal = isSystemInDarkTheme()
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Kalita", style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!state.readOnly) {
                FilledTonalButton(onClick = actions.onCaptureReceipt) {
                    Icon(painterResource(R.drawable.material_photo_camera), contentDescription = null)
                    Text(" Чек")
                }
                IconButton(onClick = actions.onAddOperation) {
                    Icon(painterResource(R.drawable.material_add_circle), contentDescription = Strings.ADD)
                }
            }
            IconButton(onClick = onToggleFilters) {
                Icon(painterResource(R.drawable.material_filter_list), contentDescription = "Фильтры")
            }
            JournalOverflowMenu(state, actions, darkJournal, showSummary, onToggleSummary)
        }
    }
}

@Composable
private fun JournalOverflowMenu(
    state: JournalScreenState,
    actions: JournalScreenActions,
    darkJournal: Boolean,
    showSummary: Boolean,
    onToggleSummary: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val runAndClose: (() -> Unit) -> () -> Unit = { block ->
        {
            menuExpanded = false
            block()
        }
    }
    Box {
        IconButton(onClick = { menuExpanded = true }) {
            Icon(painterResource(R.drawable.material_menu_open), contentDescription = "Меню")
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            shape = RoundedCornerShape(16.dp),
            containerColor =
                if (darkJournal) Color(MENU_DARK_CONTAINER_ARGB) else MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            DropdownMenuItem(
                text = { Text("Итоги за период") },
                trailingIcon = { Switch(checked = showSummary, onCheckedChange = null) },
                modifier = Modifier.semantics { stateDescription = if (showSummary) "Включено" else "Выключено" },
                onClick = runAndClose(onToggleSummary),
            )
            DropdownMenuItem(text = { Text("Входящие") }, onClick = runAndClose(actions.onOpenInbox))
            DropdownMenuItem(text = { Text(Strings.SALDO_TITLE) }, onClick = runAndClose(actions.onOpenSaldo))
            val receiptsLabel =
                if (state.pendingReceiptCount > 0) {
                    "${Strings.RECEIPTS_MENU_ITEM} (${state.pendingReceiptCount})"
                } else {
                    Strings.RECEIPTS_MENU_ITEM
                }
            DropdownMenuItem(text = { Text(receiptsLabel) }, onClick = runAndClose(actions.onOpenReceipts))
            if (!state.readOnly) JournalWriteMenuItems(actions, runAndClose)
            DropdownMenuItem(
                text = { Text(Strings.DUPLICATES_SETTINGS_MENU) },
                onClick = runAndClose(actions.onOpenDuplicateCheck),
            )
            DropdownMenuItem(text = { Text("Справочники") }, onClick = runAndClose(actions.onOpenDictionaries))
            DropdownMenuItem(
                text = { Text("Правила и словарь чеков") },
                onClick = runAndClose(actions.onOpenReceiptRules),
            )
            DropdownMenuItem(text = { Text("Экспорт") }, onClick = runAndClose(actions.onExport))
            if (!state.readOnly) {
                DropdownMenuItem(
                    text = { Text("Переместить в Nextcloud…") },
                    onClick = runAndClose(actions.onMoveToNextcloud),
                )
            }
            DropdownMenuItem(
                text = { Text("Открыть из Nextcloud…") },
                onClick = runAndClose(actions.onOpenFromNextcloud),
            )
        }
    }
}

@Composable
private fun JournalWriteMenuItems(
    actions: JournalScreenActions,
    runAndClose: (() -> Unit) -> () -> Unit,
) {
    DropdownMenuItem(text = { Text("Импорт выписки…") }, onClick = runAndClose(actions.onOpenStatement))
    DropdownMenuItem(
        text = { Text("Соответствие счетов и валют…") },
        onClick = runAndClose(actions.onOpenMappings),
    )
    DropdownMenuItem(text = { Text("Правила категоризации…") }, onClick = runAndClose(actions.onOpenRules))
    DropdownMenuItem(
        text = { Text("Загрузить чек из файла…") },
        onClick = runAndClose(actions.onImportReceipt),
    )
}

@Composable
internal fun FilterChipsRow(
    dataset: Dataset,
    chips: JournalChipSelection,
    onChipsChange: (JournalChipSelection) -> Unit,
) {
    val scroll = rememberScrollState()
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (period in PeriodChip.entries) {
            FilterChip(
                selected = chips.period == period,
                onClick = { onChipsChange(chips.copy(period = period)) },
                label = { Text(periodLabel(period)) },
            )
        }
        MultiSelectFilterChip(
            model =
                MultiSelectChipModel(
                    label = Strings.OPERATION_TYPE,
                    items = dataset.operationTypes.filter { !it.deleted },
                    idOf = { it.id },
                    nameOf = { it.name ?: "—" },
                    selectedIds = chips.typeIds,
                ),
            onChange = { onChipsChange(chips.copy(typeIds = it)) },
        )
        MultiSelectFilterChip(
            model =
                MultiSelectChipModel(
                    label = Strings.ACCOUNT,
                    items = dataset.accounts.filter { !it.deleted },
                    idOf = { it.id },
                    nameOf = { it.name ?: "—" },
                    selectedIds = chips.accountIds,
                ),
            onChange = { onChipsChange(chips.copy(accountIds = it)) },
        )
        BudgetItemsFilterChip(dataset, chips, onChipsChange)
        MultiSelectFilterChip(
            model =
                MultiSelectChipModel(
                    label = Strings.COUNTERPARTY,
                    items = dataset.counterparties.filter { !it.deleted },
                    idOf = { it.id },
                    nameOf = { it.name ?: "—" },
                    selectedIds = chips.counterpartyIds,
                ),
            onChange = { onChipsChange(chips.copy(counterpartyIds = it)) },
        )
    }
}

@Composable
private fun BudgetItemsFilterChip(
    dataset: Dataset,
    chips: JournalChipSelection,
    onChipsChange: (JournalChipSelection) -> Unit,
) {
    var pickingBudgetItems by remember { mutableStateOf(false) }
    val budgetLabel =
        if (chips.budgetItemIds.isEmpty()) {
            Strings.BUDGET_ITEM
        } else {
            "${Strings.BUDGET_ITEM} (${chips.budgetItemIds.size})"
        }
    FilterChip(
        selected = chips.budgetItemIds.isNotEmpty(),
        onClick = { pickingBudgetItems = true },
        label = { Text(budgetLabel) },
    )
    if (pickingBudgetItems) {
        BudgetItemMultiPickerDialog(
            items = dataset.budgetItems,
            selectedIds = chips.budgetItemIds,
            onChange = { onChipsChange(chips.copy(budgetItemIds = it)) },
            onDismiss = { pickingBudgetItems = false },
        )
    }
}

internal fun periodLabel(period: PeriodChip): String =
    when (period) {
        PeriodChip.Today -> Strings.DATE_MODE_TODAY
        PeriodChip.Week -> Strings.DATE_MODE_WEEK
        PeriodChip.Month -> Strings.DATE_MODE_MONTH
        PeriodChip.Quarter -> Strings.DATE_MODE_QUARTER
        PeriodChip.Year -> Strings.DATE_MODE_YEAR
        PeriodChip.All -> Strings.DATE_MODE_ALL
    }

@Composable
private fun <T> MultiSelectFilterChip(
    model: MultiSelectChipModel<T>,
    onChange: (Set<Long>) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = model.selectedIds
    Box {
        FilterChip(
            selected = selected.isNotEmpty(),
            onClick = { expanded = true },
            label = { Text(if (selected.isEmpty()) model.label else "${model.label} (${selected.size})") },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            model.items.forEach { item ->
                val id = model.idOf(item)
                DropdownMenuItem(
                    text = { Text(model.nameOf(item)) },
                    leadingIcon = { Checkbox(checked = id in selected, onCheckedChange = null) },
                    onClick = { onChange(if (id in selected) selected - id else selected + id) },
                )
            }
        }
    }
}

@Composable
internal fun DayHeader(
    group: JournalDayGroup,
    background: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth().background(background).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(group.date?.let(Formatter::date) ?: "Без даты", style = MaterialTheme.typography.labelLarge)
        Text(group.total?.let(::journalAmount) ?: "—", style = MaterialTheme.typography.labelLarge)
    }
}
