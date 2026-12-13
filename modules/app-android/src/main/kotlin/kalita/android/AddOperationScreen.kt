// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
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
import java.time.LocalDate

/**
 * FR-A3 (dev_plan.md Этап 10): quick operation entry — amount, type, budget item (a short
 * "recently used" row plus the full flat list, same no-subtree-drill scope cut as FR-A2's chips;
 * no literal on-screen calculator, just a decimal keypad via [KeyboardType.Decimal] — out of scope
 * for this slice), default account (from [kalita.core.OperationRules.defaults], already applied by
 * [kalita.presentation.OperationFormPresenter.newOperation]), date, counterparty, comment.
 *
 * Mirrors the desktop `OperationFormDialog`'s two save buttons exactly: [onSaveAndContinue]
 * ("Сохранить", a series — the caller resets the form for another entry of the same kind, FR-A3's
 * "Сохранить и ещё") and [onSaveAndClose] ("Сохранить и выйти"). [onSaveAndContinue] is `null`
 * when editing an existing operation (FR-A4) — a series makes sense for a fresh entry (add, or add
 * pre-filled from "Копировать"), not for "keep editing the same row again right after saving it".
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
                saveError = saveError,
                callbacks = callbacks,
                onOpenCalculator = { calculating = true },
            )
        }
        HorizontalDivider()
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
}

@Composable
private fun AddOperationFormBody(
    dataset: Dataset,
    formState: OperationFormState,
    saveError: String?,
    callbacks: AddOperationCallbacks,
    onOpenCalculator: () -> Unit,
) {
    val onFieldChange = callbacks.onFieldChange
    val onCheckDuplicates = callbacks.onCheckDuplicates
    val draft = formState.draft
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = draft.amount?.toPlainString().orEmpty(),
            onValueChange = { text ->
                val parsed = text.replace(',', '.').toBigDecimalOrNull()
                onFieldChange { copy(amount = parsed) }
            },
            label = { Text(Strings.AMOUNT) },
            trailingIcon = { TextButton(onClick = onOpenCalculator) { Text(Strings.CALCULATOR) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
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
        OutlinedTextField(
            value = draft.date?.let(Formatter::date).orEmpty(),
            onValueChange = {},
            readOnly = true,
            label = { Text(Strings.DATE) },
            trailingIcon = {
                TextButton(onClick = { onFieldChange { copy(date = LocalDate.now()) } }) {
                    Text(AndroidScreenStrings.TODAY_BUTTON)
                }
            },
            modifier = Modifier.fillMaxWidth(),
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
        BudgetItemShortcuts(dataset) { item -> onFieldChange { copy(budgetItemId = item.id) } }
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

/** FR-A3's «недавние» and «частые» rows of budget items — see [recentBudgetItems]/[frequentBudgetItems]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BudgetItemShortcuts(
    dataset: Dataset,
    onPick: (BudgetItem) -> Unit,
) {
    val recent = remember(dataset) { recentBudgetItems(dataset) }
    val frequent = remember(dataset) { frequentBudgetItems(dataset, exclude = recent.mapTo(HashSet()) { it.id }) }
    for ((caption, items) in listOf(
        AndroidScreenStrings.RECENT_SECTION to recent,
        AndroidScreenStrings.FREQUENT_SECTION to frequent,
    )) {
        if (items.isEmpty()) continue
        Text(caption, style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (item in items) {
                val itemName = Strings.budgetItemName(dataset.operationTypes, item).ifEmpty { "id:${item.id}" }
                SuggestionChip(onClick = { onPick(item) }, label = { Text(itemName) })
            }
        }
    }
}

private data class DropdownPickerOptions<T>(
    val items: List<T>,
    val itemText: (T) -> String,
    val onPick: (T?) -> Unit,
    val clearable: Boolean = false,
)

/** A read-only field that opens a dropdown of [items] on tap. */
@Composable
internal fun <T> PickerField(
    label: String,
    selectedText: String,
    items: List<T>,
    itemText: (T) -> String,
    onSelect: (T) -> Unit,
) {
    PickerFieldBox(label, selectedText, DropdownPickerOptions(items, itemText, { picked -> picked?.let(onSelect) }))
}

@Composable
internal fun <T> ClearablePickerField(
    label: String,
    selectedText: String,
    items: List<T>,
    itemText: (T) -> String,
    onPick: (T?) -> Unit,
) {
    PickerFieldBox(label, selectedText, DropdownPickerOptions(items, itemText, onPick, clearable = true))
}

@Composable
private fun <T> PickerFieldBox(
    label: String,
    selectedText: String,
    options: DropdownPickerOptions<T>,
) {
    val (items, itemText, onPick, clearable) = options
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = selectedText,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = {
                if (clearable && selectedText != "—") {
                    IconButton(onClick = { onPick(null) }) { Text("×") }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        // A read-only OutlinedTextField has no tap callback of its own — a transparent overlay
        // the same size as the field, drawn on top, opens the dropdown instead.
        Box(modifier = Modifier.matchParentSize().clickable { expanded = true })
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { item ->
                DropdownMenuItem(text = { Text(itemText(item)) }, onClick = {
                    onPick(item)
                    expanded = false
                })
            }
        }
    }
}
