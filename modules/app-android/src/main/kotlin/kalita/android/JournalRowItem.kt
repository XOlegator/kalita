// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kalita.core.Dataset
import kalita.core.JournalColumn
import kalita.core.JournalRow
import kalita.core.OperationKind
import kalita.presentation.AndroidScreenStrings
import kalita.presentation.JournalRowFormatter
import kalita.presentation.Strings

internal const val ROW_MARKER_WIDTH_DP = 3
private const val EXPENSE_TINT_ALPHA = 0.32f
private const val INCOME_TINT_DARK_ARGB = 0xFF264526L
private const val INCOME_TINT_LIGHT_ARGB = 0xFFD6F5D6L
private const val TRANSFER_TINT_DARK_ARGB = 0xFF3E3052L
private const val TRANSFER_TINT_LIGHT_ARGB = 0xFFE6DCFAL
private const val INCOME_MARKER_DARK_ARGB = 0xFF9ADB9AL
private const val INCOME_MARKER_LIGHT_ARGB = 0xFF246B29L
private const val EXPENSE_MARKER_DARK_ARGB = 0xFFFFB4ABL
private const val EXPENSE_MARKER_LIGHT_ARGB = 0xFFB3261EL
private const val TRANSFER_MARKER_DARK_ARGB = 0xFFD4B8FFL
private const val TRANSFER_MARKER_LIGHT_ARGB = 0xFF69459BL
private const val ROW_MENU_DARK_CONTAINER_ARGB = 0xFF3A4048L

internal data class JournalRowActions(
    val onOpen: (JournalRow) -> Unit,
    val onEdit: (JournalRow) -> Unit,
    val onCopy: (JournalRow) -> Unit,
    val onDelete: (JournalRow) -> Unit,
    val onRestore: (JournalRow) -> Unit,
)

/** FR-A4: tapping a (non-deleted, writable) row edits it directly — the overflow menu covers the
 * actions a tap can't express: copy, soft-delete, or (for an already-deleted row, shown only when
 * "Показать удалённые" is on) restore. */
@Composable
internal fun JournalRowItem(
    dataset: Dataset,
    row: JournalRow,
    readOnly: Boolean,
    actions: JournalRowActions,
) {
    val kind = dataset.operationType(row.operation.typeId)?.kind
    val dark = isSystemInDarkTheme()
    val (tint, marker) =
        rowColors(kind, dark, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.outline)
    val rowModifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(tint)
            .drawBehind { drawRect(marker, size = Size(ROW_MARKER_WIDTH_DP.dp.toPx(), size.height)) }
            .clickable(onClick = { actions.onOpen(row) })

    Row(modifier = rowModifier, verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Strings
                .operationTypeName(dataset.operationType(row.operation.typeId))
                .takeIf { it.isNotEmpty() }
                ?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    JournalRowFormatter.cellText(dataset, row, JournalColumn.BudgetItem),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
                Column(modifier = Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.End) {
                    Text(
                        row.values.signedAmount?.let(::journalAmount) ?: "—",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.End,
                    )
                    Text(
                        dataset.currency(row.operation.currencyId)?.name ?: "—",
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.End,
                    )
                }
            }
            val comment = rowComment(dataset, row, kind)
            if (comment.isNotEmpty()) Text(comment, style = MaterialTheme.typography.bodySmall)
        }
        if (!readOnly) JournalRowActionMenu(row, dark, actions)
    }
}

internal fun rowColors(
    kind: OperationKind?,
    dark: Boolean,
    expenseContainer: Color,
    defaultOutline: Color,
): Pair<Color, Color> =
    when (kind) {
        OperationKind.Income ->
            Color(if (dark) INCOME_TINT_DARK_ARGB else INCOME_TINT_LIGHT_ARGB) to
                Color(if (dark) INCOME_MARKER_DARK_ARGB else INCOME_MARKER_LIGHT_ARGB)
        OperationKind.Expense ->
            expenseContainer.copy(alpha = EXPENSE_TINT_ALPHA) to
                Color(if (dark) EXPENSE_MARKER_DARK_ARGB else EXPENSE_MARKER_LIGHT_ARGB)
        OperationKind.Transfer ->
            Color(if (dark) TRANSFER_TINT_DARK_ARGB else TRANSFER_TINT_LIGHT_ARGB) to
                Color(if (dark) TRANSFER_MARKER_DARK_ARGB else TRANSFER_MARKER_LIGHT_ARGB)
        null -> Color.Transparent to defaultOutline
    }

private fun rowComment(
    dataset: Dataset,
    row: JournalRow,
    kind: OperationKind?,
): String =
    if (kind == OperationKind.Transfer) {
        listOf(
            dataset.account(row.operation.accountFrom)?.name ?: "—",
            dataset.account(row.operation.accountTo)?.name ?: "—",
        ).joinToString(" — ")
    } else {
        JournalRowFormatter.cellText(dataset, row, JournalColumn.Comment)
    }

@Composable
private fun JournalRowActionMenu(
    row: JournalRow,
    dark: Boolean,
    actions: JournalRowActions,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { menuExpanded = true },
            modifier =
                Modifier.padding(4.dp).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
        ) {
            Icon(
                painterResource(R.drawable.material_more_vert),
                contentDescription = AndroidScreenStrings.OPERATION_ACTIONS_DESC,
            )
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            shape = RoundedCornerShape(16.dp),
            containerColor =
                if (dark) Color(ROW_MENU_DARK_CONTAINER_ARGB) else MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            if (row.operation.deleted) {
                DropdownMenuItem(
                    text = { Text(Strings.RESTORE) },
                    onClick = {
                        menuExpanded = false
                        actions.onRestore(row)
                    },
                )
            } else {
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    IconButton(onClick = {
                        menuExpanded = false
                        actions.onEdit(row)
                    }) {
                        Icon(painterResource(R.drawable.material_edit_document), contentDescription = Strings.EDIT)
                    }
                    IconButton(onClick = {
                        menuExpanded = false
                        actions.onCopy(row)
                    }) {
                        Icon(painterResource(R.drawable.material_stack), contentDescription = Strings.COPY)
                    }
                    IconButton(onClick = {
                        menuExpanded = false
                        actions.onDelete(row)
                    }) {
                        Icon(
                            painterResource(R.drawable.material_delete_forever),
                            contentDescription = Strings.DELETE,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
