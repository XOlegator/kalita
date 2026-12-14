// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kalita.core.CurrencyCatalog
import kalita.i18n.I18n
import kalita.plugin.host.RateLookup
import kalita.presentation.Formatter
import kalita.presentation.RateStrings
import kalita.presentation.Strings
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
internal fun DictFormFields(
    initial: DictFormState,
    onSubmit: (DictFormSubmission) -> Unit,
    onCancel: () -> Unit,
    onLookupRate: suspend (name: String, cbId: String?) -> RateLookup,
) {
    var name by remember(initial) { mutableStateOf(initial.name) }
    var cbId by remember(initial) { mutableStateOf(initial.cbId) }
    var rate by remember(initial) { mutableStateOf("") }
    var hasClosedDate by remember(initial) { mutableStateOf(initial.closedOn != null) }
    var closedDate by remember(initial) { mutableStateOf(initial.closedOn ?: LocalDate.now()) }
    var rateNote by remember(initial, I18n.activeLanguageCode) { mutableStateOf(Strings.CURRENCY_RATE_HINT) }
    var fetching by remember(initial) { mutableStateOf(false) }
    var confirmNoRate by remember(initial) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isCurrency = initial.kind == DictionaryKind.Currencies
    val adding = initial.id == null
    val parsedRate = parseRate(rate)
    val rateInvalid = rate.isNotBlank() && parsedRate == null
    val effectiveClosedOn = if (initial.kind == DictionaryKind.Accounts && hasClosedDate) closedDate else null
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(Strings.NAME) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (initial.kind == DictionaryKind.Accounts) {
            DictAccountClosingSection(hasClosedDate, closedDate, { hasClosedDate = it }, { closedDate = it })
        }
        if (isCurrency) {
            val rateRow = NewRateRowState(rate, rateInvalid, rateNote, fetching, name.isNotBlank())
            DictCurrencyFieldsSection(
                DictCurrencySectionState(name, cbId, adding, rateRow),
                { cbId = it },
                { rate = it },
            ) {
                fetching = true
                scope.launch {
                    lookupRateQuote(name, cbId, onLookupRate) { foundRate, note ->
                        foundRate?.let { rate = it }
                        rateNote = note
                    }
                    fetching = false
                }
            }
        }
        val needsRateConfirm = isCurrency && adding && parsedRate == null
        DictFormButtons(name.isNotBlank() && !rateInvalid, onCancel) {
            if (needsRateConfirm) {
                confirmNoRate = true
            } else {
                onSubmit(DictFormSubmission(name, cbId, parsedRate, effectiveClosedOn))
            }
        }
    }
    if (confirmNoRate) {
        DictConfirmNoRateDialog({ confirmNoRate = false }) {
            confirmNoRate = false
            onSubmit(DictFormSubmission(name, cbId, null, effectiveClosedOn))
        }
    }
}

internal data class DictionaryDialogParams(
    val formState: DictFormState?,
    val confirmDelete: DictRow?,
    val onSubmitForm: (DictFormSubmission) -> Unit,
    val onClearForm: () -> Unit,
    val onClearDelete: () -> Unit,
)

private data class NewRateRowState(
    val rate: String,
    val rateInvalid: Boolean,
    val rateNote: String,
    val fetching: Boolean,
    val canLookup: Boolean,
)

@Composable
internal fun DictionaryDialogsOverlay(
    wide: Boolean,
    kind: DictionaryKind,
    dialog: DictionaryDialogParams,
    referenceCount: (DictionaryKind, Long) -> Int,
    callbacks: DictionaryCallbacks,
) {
    if (!wide) {
        dialog.formState?.let { fs ->
            AlertDialog(
                onDismissRequest = dialog.onClearForm,
                confirmButton = {},
                title = {
                    Text(
                        when {
                            fs.id != null -> Strings.EDIT
                            fs.parentId != null -> Strings.ADD_SUBLEVEL
                            else -> Strings.ADD
                        },
                    )
                },
                text = {
                    DictFormFields(
                        fs,
                        dialog.onSubmitForm,
                        onCancel = dialog.onClearForm,
                        onLookupRate = callbacks.onLookupRate,
                    )
                },
            )
        }
    }
    dialog.confirmDelete?.let { row ->
        val refCount = referenceCount(kind, row.id)
        AlertDialog(
            onDismissRequest = dialog.onClearDelete,
            title = { Text(Strings.CONFIRM_DELETE_TITLE) },
            text = {
                Text(
                    if (refCount > 0) {
                        Strings.confirmDeleteWithRefs(row.name ?: "?", refCount)
                    } else {
                        Strings.confirmDelete(row.name ?: "?")
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    // Fire-and-forget: the list recomposes from the controller's state, so a
                    // failed delete stays visible as the row simply still being there.
                    callbacks.onDelete(kind, row.id).let { }
                    dialog.onClearDelete()
                }) { Text(Strings.DELETE) }
            },
            dismissButton = { TextButton(onClick = dialog.onClearDelete) { Text(Strings.CANCEL) } },
        )
    }
}

@Composable
private fun DictConfirmNoRateDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(Strings.CURRENCY_NO_RATE_QUESTION) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(Strings.ADD) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    )
}

@Composable
private fun DictFormButtons(
    canSave: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(onClick = onCancel) { Text(Strings.CANCEL) }
        Button(enabled = canSave, onClick = onSave) { Text(Strings.SAVE) }
    }
}

private data class DictCurrencySectionState(
    val name: String,
    val cbId: String,
    val adding: Boolean,
    val rateRow: NewRateRowState,
)

@Composable
private fun DictCurrencyFieldsSection(
    state: DictCurrencySectionState,
    onCbIdChange: (String) -> Unit,
    onRateChange: (String) -> Unit,
    onLookup: () -> Unit,
) {
    DictCurrencyCodeField(state.name, state.cbId, onCbIdChange)
    if (state.adding) DictNewCurrencyRateRow(state.rateRow, onRateChange, onLookup)
}

/** Account closing date section (stored locally in Kalita settings, not in Data.mdb). */
@Composable
private fun DictAccountClosingSection(
    hasClosedDate: Boolean,
    closedDate: LocalDate,
    onToggleClosed: (Boolean) -> Unit,
    onDateChange: (LocalDate) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onToggleClosed(!hasClosedDate) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = hasClosedDate, onCheckedChange = onToggleClosed)
            Text(
                Strings.ACCOUNT_CLOSED_CHECK,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
        OperationDateField(
            date = closedDate,
            onDateChange = onDateChange,
            label = Strings.ACCOUNT_CLOSED_ON,
            enabled = hasClosedDate,
        )
        Text(
            Strings.ACCOUNT_CLOSED_HINT,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Currency helpers extracted to keep DictFormFields focused and under method limits. */
@Composable
private fun DictCurrencyCodeField(
    name: String,
    cbId: String,
    onCbIdChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = cbId,
        onValueChange = onCbIdChange,
        label = { Text(Strings.CURRENCY_CODE) },
        supportingText =
            if (cbId.isBlank()) {
                CurrencyCatalog.codeFor(name)?.let { code -> { Text(RateStrings.currencyCodeSuggested(code)) } }
            } else {
                null
            },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

@Composable
private fun DictNewCurrencyRateRow(
    state: NewRateRowState,
    onRateChange: (String) -> Unit,
    onLookup: () -> Unit,
) {
    val (rate, rateInvalid, rateNote, fetching, canLookup) = state
    Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = rate,
            onValueChange = onRateChange,
            label = { Text(Strings.CURRENCY_RATE_TODAY) },
            isError = rateInvalid,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f),
        )
        TextButton(enabled = !fetching && canLookup, onClick = onLookup) {
            Text(if (fetching) "…" else Strings.CURRENCY_RATE_FROM_INTERNET)
        }
    }
    Text(
        if (rateInvalid) Strings.CURRENCY_RATE_INVALID else rateNote,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** A typed rate: comma or point, spaces ignored; `null` unless it is a number greater than zero. */
internal fun parseRate(text: String): Double? =
    text
        .trim()
        .replace(',', '.')
        .replace(" ", "")
        .toDoubleOrNull()
        ?.takeIf { it > 0.0 }

private suspend fun lookupRateQuote(
    name: String,
    cbId: String,
    onLookupRate: suspend (name: String, cbId: String?) -> RateLookup,
    onResult: (String?, String) -> Unit,
) {
    when (val found = onLookupRate(name.trim(), cbId.trim().ifEmpty { null })) {
        is RateLookup.Found ->
            onResult(
                found.value.toPlainString(),
                RateStrings.currencyRateFound(found.sourceName, Formatter.date(found.date)),
            )
        is RateLookup.Unavailable -> onResult(null, found.reason)
    }
}
