// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import kalita.presentation.Formatter
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import kalita.core.DateCondition
import kalita.core.Dataset
import kalita.core.JournalRow
import kalita.core.RateService
import kalita.presentation.JournalState
import java.math.BigDecimal
import java.time.LocalDate

internal data class PeriodAccountLine(
    val accountId: Long,
    val received: BigDecimal,
    val spent: BigDecimal,
    val closing: BigDecimal,
    val incomplete: Boolean,
)

/** Convert at the period-end rate, consistently for flows and closing balance. */
internal fun periodAccountSummary(dataset: Dataset, state: JournalState, today: LocalDate = LocalDate.now()): List<PeriodAccountLine> {
    val periodRows = state.rows.filterNot { it.operation.deleted }
    val activeIds = periodRows.flatMap { listOfNotNull(it.operation.accountFrom, it.operation.accountTo) }.toSet()
    if (activeIds.isEmpty()) return emptyList()
    val condition = state.filter.conditions.filterIsInstance<DateCondition>().singleOrNull()
    val end = if (condition == null) LocalDate.MAX else condition.intervals.mapNotNull { it.to?.resolve(today) }.maxOrNull() ?: LocalDate.MAX
    val rates = RateService.of(dataset)
    class Values(var incoming: BigDecimal = BigDecimal.ZERO, var outgoing: BigDecimal = BigDecimal.ZERO, var balance: BigDecimal = BigDecimal.ZERO, var incomplete: Boolean = false)
    val totals = activeIds.associateWith { Values() }
    fun amount(row: JournalRow): BigDecimal? = row.operation.amount?.let { value ->
        rates.cross(row.operation.currencyId, state.reductionCurrencyId, end)?.multiply(value)
    }
    periodRows.forEach { row ->
        val converted = amount(row)
        row.operation.accountFrom?.let { totals[it]?.apply { if (converted == null) incomplete = true else outgoing += converted } }
        row.operation.accountTo?.let { totals[it]?.apply { if (converted == null) incomplete = true else incoming += converted } }
    }
    dataset.operations.asSequence().filter { !it.deleted && it.date == null }.forEach { op ->
        op.accountFrom?.let { totals[it]?.incomplete = true }
        op.accountTo?.let { totals[it]?.incomplete = true }
    }
    dataset.operations.asSequence().filter { !it.deleted && it.date?.let { date -> !date.isAfter(end) } == true }.forEach { op ->
        val converted = op.amount?.let { value -> rates.cross(op.currencyId, state.reductionCurrencyId, end)?.multiply(value) }
        op.accountFrom?.let { totals[it]?.apply { if (converted == null) incomplete = true else balance -= converted } }
        op.accountTo?.let { totals[it]?.apply { if (converted == null) incomplete = true else balance += converted } }
    }
    return totals.entries.sortedBy { dataset.account(it.key)?.name.orEmpty() }.map { (id, v) ->
        PeriodAccountLine(id, v.incoming, v.outgoing, v.balance, v.incomplete)
    }
}

@Composable
internal fun PeriodSummaryPanel(dataset: Dataset, state: JournalState) {
    val lines = remember(dataset, state.rows, state.filter, state.reductionCurrencyId) {
        periodAccountSummary(dataset, state)
    }
    val currency = dataset.currency(state.reductionCurrencyId)?.name ?: "валюта не определена"
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(12.dp),
    ) {
        Text("Итоги за выбранный период", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text("$currency · курс и остаток на конец периода", style = MaterialTheme.typography.labelSmall)
        if (lines.isEmpty()) {
            Text("Нет движений за период", modifier = Modifier.padding(top = 8.dp))
        } else {
            val horizontalScroll = rememberScrollState()
            Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                SummaryRow("Счёт", "Приход", "Расход", "Остаток", horizontalScroll, header = true, columnHeader = true)
                Column(Modifier.heightIn(max = 100.dp).verticalScroll(rememberScrollState())) {
                    lines.forEach { line ->
                        val name = dataset.account(line.accountId)?.name ?: "id:${line.accountId}"
                        SummaryRow(
                            name,
                            if (line.incomplete) "—" else Formatter.amount(line.received),
                            if (line.incomplete) "—" else Formatter.amount(line.spent),
                            if (line.incomplete) "—" else Formatter.amount(line.closing),
                            horizontalScroll,
                        )
                    }
                }
                val incomplete = lines.any { it.incomplete }
                val received = lines.fold(BigDecimal.ZERO) { total, line -> total + line.received }
                val spent = lines.fold(BigDecimal.ZERO) { total, line -> total + line.spent }
                val closing = lines.fold(BigDecimal.ZERO) { total, line -> total + line.closing }
                SummaryRow(
                    "Все счета",
                    if (incomplete) "—" else Formatter.amount(received),
                    if (incomplete) "—" else Formatter.amount(spent),
                    if (incomplete) "—" else Formatter.amount(closing),
                    horizontalScroll,
                    header = true,
                )
            }
            Text(
                if (lines.any { it.incomplete }) "— нет курса, даты или суммы · прокрутите таблицу" else "Прокрутите таблицу для просмотра счетов и сумм",
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun SummaryRow(name: String, received: String, spent: String, closing: String, scroll: ScrollState, header: Boolean = false, columnHeader: Boolean = false) {
    val dark = isSystemInDarkTheme()
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            name,
            modifier = Modifier.width(108.dp).padding(end = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
        )
        Row(Modifier.horizontalScroll(scroll)) {
            listOf(received, spent, closing).forEachIndexed { index, value ->
                Text(
                    value,
                    modifier = Modifier.width(120.dp).padding(end = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        columnHeader && index == 0 -> if (dark) Color(0xFF9ADB9A) else Color(0xFF246B29)
                        columnHeader && index == 1 -> if (dark) Color(0xFFFFB4AB) else Color(0xFFB3261E)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
