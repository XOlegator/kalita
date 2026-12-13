// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kalita.agent.api.BuiltInReceiptDictionaryEntry
import kalita.agent.api.ReceiptCategorizationStore
import kalita.agent.api.ReceiptCategoryRule
import kalita.agent.api.ReceiptDictionaryEntry
import kalita.core.BudgetItem
import kalita.core.Dataset
import kalita.core.OperationKind
import kalita.presentation.AndroidScreenStrings
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AndroidWorkflowStrings
import kalita.presentation.AppStrings
import kalita.presentation.Strings

internal enum class RuleOrEntryKind { Rule, DictionaryEntry }

internal data class RuleOrEntryTarget(
    val kind: RuleOrEntryKind,
    val index: Int,
)

internal data class RuleOrEntryDialogData(
    val rules: List<ReceiptCategoryRule>,
    val dictionary: List<ReceiptDictionaryEntry>,
    val choices: List<BudgetItem>,
    val error: String?,
    val onSaveRule: (Int, ReceiptCategoryRule) -> Boolean,
    val onSaveEntry: (Int, ReceiptDictionaryEntry) -> Boolean,
)

private class CategorizationState(
    private val store: ReceiptCategorizationStore,
) {
    var rules by mutableStateOf(emptyList<ReceiptCategoryRule>())
    var dictionary by mutableStateOf(emptyList<ReceiptDictionaryEntry>())
    var builtIn by mutableStateOf(emptyList<BuiltInReceiptDictionaryEntry>())
    var error by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false)

    fun reload() {
        runCatching { Triple(store.rules(), store.dictionary(), store.builtInDictionary()) }
            .onSuccess { (r, d, b) ->
                rules = r
                dictionary = d
                builtIn = b
                loaded = true
                error = null
            }.onFailure { err ->
                loaded = false
                error = err.message ?: err.javaClass.simpleName
            }
    }

    fun save(action: () -> Unit): Boolean =
        runCatching(action).fold(
            onSuccess = {
                reload()
                loaded
            },
            onFailure = { err ->
                error = err.message ?: err.javaClass.simpleName
                false
            },
        )
}

private data class CategorizationEditContext(
    val store: ReceiptCategorizationStore,
    val ui: CategorizationState,
    val choices: List<BudgetItem>,
)

private data class CategorizationSession(
    val dataset: Dataset,
    val ui: CategorizationState,
    val store: ReceiptCategorizationStore,
    val canEdit: Boolean,
)

internal fun receiptExpenseItems(dataset: Dataset): List<BudgetItem> {
    val activeTypes = dataset.operationTypes.filter { !it.deleted }
    val expenseRoots = activeTypes.filter { it.kind == OperationKind.Expense }.mapNotNull { it.budgetRootId }.toSet()
    val otherRoots = activeTypes.filter { it.kind != OperationKind.Expense }.mapNotNull { it.budgetRootId }.toSet()
    return dataset.budgetItems.filter { item -> isValidExpenseItem(item, dataset, expenseRoots, otherRoots) }
}

private fun isValidExpenseItem(
    item: BudgetItem,
    dataset: Dataset,
    expenseRoots: Set<Long>,
    otherRoots: Set<Long>,
): Boolean {
    val seen = mutableSetOf<Long>()
    var current: BudgetItem? = item
    var inExpense = false
    var valid = true
    var hasParent = true
    while (current != null && valid && hasParent) {
        val node = current
        if (node.deleted || !seen.add(node.id) || node.id in otherRoots) {
            valid = false
        } else {
            if (node.id in expenseRoots) inExpense = true
            val parent = node.parentId
            hasParent = parent != null
            if (parent != null) {
                current = dataset.budgetItem(parent)
                if (current == null) valid = false
            }
        }
    }
    return valid && inExpense
}

@Composable
fun ReceiptCategorizationScreen(
    dataset: Dataset,
    controller: AndroidAppController,
    readOnly: Boolean,
    onBack: () -> Unit,
) {
    val store = remember(controller) { controller.receiptCategorization() }
    val ui = remember(store) { CategorizationState(store) }
    LaunchedEffect(ui) { ui.reload() }
    var editTarget by remember { mutableStateOf<RuleOrEntryTarget?>(null) }
    var editBuiltIn by remember { mutableStateOf<BuiltInReceiptDictionaryEntry?>(null) }
    val choices = remember(dataset) { receiptExpenseItems(dataset) }
    val canEdit = !readOnly && ui.loaded

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row {
            TextButton(onClick = onBack) { Text(AppStrings.BACK) }
            Text(Strings.RECEIPT_CATEGORIZATION_TITLE, style = MaterialTheme.typography.titleLarge)
        }
        ui.error?.let { err ->
            Text(AndroidScreenStrings.errorWithReason(err), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { ui.reload() }) { Text(AndroidWorkflowStrings.RETRY) }
        }
        if (readOnly) Text(AppStrings.READ_ONLY_TITLE)
        CategorizationList(
            modifier = Modifier.weight(1f),
            session = CategorizationSession(dataset, ui, store, canEdit),
            onEditTarget = { editTarget = it },
            onEditBuiltIn = { editBuiltIn = it },
        )
    }

    CategorizationEditOverlays(
        ctx = CategorizationEditContext(store, ui, choices),
        editTarget = editTarget,
        editBuiltIn = editBuiltIn,
        onClearTarget = { editTarget = null },
        onClearBuiltIn = { editBuiltIn = null },
    )
}

@Composable
private fun CategorizationEditOverlays(
    ctx: CategorizationEditContext,
    editTarget: RuleOrEntryTarget?,
    editBuiltIn: BuiltInReceiptDictionaryEntry?,
    onClearTarget: () -> Unit,
    onClearBuiltIn: () -> Unit,
) {
    val (store, ui, choices) = ctx
    editTarget?.let { target ->
        RuleOrEntryEditDialog(
            target = target,
            data =
                RuleOrEntryDialogData(
                    rules = ui.rules,
                    dictionary = ui.dictionary,
                    choices = choices,
                    error = ui.error,
                    onSaveRule = { index, value ->
                        ui.save {
                            val updated =
                                ui.rules.toMutableList().apply { if (index < 0) add(value) else set(index, value) }
                            store.replaceRules(updated)
                        }
                    },
                    onSaveEntry = { index, value ->
                        ui.save {
                            val updated =
                                ui.dictionary.toMutableList().apply { if (index < 0) add(value) else set(index, value) }
                            store.replaceDictionary(updated)
                        }
                    },
                ),
            onDismiss = onClearTarget,
        )
    }
    editBuiltIn?.let { entry ->
        BuiltInEntryEditDialog(
            entry = entry,
            choices = choices,
            error = ui.error,
            onSave = { meaning -> ui.save { store.setBuiltInDictionaryEntry(entry.text, meaning) } },
            onDismiss = onClearBuiltIn,
        )
    }
}

@Composable
private fun CategorizationList(
    modifier: Modifier,
    session: CategorizationSession,
    onEditTarget: (RuleOrEntryTarget) -> Unit,
    onEditBuiltIn: (BuiltInReceiptDictionaryEntry) -> Unit,
) {
    val (_, ui, store, canEdit) = session
    LazyColumn(modifier) {
        categorizationRulesItems(
            session = session,
            onAdd = { onEditTarget(RuleOrEntryTarget(RuleOrEntryKind.Rule, -1)) },
            onEdit = { i -> onEditTarget(RuleOrEntryTarget(RuleOrEntryKind.Rule, i)) },
        )
        categorizationDictItems(
            session = session,
            onAdd = { onEditTarget(RuleOrEntryTarget(RuleOrEntryKind.DictionaryEntry, -1)) },
            onEdit = { i -> onEditTarget(RuleOrEntryTarget(RuleOrEntryKind.DictionaryEntry, i)) },
        )
        item { Text(Strings.RECEIPT_BUILTIN, style = MaterialTheme.typography.titleMedium) }
        items(ui.builtIn.size) { i ->
            val entry = ui.builtIn[i]
            Column {
                Text(AndroidWorkflowStrings.ruleDefaultFormat(entry.text, entry.meaning, entry.defaultMeaning))
                if (canEdit) {
                    Row {
                        TextButton(onClick = { onEditBuiltIn(entry) }) { Text(Strings.EDIT) }
                        TextButton(onClick = { ui.save { store.setBuiltInDictionaryEntry(entry.text, null) } }) {
                            Text(AndroidUiStrings.RULE_DISABLE)
                        }
                        TextButton(onClick = { ui.save { store.resetBuiltInDictionaryEntry(entry.text) } }) {
                            Text(AndroidUiStrings.RULE_RESET)
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

private fun LazyListScope.categorizationRulesItems(
    session: CategorizationSession,
    onAdd: () -> Unit,
    onEdit: (Int) -> Unit,
) {
    val (dataset, ui, store, canEdit) = session
    item {
        Text(AndroidUiStrings.RULES_HEADER, style = MaterialTheme.typography.titleMedium)
        if (canEdit) TextButton(onClick = onAdd) { Text(AndroidUiStrings.RULE_ADD) }
    }
    items(ui.rules.size) { i ->
        val rule = ui.rules[i]
        val targetName =
            dataset.budgetItem(rule.budgetItemId)?.name ?: AndroidUiStrings.unavailableCategory(rule.budgetItemId)
        val merchant = rule.merchant ?: AndroidUiStrings.RULE_ANY_MERCHANT
        val contains = rule.contains ?: AndroidUiStrings.RULE_ANY_ITEM
        Column {
            Text("${i + 1}. $merchant / $contains → $targetName")
            if (canEdit) {
                Row {
                    TextButton(onClick = { onEdit(i) }) { Text(Strings.EDIT) }
                    TextButton(
                        enabled = i > 0,
                        onClick = {
                            ui.save { store.replaceRules(ui.rules.toMutableList().apply { add(i - 1, removeAt(i)) }) }
                        },
                    ) { Text("↑") }
                    TextButton(
                        enabled = i < ui.rules.lastIndex,
                        onClick = {
                            ui.save { store.replaceRules(ui.rules.toMutableList().apply { add(i + 1, removeAt(i)) }) }
                        },
                    ) { Text("↓") }
                    TextButton(onClick = {
                        ui.save { store.replaceRules(ui.rules.filterIndexed { idx, _ -> idx != i }) }
                    }) { Text(Strings.DELETE) }
                }
            }
            HorizontalDivider()
        }
    }
}

private fun LazyListScope.categorizationDictItems(
    session: CategorizationSession,
    onAdd: () -> Unit,
    onEdit: (Int) -> Unit,
) {
    val (dataset, ui, store, canEdit) = session
    item {
        Text(AndroidUiStrings.MY_DICTIONARY_HEADER, style = MaterialTheme.typography.titleMedium)
        if (canEdit) TextButton(onClick = onAdd) { Text(AndroidUiStrings.DICT_WORD_ADD) }
    }
    items(ui.dictionary.size) { i ->
        val entry = ui.dictionary[i]
        val targetName =
            dataset.budgetItem(entry.budgetItemId)?.name ?: AndroidUiStrings.unavailableCategory(entry.budgetItemId)
        Column {
            Text("${entry.text} → $targetName")
            if (canEdit) {
                Row {
                    TextButton(onClick = { onEdit(i) }) { Text(Strings.EDIT) }
                    TextButton(onClick = {
                        ui.save { store.replaceDictionary(ui.dictionary.filterIndexed { idx, _ -> idx != i }) }
                    }) { Text(Strings.DELETE) }
                }
            }
            HorizontalDivider()
        }
    }
}
