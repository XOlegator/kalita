// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kalita.core.Dataset
import kalita.core.SaldoLine
import kalita.presentation.Formatter
import kalita.presentation.SaldoState
import kalita.presentation.Strings
import java.math.BigDecimal

/** FR-A5 (dev_plan.md Этап 10): per-account balances with a «ИТОГО» footer in the reduction
 * currency — [kalita.presentation.SaldoPresenter] already computes everything via the shared
 * [kalita.core.SaldoService], the same one the desktop `SaldoPanel` reads; this just lists it
 * instead of a table, line per (account, currency), FR-A8's "phone — screens" layout cut. */
@Composable
internal fun SaldoScreen(
    dataset: Dataset,
    saldoState: SaldoState,
    onBack: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(Strings.SALDO_TITLE, style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onBack) { Text(Strings.CANCEL) }
        }
        HorizontalDivider()
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(saldoState.saldo.lines) { line -> SaldoLineRow(dataset, line) }
            item { HorizontalDivider() }
            item { SaldoTotalRow(saldoState) }
        }
    }
}

@Composable
private fun SaldoLineRow(
    dataset: Dataset,
    line: SaldoLine,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                dataset.account(line.accountId)?.name ?: "id:${line.accountId}",
                style = MaterialTheme.typography.bodyLarge,
            )
            val currency = line.currencyId?.let { dataset.currency(it)?.name }
            val currencySuffix = if (currency != null) " · $currency" else ""
            Text(
                "${Strings.RECEIVED}: ${Formatter.amount(line.received)}  " +
                    "${Strings.SPENT}: ${Formatter.amount(line.spent)}$currencySuffix",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            Formatter.amount(line.balance),
            style = MaterialTheme.typography.titleMedium,
            color =
                if (line.balance < BigDecimal.ZERO) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
        )
    }
}

@Composable
private fun SaldoTotalRow(saldoState: SaldoState) {
    val total = saldoState.saldo.total
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(Strings.TOTAL, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            Text(
                "${Strings.RECEIVED}: ${Formatter.amount(
                    total.received,
                )}  ${Strings.SPENT}: ${Formatter.amount(total.spent)}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            Formatter.amount(total.balance),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color =
                if (total.balance < BigDecimal.ZERO) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
        )
    }
}
