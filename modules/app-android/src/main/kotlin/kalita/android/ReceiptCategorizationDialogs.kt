// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kalita.agent.api.BuiltInReceiptDictionaryEntry
import kalita.agent.api.ReceiptCategoryRule
import kalita.agent.api.ReceiptDictionaryEntry
import kalita.core.BudgetItem
import kalita.presentation.AndroidScreenStrings
import kalita.presentation.AndroidWorkflowStrings
import kalita.presentation.Strings

private data class RuleOrEntryFormViewState(
    val isRule: Boolean,
    val merchant: String,
    val text: String,
    val id: Long?,
    val choices: List<BudgetItem>,
    val validation: String?,
    val error: String?,
)

@Composable
internal fun RuleOrEntryEditDialog(
    target: RuleOrEntryTarget,
    data: RuleOrEntryDialogData,
    onDismiss: () -> Unit,
) {
    val isRule = target.kind == RuleOrEntryKind.Rule
    val rule = if (isRule) data.rules.getOrNull(target.index) else null
    val entry = if (!isRule) data.dictionary.getOrNull(target.index) else null
    var merchant by remember(target) { mutableStateOf(rule?.merchant.orEmpty()) }
    var text by remember(target) { mutableStateOf(rule?.contains ?: entry?.text.orEmpty()) }
    var id by remember(target) { mutableStateOf(rule?.budgetItemId ?: entry?.budgetItemId) }
    var validation by remember(target) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isRule) AndroidWorkflowStrings.RULE_KIND_RULE else AndroidWorkflowStrings.RULE_KIND_WORD,
            )
        },
        text = {
            RuleOrEntryFormFields(
                view = RuleOrEntryFormViewState(isRule, merchant, text, id, data.choices, validation, data.error),
                onMerchantChange = { merchant = it },
                onTextChange = { text = it },
                onIdChange = { id = it },
            )
        },
        confirmButton = {
            Button(onClick = {
                val chosenId = id?.takeIf { candidate -> data.choices.any { it.id == candidate } }
                val hasCondition = if (isRule) merchant.isNotBlank() || text.isNotBlank() else text.isNotBlank()
                if (!hasCondition || chosenId == null) {
                    validation = AndroidWorkflowStrings.RULE_VALIDATION_HINT
                } else if (saveRuleOrEntry(target, merchant, text, chosenId, data)) {
                    onDismiss()
                }
            }) { Text(Strings.SAVE) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    )
}

@Composable
private fun RuleOrEntryFormFields(
    view: RuleOrEntryFormViewState,
    onMerchantChange: (String) -> Unit,
    onTextChange: (String) -> Unit,
    onIdChange: (Long) -> Unit,
) {
    Column {
        if (view.isRule) {
            OutlinedTextField(view.merchant, onMerchantChange, label = { Text(Strings.RECEIPT_RULE_MERCHANT) })
        }
        OutlinedTextField(
            value = view.text,
            onValueChange = onTextChange,
            label = {
                Text(
                    if (view.isRule) Strings.RECEIPT_CONTAINS else AndroidWorkflowStrings.ITEM_TEXT_LABEL,
                )
            },
        )
        BudgetItemField(
            label = AndroidWorkflowStrings.EXPENSE_CATEGORY_LABEL,
            selectedText = budgetItemDisplayName(view.choices, view.id),
            items = view.choices,
            selectedId = view.id,
            onSelect = { onIdChange(it.id) },
        )
        view.validation?.let { msg -> Text(msg, color = MaterialTheme.colorScheme.error) }
        view.error?.let { err ->
            Text(AndroidScreenStrings.errorWithReason(err), color = MaterialTheme.colorScheme.error)
        }
    }
}

private fun budgetItemDisplayName(
    choices: List<BudgetItem>,
    id: Long?,
): String =
    choices.firstOrNull { it.id == id }?.name
        ?: if (id == null) {
            AndroidWorkflowStrings.SELECT_CATEGORY_HINT
        } else {
            AndroidWorkflowStrings.unavailableCategoryId(id)
        }

private fun saveRuleOrEntry(
    target: RuleOrEntryTarget,
    merchant: String,
    text: String,
    budgetItemId: Long,
    data: RuleOrEntryDialogData,
): Boolean =
    if (target.kind == RuleOrEntryKind.Rule) {
        data.onSaveRule(
            target.index,
            ReceiptCategoryRule(
                merchant.trim().ifEmpty { null },
                text.trim().ifEmpty { null },
                budgetItemId,
            ),
        )
    } else {
        data.onSaveEntry(target.index, ReceiptDictionaryEntry(text.trim(), budgetItemId))
    }

@Composable
internal fun BuiltInEntryEditDialog(
    entry: BuiltInReceiptDictionaryEntry,
    choices: List<BudgetItem>,
    error: String?,
    onSave: (String) -> Boolean,
    onDismiss: () -> Unit,
) {
    var meaning by remember(entry) { mutableStateOf(entry.meaning ?: entry.defaultMeaning) }
    var validation by remember(entry) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.text) },
        text = {
            Column {
                OutlinedTextField(
                    value = meaning,
                    onValueChange = { meaning = it },
                    label = { Text(AndroidWorkflowStrings.CATEGORY_NAME_LABEL) },
                    modifier = Modifier.fillMaxWidth(),
                )
                BudgetItemField(
                    label = AndroidWorkflowStrings.PICK_CATEGORY_LABEL,
                    selectedText =
                        choices.firstOrNull { it.name == meaning }?.name ?: AndroidWorkflowStrings.SELECT_CATEGORY_HINT,
                    items = choices,
                    selectedId = choices.firstOrNull { it.name == meaning }?.id,
                    onSelect = { meaning = it.name.orEmpty() },
                )
                if (validation) Text(AndroidWorkflowStrings.ENTER_NAME_ERROR, color = MaterialTheme.colorScheme.error)
                error?.let { err ->
                    Text(AndroidScreenStrings.errorWithReason(err), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (meaning.isBlank()) {
                    validation = true
                } else if (onSave(meaning.trim())) {
                    onDismiss()
                }
            }) { Text(Strings.SAVE) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    )
}
