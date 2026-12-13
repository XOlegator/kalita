// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kalita.core.Dataset
import kalita.core.JournalColumn
import kalita.core.JournalRow
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AppStrings
import kalita.presentation.JournalRowFormatter
import kalita.presentation.Strings

@Composable
internal fun OperationDetailsScreen(
    dataset: Dataset,
    row: JournalRow,
    readOnly: Boolean,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(Strings.OPERATION_TITLE, style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onBack) { Text(AppStrings.BACK) }
        }
        HorizontalDivider()
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val fields =
                listOf(
                    Strings.columnName(JournalColumn.OperationType) to JournalColumn.OperationType,
                    Strings.columnName(JournalColumn.Amount) to JournalColumn.Amount,
                    Strings.columnName(JournalColumn.Currency) to JournalColumn.Currency,
                    Strings.columnName(JournalColumn.Date) to JournalColumn.Date,
                    Strings.columnName(JournalColumn.BudgetItem) to JournalColumn.BudgetItem,
                    Strings.columnName(JournalColumn.AccountFrom) to JournalColumn.AccountFrom,
                    Strings.columnName(JournalColumn.AccountTo) to JournalColumn.AccountTo,
                    Strings.columnName(JournalColumn.Counterparty) to JournalColumn.Counterparty,
                    Strings.columnName(JournalColumn.Comment) to JournalColumn.Comment,
                    Strings.columnName(JournalColumn.ConvertedAmount) to JournalColumn.ConvertedAmount,
                    Strings.columnName(JournalColumn.Rate) to JournalColumn.Rate,
                )
            fields.forEach { (label, column) ->
                val value = JournalRowFormatter.cellText(dataset, row, column)
                if (value.isNotBlank()) {
                    Text(label, style = MaterialTheme.typography.labelMedium)
                    Text(value, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (row.operation.deleted) {
                Text(AndroidUiStrings.OPERATION_DELETED_BADGE, color = MaterialTheme.colorScheme.error)
            }
        }
        if (!readOnly && !row.operation.deleted) {
            Button(onClick = onEdit, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text(Strings.EDIT) }
        }
    }
}
