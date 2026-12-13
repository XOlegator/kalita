// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import kalita.presentation.AndroidScreenStrings
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AppStrings
import kalita.presentation.Formatter
import kalita.presentation.Strings
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private val AMOUNT_INPUT_PATTERN = Regex("""^\d*([.,]\d{0,4})?$""")

internal enum class ShortcutSection { Recent, Frequent }

internal fun toggleShortcutSection(
    current: ShortcutSection?,
    tapped: ShortcutSection,
): ShortcutSection? = if (current == tapped) null else tapped

/**
 * Validates raw user text in the operation amount input: strips whitespace, accepts at most
 * 4 decimal places (matching Jet 4 Currency), and returns the normalized text plus its parsed
 * [BigDecimal], or `null` if the edit should be rejected.
 */
internal fun acceptAmountInput(rawText: String): Pair<String, BigDecimal?>? {
    val compact = rawText.replace("\u00A0", "").replace(" ", "")
    return if (AMOUNT_INPUT_PATTERN.matches(compact)) {
        compact to Formatter.parseAmount(compact)
    } else {
        null
    }
}

/**
 * Returns true when [text] already represents [draftAmount] numerically (including incomplete
 * typing states like `""` or `"."` when `draftAmount == null`), so external sync doesn't fight
 * the user's cursor or trailing separator.
 */
internal fun amountMatchesDraft(
    text: String,
    draftAmount: BigDecimal?,
): Boolean {
    val currentParsed = Formatter.parseAmount(text)
    return when {
        draftAmount == null -> currentParsed == null
        currentParsed == null -> false
        else -> draftAmount.compareTo(currentParsed) == 0
    }
}

@Composable
internal fun OperationAmountField(
    amountText: String,
    onAmountTextChange: (String) -> Unit,
    onOpenCalculator: () -> Unit,
) {
    OutlinedTextField(
        value = amountText,
        onValueChange = onAmountTextChange,
        label = { Text(Strings.AMOUNT) },
        trailingIcon = { TextButton(onClick = onOpenCalculator) { Text(Strings.CALCULATOR) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun OperationDateField(
    date: LocalDate?,
    onDateChange: (LocalDate) -> Unit,
    label: String = Strings.DATE,
    enabled: Boolean = true,
) {
    var pickingDate by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = date?.let(Formatter::date).orEmpty(),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
            trailingIcon = {
                Icon(
                    painterResource(R.drawable.material_calendar_month),
                    contentDescription = AppStrings.CHOOSE,
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        // A read-only OutlinedTextField has no tap callback of its own — a transparent overlay
        // matching the field size opens the date picker when tapping anywhere on the field.
        if (enabled) {
            Box(
                modifier =
                    Modifier.matchParentSize().clickable(onClickLabel = AppStrings.CHOOSE) {
                        pickingDate = true
                    },
            )
        }
    }
    if (pickingDate && enabled) {
        OperationDatePickerDialog(
            initial = date ?: LocalDate.now(),
            onDismiss = { pickingDate = false },
            onPick = { picked ->
                onDateChange(picked)
                pickingDate = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OperationDatePickerDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
) {
    val pickerState =
        rememberDatePickerState(
            initialSelectedDateMillis = initial.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                pickerState.selectedDateMillis?.let {
                    onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                } ?: onDismiss()
            }) { Text(AppStrings.OK) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    val todayMillis =
                        LocalDate
                            .now()
                            .atStartOfDay()
                            .toInstant(ZoneOffset.UTC)
                            .toEpochMilli()
                    pickerState.selectedDateMillis = todayMillis
                    pickerState.displayedMonthMillis = todayMillis
                }) { Text(AndroidScreenStrings.TODAY_BUTTON) }
                TextButton(onClick = onDismiss) { Text(Strings.CANCEL) }
            }
        },
    ) { DatePicker(state = pickerState) }
}

@Composable
internal fun ShortcutToggleChip(
    label: String,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = expanded,
        onClick = onClick,
        label = { Text(label) },
        trailingIcon = { Text(if (expanded) "▴" else "▾") },
        modifier =
            Modifier.semantics {
                stateDescription = if (expanded) AndroidUiStrings.STATE_ON else AndroidUiStrings.STATE_OFF
            },
    )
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
