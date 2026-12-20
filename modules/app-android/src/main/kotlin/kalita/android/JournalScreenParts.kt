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
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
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
import kalita.presentation.AndroidScreenStrings
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AppStrings
import kalita.presentation.CompanionStrings
import kalita.presentation.Formatter
import kalita.presentation.LanguageStrings
import kalita.presentation.OnboardingStrings
import kalita.presentation.Strings

private const val MENU_DARK_CONTAINER_ARGB = 0xFF353A41L
private const val ADD_BUTTON_DARK_BG_ARGB = 0xFF668FE9L
private const val ADD_BUTTON_DARK_FG_ARGB = 0xFFF4F6F8L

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
                    Text(" ${AndroidUiStrings.RECEIPT_BUTTON}")
                }
                val addButtonColors =
                    if (darkJournal) {
                        IconButtonDefaults.filledIconButtonColors(
                            containerColor = Color(ADD_BUTTON_DARK_BG_ARGB),
                            contentColor = Color(ADD_BUTTON_DARK_FG_ARGB),
                        )
                    } else {
                        IconButtonDefaults.filledIconButtonColors()
                    }
                FilledIconButton(onClick = actions.onAddOperation, colors = addButtonColors) {
                    Icon(painterResource(R.drawable.material_add_circle), contentDescription = Strings.ADD)
                }
            }
            IconButton(onClick = onToggleFilters) {
                Icon(
                    painterResource(R.drawable.material_filter_list),
                    contentDescription = AndroidUiStrings.FILTERS_DESC,
                )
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
            Icon(
                painterResource(R.drawable.material_menu_open),
                contentDescription = AndroidUiStrings.MENU_DESC,
            )
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            shape = RoundedCornerShape(16.dp),
            containerColor =
                if (darkJournal) Color(MENU_DARK_CONTAINER_ARGB) else MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            DropdownMenuItem(
                text = { Text(AndroidUiStrings.SUMMARY_TOGGLE) },
                trailingIcon = { Switch(checked = showSummary, onCheckedChange = null) },
                modifier =
                    Modifier.semantics {
                        stateDescription = if (showSummary) AndroidUiStrings.STATE_ON else AndroidUiStrings.STATE_OFF
                    },
                onClick = runAndClose(onToggleSummary),
            )
            JournalNavigationMenuItems(state, actions, runAndClose)
        }
    }
}

@Composable
private fun JournalNavigationMenuItems(
    state: JournalScreenState,
    actions: JournalScreenActions,
    runAndClose: (() -> Unit) -> () -> Unit,
) {
    val inboxLabel =
        if (state.pendingInboxCount > 0) {
            "${Strings.INBOX_TITLE} (${state.pendingInboxCount})"
        } else {
            Strings.INBOX_TITLE
        }
    DropdownMenuItem(text = { Text(inboxLabel) }, onClick = runAndClose(actions.onOpenInbox))
    if (state.isNextcloud) {
        DropdownMenuItem(
            text = { Text("☁️ ${CompanionStrings.CLOUD_RECEIPTS_MENU}") },
            onClick = runAndClose(actions.onOpenCloudReceipts),
        )
    }
    DropdownMenuItem(text = { Text(Strings.SALDO_TITLE) }, onClick = runAndClose(actions.onOpenSaldo))
    if (!state.readOnly) JournalWriteMenuItems(actions, runAndClose)
    DropdownMenuItem(
        text = { Text(Strings.DUPLICATES_SETTINGS_MENU) },
        onClick = runAndClose(actions.onOpenDuplicateCheck),
    )
    DropdownMenuItem(
        text = { Text(AndroidUiStrings.DICTIONARIES_MENU) },
        onClick = runAndClose(actions.onOpenDictionaries),
    )
    DropdownMenuItem(
        text = { Text(Strings.RECEIPT_CATEGORIZATION_TITLE) },
        onClick = runAndClose(actions.onOpenReceiptRules),
    )
    DropdownMenuItem(
        text = { Text(AndroidUiStrings.EXPORT_MENU) },
        onClick = runAndClose(actions.onExport),
    )
    JournalDatabaseMenuItems(state, actions, runAndClose)
    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
    DropdownMenuItem(
        text = { Text(LanguageStrings.MENU_LANGUAGE) },
        onClick = runAndClose(actions.onOpenLanguage),
    )
}

@Composable
private fun JournalDatabaseMenuItems(
    state: JournalScreenState,
    actions: JournalScreenActions,
    runAndClose: (() -> Unit) -> () -> Unit,
) {
    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
    DropdownMenuItem(
        text = {
            Text(
                OnboardingStrings.ANDROID_NEW_DATABASE_MENU,
                color = MaterialTheme.colorScheme.primary,
            )
        },
        onClick = runAndClose(actions.onCreateNewDatabase),
    )
    val switchLabel =
        if (state.localDatabaseCount > 1) {
            val badge = OnboardingStrings.dbCountBadge(state.localDatabaseCount)
            "${OnboardingStrings.ANDROID_SWITCH_DATABASE_MENU} ($badge)"
        } else {
            OnboardingStrings.ANDROID_SWITCH_DATABASE_MENU
        }
    DropdownMenuItem(
        text = { Text(switchLabel) },
        onClick = runAndClose(actions.onOpenOtherDatabase),
    )
    DropdownMenuItem(
        text = { Text(AppStrings.MENU_OPEN_FROM_NEXTCLOUD) },
        onClick = runAndClose(actions.onOpenFromNextcloud),
    )
    DropdownMenuItem(
        text = { Text(OnboardingStrings.MENU_CREATE_IN_NEXTCLOUD) },
        onClick = runAndClose(actions.onCreateInNextcloud),
    )
    if (!state.readOnly) {
        DropdownMenuItem(
            text = { Text(AppStrings.MENU_MOVE_TO_NEXTCLOUD) },
            onClick = runAndClose(actions.onMoveToNextcloud),
        )
    }
}

@Composable
private fun JournalWriteMenuItems(
    actions: JournalScreenActions,
    runAndClose: (() -> Unit) -> () -> Unit,
) {
    DropdownMenuItem(text = { Text(Strings.IMPORT_STATEMENT) }, onClick = runAndClose(actions.onOpenStatement))
    DropdownMenuItem(
        text = { Text(Strings.BANK_MAPPINGS) },
        onClick = runAndClose(actions.onOpenMappings),
    )
    DropdownMenuItem(text = { Text(Strings.RULES_MENU) }, onClick = runAndClose(actions.onOpenRules))
    DropdownMenuItem(
        text = { Text(AndroidUiStrings.LOAD_RECEIPT_MENU) },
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
                    nameOf = { Strings.operationTypeName(it).ifEmpty { "—" } },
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
            itemLabel = { Strings.budgetItemName(dataset.operationTypes, it).ifEmpty { "id:${it.id}" } },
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
        Text(
            group.date?.let(Formatter::date) ?: AndroidScreenStrings.NO_DATE_TITLE,
            style = MaterialTheme.typography.labelLarge,
        )
        Text(group.total?.let(::journalAmount) ?: "—", style = MaterialTheme.typography.labelLarge)
    }
}
