// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kalita.core.BudgetItem
import kalita.presentation.AndroidWorkflowStrings
import kalita.presentation.Strings

private const val MAX_TREE_DEPTH = 5
private const val TREE_INDENT_DP = 16

internal data class BudgetTreeCallbacks(
    val onSelect: (BudgetItem) -> Unit,
    val onDismiss: () -> Unit,
    val onClear: (() -> Unit)? = null,
    val onToggle: (Long) -> Unit = {},
    val itemLabel: (BudgetItem) -> String = { it.name ?: "id:${it.id}" },
)

private data class BudgetTreeSelection(
    val selectedIds: Set<Long>,
    val multiSelect: Boolean,
)

internal data class BudgetFieldPickerOptions(
    val items: List<BudgetItem>,
    val selectedId: Long?,
    val onPick: (BudgetItem?) -> Unit,
    val allowClear: Boolean = false,
    val itemLabel: (BudgetItem) -> String = { it.name ?: "id:${it.id}" },
)

/**
 * Full-screen budget item picker for the phone: a collapsible tree instead of a flat list of
 * long «A → B → C» paths. Built for a thumb — every row is at least 56 dp tall; the chevron at
 * the left is its own 56 dp target that only opens/closes the branch, the rest of the row picks
 * the item (any level may be picked, as on the desktop). Search shows matches with their parents.
 * The currently chosen item is highlighted and its branches start open and scrolled into view.
 */
@Composable
fun BudgetItemPickerDialog(
    items: List<BudgetItem>,
    selectedId: Long?,
    onSelect: (BudgetItem) -> Unit,
    onDismiss: () -> Unit,
    /** When set, a «Без статьи» row at the top lets the user clear the choice. */
    onClear: (() -> Unit)? = null,
) {
    BudgetItemTreeDialog(
        items = items,
        selectedIds = listOfNotNull(selectedId).toSet(),
        callbacks = BudgetTreeCallbacks(onSelect, onDismiss, onClear),
        multiSelect = false,
    )
}

@Composable
fun BudgetItemMultiPickerDialog(
    items: List<BudgetItem>,
    selectedIds: Set<Long>,
    onChange: (Set<Long>) -> Unit,
    onDismiss: () -> Unit,
    itemLabel: (BudgetItem) -> String = { it.name ?: "id:${it.id}" },
) {
    BudgetItemTreeDialog(
        items = items,
        selectedIds = selectedIds,
        callbacks =
            BudgetTreeCallbacks(
                onSelect = { onChange(BudgetPickerTree.toggle(selectedIds, it.id)) },
                onDismiss = onDismiss,
                itemLabel = itemLabel,
            ),
        multiSelect = true,
    )
}

@Composable
private fun BudgetItemTreeDialog(
    items: List<BudgetItem>,
    selectedIds: Set<Long>,
    callbacks: BudgetTreeCallbacks,
    multiSelect: Boolean,
) {
    var expanded by remember { mutableStateOf(BudgetPickerTree.initiallyExpanded(items, selectedIds)) }
    var query by remember { mutableStateOf("") }
    val rows = remember(items, expanded, query) { BudgetPickerTree.rows(items, expanded, query) }
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) {
        val at = rows.indexOfFirst { it.item.id in selectedIds }
        if (at > 0) listState.scrollToItem(maxOf(0, at - 2))
    }
    Dialog(
        onDismissRequest = callbacks.onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
                BudgetTreeHeader(query, { query = it }, multiSelect, callbacks.onDismiss)
                HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
                BudgetTreeRowList(
                    listState = listState,
                    rows = rows,
                    selection = BudgetTreeSelection(selectedIds, multiSelect),
                    callbacks = callbacks.copy(onToggle = { id -> expanded = BudgetPickerTree.toggle(expanded, id) }),
                )
            }
        }
    }
}

@Composable
private fun BudgetTreeHeader(
    query: String,
    onQueryChange: (String) -> Unit,
    multiSelect: Boolean,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(Strings.BUDGET_ITEM, style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(if (multiSelect) AndroidWorkflowStrings.PICKER_DONE else Strings.CANCEL)
        }
    }
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        label = { Text(Strings.SEARCH) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
}

@Composable
private fun BudgetTreeRowList(
    listState: androidx.compose.foundation.lazy.LazyListState,
    rows: List<BudgetPickerRow>,
    selection: BudgetTreeSelection,
    callbacks: BudgetTreeCallbacks,
) {
    val selectedIds = selection.selectedIds
    val multiSelect = selection.multiSelect
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        callbacks.onClear?.let { onClear ->
            item(key = "clear") {
                Text(
                    Strings.BUDGET_ITEM_CLEAR,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clickable(onClick = onClear)
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        items(rows, key = { it.item.id }) { row ->
            BudgetPickerRowView(
                row = row,
                selected = row.item.id in selectedIds,
                multiSelect = multiSelect,
                callbacks = callbacks,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun BudgetPickerRowView(
    row: BudgetPickerRow,
    selected: Boolean,
    multiSelect: Boolean,
    callbacks: BudgetTreeCallbacks,
) {
    val background = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    val onPick = { callbacks.onSelect(row.item) }
    val onToggle = { callbacks.onToggle(row.item.id) }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).background(background),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Indent by level, but cap it so deep trees stay readable on a narrow screen.
        Box(modifier = Modifier.size(width = (minOf(row.depth, MAX_TREE_DEPTH) * TREE_INDENT_DP).dp, height = 1.dp))
        Box(
            modifier =
                Modifier
                    .size(56.dp)
                    .then(
                        if (row.hasChildren) {
                            Modifier.clickable(onClick = onToggle).semantics {
                                contentDescription =
                                    if (row.expanded) AndroidWorkflowStrings.COLLAPSE else AndroidWorkflowStrings.EXPAND
                            }
                        } else {
                            Modifier
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (row.hasChildren) Text(if (row.expanded) "▾" else "▸", style = MaterialTheme.typography.titleLarge)
        }
        if (multiSelect) Checkbox(checked = selected, onCheckedChange = { onPick() })
        Text(
            text = callbacks.itemLabel(row.item),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (row.hasChildren) FontWeight.Medium else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .clickable(onClick = onPick)
                    .padding(end = 16.dp)
                    .padding(vertical = 16.dp),
        )
    }
}

/** A read-only form field showing the chosen item's full path; a tap opens [BudgetItemPickerDialog]. */
@Composable
fun BudgetItemField(
    label: String,
    selectedText: String,
    items: List<BudgetItem>,
    selectedId: Long?,
    onSelect: (BudgetItem) -> Unit,
) {
    BudgetItemFieldBox(
        label = label,
        selectedText = selectedText,
        options = BudgetFieldPickerOptions(items, selectedId, { picked -> picked?.let(onSelect) }, allowClear = false),
    )
}

@Composable
internal fun ClearableBudgetItemField(
    label: String,
    selectedText: String,
    items: List<BudgetItem>,
    selectedId: Long?,
    onPick: (BudgetItem?) -> Unit,
) {
    BudgetItemFieldBox(label, selectedText, BudgetFieldPickerOptions(items, selectedId, onPick, allowClear = true))
}

@Composable
internal fun BudgetItemFieldBox(
    label: String,
    selectedText: String,
    options: BudgetFieldPickerOptions,
) {
    val (items, selectedId, onPick, allowClear, itemLabel) = options
    var open by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = selectedText,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { Text("▾", modifier = Modifier.padding(end = 12.dp)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Box(modifier = Modifier.matchParentSize().clickable { open = true })
    }
    if (open) {
        BudgetItemTreeDialog(
            items = items,
            selectedIds = listOfNotNull(selectedId).toSet(),
            callbacks =
                BudgetTreeCallbacks(
                    onSelect = {
                        open = false
                        onPick(it)
                    },
                    onDismiss = { open = false },
                    onClear =
                        if (allowClear) {
                            {
                                open = false
                                onPick(null)
                            }
                        } else {
                            null
                        },
                    itemLabel = itemLabel,
                ),
            multiSelect = false,
        )
    }
}
