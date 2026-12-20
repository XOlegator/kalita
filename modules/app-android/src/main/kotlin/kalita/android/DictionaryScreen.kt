// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kalita.core.CurrencyCatalog
import kalita.presentation.AndroidScreenStrings
import kalita.presentation.DesktopStrings
import kalita.presentation.DictionaryState
import kalita.presentation.Formatter
import kalita.presentation.RateStrings
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import java.time.LocalDate

private fun rowsFor(
    kind: DictionaryKind,
    state: DictionaryState,
): List<DictRow> =
    when (kind) {
        DictionaryKind.Accounts -> state.accounts.map { DictRow(it.id, it.name, it.deleted) }
        DictionaryKind.Counterparties -> state.counterparties.map { DictRow(it.id, it.name, it.deleted) }
        DictionaryKind.Currencies -> state.currencies.map { DictRow(it.id, it.name, it.deleted) }
        DictionaryKind.BudgetItems ->
            state.budgetTree.preorder().map { item ->
                DictRow(item.id, item.name, item.deleted, depth = state.budgetTree.path(item.id).size - 1)
            }
    }

private data class DictPaneContext(
    val wide: Boolean,
    val kind: DictionaryKind,
    val state: DictionaryState,
    val readOnly: Boolean,
    val baseCurrency: Pair<Long?, Boolean>,
)

private data class DictListActions(
    val onSetBaseCurrency: (Long?) -> Unit,
    val onEditRow: (DictRow) -> Unit,
    val onAddSublevel: (DictRow) -> Unit,
    val onRequestDelete: (DictRow) -> Unit,
    val onRestore: (DictRow) -> Unit,
    val onAddRoot: () -> Unit,
)

private data class DictRowMeta(
    val readOnly: Boolean,
    val allowSublevel: Boolean,
    val note: String?,
    val closedOn: LocalDate? = null,
    val baseAction: Pair<String, () -> Unit>?,
)

private class DictRowActions(
    val onTap: () -> Unit,
    val onAddSublevel: () -> Unit,
    val onDelete: () -> Unit,
    val onRestore: () -> Unit,
)

/**
 * FR-A6 (dev_plan.md Этап 10): view/add/edit/soft-delete the three flat dictionaries and the
 * budget item tree, with tablet split view (FR-A8).
 */
@Composable
fun DictionaryScreen(
    state: DictionaryState,
    readOnly: Boolean,
    referenceCount: (DictionaryKind, Long) -> Int,
    baseCurrency: Pair<Long?, Boolean>,
    callbacks: DictionaryCallbacks,
) {
    var kind by remember { mutableStateOf(DictionaryKind.Accounts) }
    var formState by remember { mutableStateOf<DictFormState?>(null) }
    var confirmDelete by remember { mutableStateOf<DictRow?>(null) }
    val wide = isWideScreen()
    val submitForm: (DictFormSubmission) -> Unit = { submission ->
        formState?.let { fs ->
            if (submitDictionaryForm(fs, submission, callbacks)) formState = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        DictionaryTopChrome(
            kind = kind,
            state = state,
            baseCurrencyId = baseCurrency.first,
            onSelectKind = { entry ->
                kind = entry
                formState = null
            },
            callbacks = callbacks,
        )
        val pane = DictPaneContext(wide, kind, state, readOnly, baseCurrency)
        DictionaryBodyPane(
            pane = pane,
            activeForm = formState,
            callbacks = callbacks,
            onSetForm = { formState = it },
            onRequestDelete = { confirmDelete = it },
        )
    }
    DictionaryDialogsOverlay(
        wide = wide,
        kind = kind,
        dialog =
            DictionaryDialogParams(
                formState = formState,
                confirmDelete = confirmDelete,
                onSubmitForm = submitForm,
                onClearForm = { formState = null },
                onClearDelete = { confirmDelete = null },
            ),
        referenceCount = referenceCount,
        callbacks = callbacks,
    )
}

@Composable
private fun DictionaryBodyPane(
    pane: DictPaneContext,
    activeForm: DictFormState?,
    callbacks: DictionaryCallbacks,
    onSetForm: (DictFormState?) -> Unit,
    onRequestDelete: (DictRow) -> Unit,
) {
    val wide = pane.wide
    val kind = pane.kind
    val state = pane.state
    val listContent: @Composable () -> Unit = {
        DictionaryRowList(
            pane = pane,
            listActions =
                DictListActions(
                    onSetBaseCurrency = callbacks.onSetBaseCurrency,
                    onEditRow = { row ->
                        val closedOn =
                            if (kind == DictionaryKind.Accounts) {
                                state.accounts.firstOrNull { it.id == row.id }?.closedOn
                            } else {
                                null
                            }
                        onSetForm(
                            DictFormState(
                                kind,
                                id = row.id,
                                name = row.name.orEmpty(),
                                cbId = rowCbId(kind, state, row.id),
                                closedOn = closedOn,
                            ),
                        )
                    },
                    onAddSublevel = { row -> onSetForm(DictFormState(kind, parentId = row.id)) },
                    onRequestDelete = onRequestDelete,
                    onRestore = { row ->
                        // Fire-and-forget: the list recomposes from the controller's state, so a
                        // failed restore stays visible as the row simply not coming back.
                        callbacks.onRestore(kind, row.id).let { }
                    },
                    onAddRoot = { onSetForm(DictFormState(kind)) },
                ),
        )
    }
    if (wide && activeForm != null) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f)) { listContent() }
            VerticalDivider()
            Column(Modifier.weight(1f).padding(16.dp)) {
                val onSubmit: (DictFormSubmission) -> Unit = { submission ->
                    if (submitDictionaryForm(activeForm, submission, callbacks)) onSetForm(null)
                }
                DictFormFields(activeForm, onSubmit, { onSetForm(null) }, callbacks.onLookupRate)
            }
        }
    } else {
        listContent()
    }
}

private fun submitDictionaryForm(
    fs: DictFormState,
    submission: DictFormSubmission,
    callbacks: DictionaryCallbacks,
): Boolean {
    val trimmedName = submission.name.trim()
    if (trimmedName.isEmpty()) return false
    val code =
        if (fs.kind == DictionaryKind.Currencies) {
            CurrencyCatalog.codeOrSuggestion(trimmedName, submission.cbId)
        } else {
            null
        }
    return when {
        fs.id != null && fs.kind == DictionaryKind.Accounts ->
            submitAccountEdit(fs, trimmedName, submission.closedOn, callbacks)
        fs.id != null ->
            callbacks.onEdit(fs.kind, fs.id, trimmedName, code) is SubmitResult.Applied
        fs.kind == DictionaryKind.Accounts ->
            callbacks.onAddAccount(trimmedName, submission.closedOn) is SubmitResult.Applied
        else ->
            callbacks.onAdd(fs.kind, fs.parentId, trimmedName, code, submission.rate) is SubmitResult.Applied
    }
}

private fun submitAccountEdit(
    fs: DictFormState,
    trimmedName: String,
    newClosedOn: LocalDate?,
    callbacks: DictionaryCallbacks,
): Boolean {
    val id = checkNotNull(fs.id)
    val renamed =
        if (trimmedName != fs.name) {
            callbacks.onEdit(DictionaryKind.Accounts, id, trimmedName, null) is SubmitResult.Applied
        } else {
            true
        }
    if (renamed && newClosedOn != fs.closedOn) {
        callbacks.onSetAccountClosingDate(id, newClosedOn)
    }
    return renamed
}

private fun rowCbId(
    kind: DictionaryKind,
    state: DictionaryState,
    rowId: Long,
): String =
    if (kind == DictionaryKind.Currencies) {
        state.currencies
            .firstOrNull { it.id == rowId }
            ?.cbId
            .orEmpty()
    } else {
        ""
    }

@Composable
private fun DictionaryTopChrome(
    kind: DictionaryKind,
    state: DictionaryState,
    baseCurrencyId: Long?,
    onSelectKind: (DictionaryKind) -> Unit,
    callbacks: DictionaryCallbacks,
) {
    // Top app bar per the «Справочники · Счета» mockup: back zone, title, accent «Отмена».
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(start = 4.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = callbacks.onBack) { Text("←", style = MaterialTheme.typography.titleLarge) }
            Text(
                AndroidScreenStrings.DICTIONARIES_TITLE,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = callbacks.onBack) { Text(Strings.CANCEL) }
        }
    }
    SecondaryScrollableTabRow(selectedTabIndex = kind.ordinal) {
        for (entry in DictionaryKind.entries) {
            Tab(selected = kind == entry, onClick = { onSelectKind(entry) }, text = { Text(entry.title) })
        }
    }
    OutlinedTextField(
        value = state.searchQuery,
        onValueChange = callbacks.onSearchChange,
        placeholder = { Text(Strings.SEARCH) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                disabledBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
    )
    FilterChip(
        selected = state.showDeleted,
        onClick = { callbacks.onShowDeletedChange(!state.showDeleted) },
        label = { Text(Strings.SHOW_DELETED) },
        modifier = Modifier.padding(horizontal = 14.dp),
    )
    if (kind == DictionaryKind.Currencies) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { TextButton(onClick = callbacks.onOpenRates) { Text("${Strings.RATES_TITLE}…") } }
        if (baseCurrencyId == null) {
            Text(
                Strings.BASE_CURRENCY_NONE,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun DictionaryRowList(
    pane: DictPaneContext,
    listActions: DictListActions,
) {
    val kind = pane.kind
    val state = pane.state
    val readOnly = pane.readOnly
    val (baseCurrencyId, baseCurrencyExplicit) = pane.baseCurrency
    val rows = rowsFor(kind, state)
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(rows, key = { it.id }) { row ->
                val isBase = kind == DictionaryKind.Currencies && row.id == baseCurrencyId
                val baseAction =
                    when {
                        kind != DictionaryKind.Currencies -> null
                        isBase && baseCurrencyExplicit ->
                            Strings.BASE_CURRENCY_AUTO to
                                { listActions.onSetBaseCurrency(null) }
                        !isBase -> Strings.BASE_CURRENCY_SET to { listActions.onSetBaseCurrency(row.id) }
                        else -> null
                    }
                val closedOn =
                    if (kind == DictionaryKind.Accounts) {
                        state.accounts.firstOrNull { it.id == row.id }?.closedOn
                    } else {
                        null
                    }
                DictRowItem(
                    row = row,
                    meta =
                        DictRowMeta(
                            readOnly = readOnly,
                            allowSublevel = kind == DictionaryKind.BudgetItems,
                            note = if (isBase) RateStrings.baseCurrencyMark(baseCurrencyExplicit) else null,
                            closedOn = closedOn,
                            baseAction = baseAction,
                        ),
                    actions =
                        DictRowActions(
                            onTap = { if (!readOnly && !row.deleted) listActions.onEditRow(row) },
                            onAddSublevel = { listActions.onAddSublevel(row) },
                            onDelete = { listActions.onRequestDelete(row) },
                            onRestore = { listActions.onRestore(row) },
                        ),
                )
            }
        }
        if (!readOnly) {
            Button(
                onClick = listActions.onAddRoot,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth().padding(14.dp),
            ) { Text(Strings.ADD) }
        }
    }
}

@Composable
private fun DictRowItem(
    row: DictRow,
    meta: DictRowMeta,
    actions: DictRowActions,
) {
    val (readOnly, allowSublevel, note, closedOn, baseAction) = meta
    // Card row per the mockup: rounded container, name, optional badge, ⋮ menu.
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.padding(start = (row.depth * 12).dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier =
                    Modifier.weight(1f).let {
                        if (!readOnly && !row.deleted) it.clickable(onClick = actions.onTap) else it
                    },
            ) {
                Column {
                    Text(
                        (row.name ?: "—") + if (row.deleted) DesktopStrings.DELETED_BADGE else "",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    note?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    closedOn?.let {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text(
                                Strings.accountClosedMark(Formatter.date(it)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            if (!readOnly) {
                DictRowMenu(row.deleted, allowSublevel, baseAction, actions)
            }
        }
    }
}

@Composable
private fun DictRowMenu(
    deleted: Boolean,
    allowSublevel: Boolean,
    baseAction: Pair<String, () -> Unit>?,
    actions: DictRowActions,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menuExpanded = true }) { Text("⋮") }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            if (deleted) {
                DropdownMenuItem(text = { Text(Strings.RESTORE) }, onClick = {
                    menuExpanded = false
                    actions.onRestore()
                })
            } else {
                if (allowSublevel) {
                    DropdownMenuItem(text = { Text(Strings.ADD_SUBLEVEL) }, onClick = {
                        menuExpanded = false
                        actions.onAddSublevel()
                    })
                }
                baseAction?.let { (label, action) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        menuExpanded = false
                        action()
                    })
                }
                DropdownMenuItem(text = { Text(Strings.DELETE) }, onClick = {
                    menuExpanded = false
                    actions.onDelete()
                })
            }
        }
    }
}
