// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kalita.core.BudgetItem
import kalita.core.BudgetTree
import kalita.core.Dataset
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.presentation.AndroidScreenStrings
import kalita.presentation.Formatter
import kalita.presentation.OperationFormState
import kalita.presentation.Strings

/**
 * FR-A3 / FR-A4 operation entry & edit screen: amount (formatted to 2 decimal places by default
 * while allowing up to 4), calculator dialog, currency, type, collapsible recent/frequent budget
 * item shortcuts in a single row, budget tree picker, accounts, counterparty, Material date picker,
 * and comment.
 *
 * Mirrors the desktop `OperationFormDialog`'s two save buttons: [onSaveAndContinue] ("Save", a
 * series — the caller resets the form for another entry of the same kind) and [onSaveAndClose]
 * ("Save and close"). [onSaveAndContinue] is `null` when editing an existing operation.
 */
@Composable
fun AddOperationScreen(
    title: String,
    dataset: Dataset,
    formState: OperationFormState,
    callbacks: AddOperationCallbacks,
) {
    val draft = formState.draft
    var saveError by remember { mutableStateOf<String?>(null) }
    var calculating by remember { mutableStateOf(false) }
    var amountText by remember { mutableStateOf(draft.amount?.let(Formatter::editableAmount).orEmpty()) }
    LaunchedEffect(draft.amount) {
        if (!amountMatchesDraft(amountText, draft.amount)) {
            amountText = draft.amount?.let(Formatter::editableAmount).orEmpty()
        }
    }

    fun trySave(action: () -> Boolean) {
        saveError =
            if (formState.errors.isNotEmpty()) {
                formState.errors.joinToString("\n") { Strings.validationError(it) }
            } else if (!action()) {
                AndroidScreenStrings.COULD_NOT_SAVE
            } else {
                null
            }
    }

    if (calculating) {
        CalculatorDialog(
            initial = draft.amount,
            onResult = { value ->
                amountText = Formatter.editableAmount(value)
                callbacks.onFieldChange { copy(amount = value) }
                calculating = false
            },
            onDismiss = { calculating = false },
        )
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = callbacks.onCancel) { Text(Strings.CANCEL) }
        }
        HorizontalDivider()
        Box(modifier = Modifier.weight(1f)) {
            AddOperationFormBody(
                dataset = dataset,
                formState = formState,
                amountInput =
                    AmountInputParams(
                        text = amountText,
                        onTextChange = { rawText ->
                            acceptAmountInput(rawText)?.let { (normalized, parsed) ->
                                amountText = normalized
                                callbacks.onFieldChange { copy(amount = parsed) }
                            }
                        },
                        onOpenCalculator = { calculating = true },
                    ),
                saveError = saveError,
                callbacks = callbacks,
            )
        }
        HorizontalDivider()
        AddOperationSaveBar(callbacks = callbacks, trySave = ::trySave)
    }
}

@Composable
private fun AddOperationSaveBar(
    callbacks: AddOperationCallbacks,
    trySave: (() -> Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        callbacks.onSaveAndContinue?.let { onContinue ->
            OutlinedButton(onClick = { trySave(onContinue) }, modifier = Modifier.weight(1f)) {
                Text(Strings.SAVE)
            }
        }
        Button(onClick = { trySave(callbacks.onSaveAndClose) }, modifier = Modifier.weight(1f)) {
            Text(if (callbacks.onSaveAndContinue != null) Strings.SAVE_AND_CLOSE else Strings.SAVE)
        }
    }
}

private data class AmountInputParams(
    val text: String,
    val onTextChange: (String) -> Unit,
    val onOpenCalculator: () -> Unit,
)

@Composable
private fun AddOperationFormBody(
    dataset: Dataset,
    formState: OperationFormState,
    amountInput: AmountInputParams,
    saveError: String?,
    callbacks: AddOperationCallbacks,
) {
    val onFieldChange = callbacks.onFieldChange
    val onCheckDuplicates = callbacks.onCheckDuplicates
    val draft = formState.draft
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OperationAmountField(amountInput.text, amountInput.onTextChange, amountInput.onOpenCalculator)
        AddOperationCorePickers(dataset, draft, onFieldChange)
        AddOperationBudgetItemSection(dataset, draft, onFieldChange)
        AddOperationAccountFields(dataset, formState, onFieldChange)
        ClearablePickerField(
            label = Strings.COUNTERPARTY,
            selectedText = dataset.counterparty(draft.counterpartyId)?.name ?: "—",
            items = dataset.counterparties.filter { !it.deleted },
            itemText = { it.name ?: "id:${it.id}" },
            onPick = { picked -> onFieldChange { copy(counterpartyId = picked?.id) } },
        )
        OperationDateField(
            date = draft.date,
            onDateChange = { picked -> onFieldChange { copy(date = picked) } },
        )
        OutlinedTextField(
            value = draft.comment.orEmpty(),
            onValueChange = { onFieldChange { copy(comment = it.ifBlank { null }) } },
            label = { Text(Strings.COMMENT) },
            modifier = Modifier.fillMaxWidth(),
        )
        saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        onCheckDuplicates?.let { onCheck ->
            OutlinedButton(onClick = onCheck, modifier = Modifier.fillMaxWidth()) {
                Text(Strings.DUPLICATES_CHECK_BUTTON)
            }
        }
    }
}

@Composable
private fun AddOperationCorePickers(
    dataset: Dataset,
    draft: OperationDraft,
    onFieldChange: (OperationDraft.() -> OperationDraft) -> Unit,
) {
    PickerField(
        label = Strings.CURRENCY,
        selectedText = dataset.currency(draft.currencyId)?.name ?: "—",
        items = dataset.currencies.filter { !it.deleted },
        itemText = { it.name ?: "id:${it.id}" },
        onSelect = { onFieldChange { copy(currencyId = it.id) } },
    )
    PickerField(
        label = Strings.OPERATION_TYPE,
        selectedText = Strings.operationTypeName(dataset.operationType(draft.typeId)).ifEmpty { "—" },
        items = dataset.operationTypes.filter { !it.deleted },
        itemText = { Strings.operationTypeName(it).ifEmpty { "id:${it.id}" } },
        onSelect = { onFieldChange { copy(typeId = it.id) } },
    )
}

@Composable
private fun AddOperationBudgetItemSection(
    dataset: Dataset,
    draft: OperationDraft,
    onFieldChange: (OperationDraft.() -> OperationDraft) -> Unit,
) {
    val type = dataset.operationType(draft.typeId)
    if (type?.kind == OperationKind.Transfer &&
        draft.budgetItemId == type.budgetRootId &&
        draft.budgetItemId != null
    ) {
        OutlinedTextField(
            value = budgetItemLabel(dataset, draft.budgetItemId),
            onValueChange = {},
            readOnly = true,
            label = { Text(Strings.BUDGET_ITEM) },
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        BudgetItemShortcuts(dataset, draft.budgetItemId) { item ->
            onFieldChange { copy(budgetItemId = item.id) }
        }
        BudgetItemFieldBox(
            label = Strings.BUDGET_ITEM,
            selectedText = budgetItemLabel(dataset, draft.budgetItemId),
            options =
                BudgetFieldPickerOptions(
                    items = dataset.budgetItems,
                    selectedId = draft.budgetItemId,
                    onPick = { picked -> picked?.let { onFieldChange { copy(budgetItemId = it.id) } } },
                    itemLabel = { Strings.budgetItemName(dataset.operationTypes, it).ifEmpty { "id:${it.id}" } },
                ),
        )
    }
}

@Composable
private fun AddOperationAccountFields(
    dataset: Dataset,
    formState: OperationFormState,
    onFieldChange: (OperationDraft.() -> OperationDraft) -> Unit,
) {
    val draft = formState.draft
    if (formState.accountRules.fromEnabled) {
        PickerField(
            label = Strings.ACCOUNT_FROM,
            selectedText = dataset.account(draft.accountFrom)?.name ?: "—",
            items = dataset.accounts.filter { !it.deleted },
            itemText = { it.name ?: "id:${it.id}" },
            onSelect = { onFieldChange { copy(accountFrom = it.id) } },
        )
    }
    if (formState.accountRules.toEnabled) {
        PickerField(
            label = Strings.ACCOUNT_TO,
            selectedText = dataset.account(draft.accountTo)?.name ?: "—",
            items = dataset.accounts.filter { !it.deleted },
            itemText = { it.name ?: "id:${it.id}" },
            onSelect = { onFieldChange { copy(accountTo = it.id) } },
        )
    }
}

private fun budgetItemLabel(
    dataset: Dataset,
    id: Long?,
): String {
    if (id == null) return "—"
    val path =
        BudgetTree(dataset.budgetItems)
            .path(id)
            .map {
                Strings.budgetItemName(dataset.operationTypes, it)
            }.filter { it.isNotEmpty() }
    val fallback = Strings.budgetItemName(dataset.operationTypes, dataset.budgetItem(id)).ifEmpty { "id:$id" }
    return path.joinToString(" → ").ifEmpty { fallback }
}

/**
 * Collapsible "Recent" and "Frequent" budget item shortcut chips — placed on a single row, with
 * at most one section expanded at a time.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BudgetItemShortcuts(
    dataset: Dataset,
    selectedBudgetItemId: Long?,
    onPick: (BudgetItem) -> Unit,
) {
    val recent = remember(dataset) { recentBudgetItems(dataset) }
    val frequent = remember(dataset) { frequentBudgetItems(dataset, exclude = recent.mapTo(HashSet()) { it.id }) }
    if (recent.isEmpty() && frequent.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf<ShortcutSection?>(null) }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (recent.isNotEmpty()) {
            ShortcutToggleChip(
                label = AndroidScreenStrings.RECENT_SECTION,
                expanded = expanded == ShortcutSection.Recent,
                onClick = { expanded = toggleShortcutSection(expanded, ShortcutSection.Recent) },
            )
        }
        if (frequent.isNotEmpty()) {
            ShortcutToggleChip(
                label = AndroidScreenStrings.FREQUENT_SECTION,
                expanded = expanded == ShortcutSection.Frequent,
                onClick = { expanded = toggleShortcutSection(expanded, ShortcutSection.Frequent) },
            )
        }
    }
    val activeItems =
        when (expanded) {
            ShortcutSection.Recent -> recent
            ShortcutSection.Frequent -> frequent
            null -> emptyList()
        }
    AnimatedVisibility(visible = activeItems.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (item in activeItems) {
                val itemName = Strings.budgetItemName(dataset.operationTypes, item).ifEmpty { "id:${item.id}" }
                FilterChip(
                    selected = item.id == selectedBudgetItemId,
                    onClick = { onPick(item) },
                    label = { Text(itemName) },
                )
            }
        }
    }
}
