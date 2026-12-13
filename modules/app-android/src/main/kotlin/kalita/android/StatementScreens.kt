// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kalita.core.Dataset
import kalita.plugin.reconcile.BankMappingStore
import kalita.plugin.reconcile.CategoryRule
import kalita.presentation.AndroidStatementStrings
import kalita.presentation.AndroidWorkflowStrings
import kalita.presentation.Strings
import java.math.BigDecimal

private const val PERCENT_MAX = 100.0

internal fun saveBankMappings(
    store: BankMappingStore,
    original: BankMappingStore.Mappings,
    accounts: Map<String, Long?>,
    currencies: Map<String, Long?>,
) {
    accounts.forEach { (key, value) -> if (original.accounts[key] != value) store.setAccount(key, value) }
    currencies.forEach { (key, value) -> if (original.currencies[key] != value) store.setCurrency(key, value) }
}

internal fun rateTolerancePercent(text: String): Double? =
    text
        .trim()
        .replace(',', '.')
        .toDoubleOrNull()
        ?.takeIf { it.isFinite() && it in 0.0..PERCENT_MAX }
        ?.div(PERCENT_MAX)

internal fun amountToleranceValue(text: String): BigDecimal? =
    text
        .trim()
        .replace(',', '.')
        .toBigDecimalOrNull()
        ?.takeIf { it.signum() >= 0 }

@Composable
internal fun BankMappingsScreen(
    dataset: Dataset,
    controller: AndroidAppController,
    onBack: () -> Unit,
) {
    val store = controller.bankMappings() ?: return
    val loaded = remember { runCatching { store.read() } }
    val original = loaded.getOrNull()
    var accounts by remember { mutableStateOf(original?.accounts?.mapValues { it.value as Long? }.orEmpty()) }
    var currencies by remember { mutableStateOf(original?.currencies?.mapValues { it.value as Long? }.orEmpty()) }
    var error by remember { mutableStateOf(loaded.exceptionOrNull()?.let { it.message ?: it.toString() }) }
    val availableAccounts = remember(dataset) { dataset.accounts.filter { !it.deleted } }
    val availableCurrencies = remember(dataset) { dataset.currencies.filter { !it.deleted } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text(Strings.BANK_MAPPINGS_TITLE)
        if (original != null) {
            if (accounts.isEmpty() && currencies.isEmpty()) Text(AndroidStatementStrings.SAVED_MAPPINGS_NONE)
            MappingSection(
                group =
                    MappingGroup(
                        title = AndroidStatementStrings.BANK_ACCOUNTS_TITLE,
                        missingLabel = AndroidStatementStrings.UNAVAILABLE,
                        entries = accounts,
                        items = availableAccounts,
                        itemId = { it.id },
                        itemName = { it.name ?: "id:${it.id}" },
                    ),
                onChange = { key, id -> accounts = accounts + (key to id) },
            )
            MappingSection(
                group =
                    MappingGroup(
                        title = AndroidStatementStrings.BANK_CURRENCIES_TITLE,
                        missingLabel = AndroidStatementStrings.UNAVAILABLE,
                        entries = currencies,
                        items = availableCurrencies,
                        itemId = { it.id },
                        itemName = { it.name ?: "id:${it.id}" },
                    ),
                onChange = { key, id -> currencies = currencies + (key to id) },
            )
        }
        error?.let { Text(it) }
        Row {
            TextButton(onClick = onBack) { Text(Strings.CANCEL) }
            if (original != null) {
                Button(onClick = {
                    runCatching { saveBankMappings(store, original, accounts, currencies) }
                        .onSuccess { onBack() }
                        .onFailure { error = it.message ?: it.toString() }
                }) { Text(Strings.SAVE) }
            }
        }
    }
}

private data class MappingGroup<T>(
    val title: String,
    val missingLabel: String,
    val entries: Map<String, Long?>,
    val items: List<T>,
    val itemId: (T) -> Long,
    val itemName: (T) -> String,
)

private data class RuleRowEntry(
    val index: Int,
    val lastIndex: Int,
    val rule: CategoryRule,
)

private data class RuleRowCallbacks(
    val onUpdate: (CategoryRule) -> Unit,
    val onMove: (Int, Int) -> Unit,
    val onDelete: () -> Unit,
)

@Composable
private fun <T> MappingSection(
    group: MappingGroup<T>,
    onChange: (String, Long?) -> Unit,
) {
    if (group.entries.isEmpty()) return
    Text(group.title)
    group.entries.forEach { (key, id) ->
        val selected = group.items.firstOrNull { group.itemId(it) == id }
        val display = selected?.let(group.itemName) ?: if (id == null) "—" else "${group.missingLabel}: id:$id"
        ClearablePickerField(
            label = key,
            selectedText = display,
            items = group.items,
            itemText = group.itemName,
            onPick = { picked -> onChange(key, picked?.let(group.itemId)) },
        )
    }
}

@Composable
internal fun CategoryRulesScreen(
    dataset: Dataset,
    controller: AndroidAppController,
    onBack: () -> Unit,
) {
    val store = controller.categoryRules() ?: return
    var rules by remember { mutableStateOf(store.read()) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text(AndroidWorkflowStrings.RULES_PRIORITY_HINT)
        rules.forEachIndexed { index, rule ->
            CategoryRuleRow(
                dataset = dataset,
                entry = RuleRowEntry(index, rules.lastIndex, rule),
                callbacks =
                    RuleRowCallbacks(
                        onUpdate = { updated -> rules = rules.toMutableList().also { it[index] = updated } },
                        onMove = { from, to -> rules = rules.toMutableList().apply { add(to, removeAt(from)) } },
                        onDelete = { rules = rules.filterIndexed { i, _ -> i != index } },
                    ),
            )
        }
        TextButton(onClick = {
            rules = rules + CategoryRule(CategoryRule.Field.MERCHANT, CategoryRule.Match.CONTAINS, "", null, null)
        }) { Text(Strings.ADD) }
        error?.let { Text(it) }
        Row {
            TextButton(onClick = onBack) { Text(Strings.CANCEL) }
            Button(onClick = {
                val bad = rules.withIndex().filter { !it.value.usable }.map { it.index + 1 }
                if (bad.isNotEmpty()) {
                    error = AndroidStatementStrings.rulesInvalid(bad.joinToString())
                } else {
                    runCatching {
                        store.write(rules)
                        onBack()
                    }.onFailure { error = it.message }
                }
            }) { Text(Strings.SAVE) }
        }
    }
}

@Composable
private fun CategoryRuleRow(
    dataset: Dataset,
    entry: RuleRowEntry,
    callbacks: RuleRowCallbacks,
) {
    val (index, lastIndex, rule) = entry
    val (onUpdate, onMove, onDelete) = callbacks
    HorizontalDivider()
    Text(AndroidStatementStrings.ruleNumber(index + 1))
    PickerField(Strings.RULE_FIELD, rule.field.name, CategoryRule.Field.entries, { it.name }) {
        onUpdate(rule.copy(field = it))
    }
    PickerField(Strings.RULE_MATCH, rule.match.name, CategoryRule.Match.entries, { it.name }) {
        onUpdate(rule.copy(match = it))
    }
    OutlinedTextField(
        value = rule.pattern,
        onValueChange = { onUpdate(rule.copy(pattern = it)) },
        label = { Text(Strings.RULE_PATTERN) },
        modifier = Modifier.fillMaxWidth(),
    )
    ClearablePickerField(
        label = Strings.BUDGET_ITEM,
        selectedText = dataset.budgetItem(rule.budgetItemId)?.name ?: "—",
        items = dataset.budgetItems.filter { !it.deleted },
        itemText = { it.name ?: "id:${it.id}" },
        onPick = { item -> onUpdate(rule.copy(budgetItemId = item?.id)) },
    )
    ClearablePickerField(
        label = Strings.COUNTERPARTY,
        selectedText = dataset.counterparty(rule.counterpartyId)?.name ?: "—",
        items = dataset.counterparties.filter { !it.deleted },
        itemText = { it.name ?: "id:${it.id}" },
        onPick = { item -> onUpdate(rule.copy(counterpartyId = item?.id)) },
    )
    TextButton(onClick = { onUpdate(rule.copy(budgetItemId = null, counterpartyId = null)) }) {
        Text(AndroidStatementStrings.STATEMENT_CLEAR_ASSIGNMENTS)
    }
    Row {
        TextButton(enabled = index > 0, onClick = { onMove(index, index - 1) }) { Text("↑") }
        TextButton(enabled = index < lastIndex, onClick = { onMove(index, index + 1) }) { Text("↓") }
        TextButton(onClick = onDelete) { Text(Strings.DELETE) }
    }
}
