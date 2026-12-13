// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kalita.core.Dataset
import kalita.core.DateCondition
import kalita.core.Operation
import kalita.core.RateService
import kalita.presentation.AndroidScreenStrings
import kalita.presentation.JournalState
import kalita.presentation.Strings
import java.math.BigDecimal
import java.time.LocalDate

private const val DARK_INCOME_COLOR = 0xFF9ADB9A
private const val LIGHT_INCOME_COLOR = 0xFF246B29
private const val DARK_EXPENSE_COLOR = 0xFFFFB4AB
private const val LIGHT_EXPENSE_COLOR = 0xFFB3261E

private class AccountAccum(
    var incoming: BigDecimal = BigDecimal.ZERO,
    var outgoing: BigDecimal = BigDecimal.ZERO,
    var balance: BigDecimal = BigDecimal.ZERO,
    var incomplete: Boolean = false,
)

private fun AccountAccum.addFlow(
    converted: BigDecimal?,
    isIncoming: Boolean,
) {
    if (converted == null) {
        incomplete = true
    } else if (isIncoming) {
        incoming += converted
    } else {
        outgoing += converted
    }
}

private fun AccountAccum.addBalance(
    converted: BigDecimal?,
    sign: Int,
) {
    if (converted == null) {
        incomplete = true
    } else if (sign > 0) {
        balance += converted
    } else {
        balance -= converted
    }
}

/** Convert at the period-end rate, consistently for flows and closing balance. */
internal fun periodAccountSummary(
    dataset: Dataset,
    state: JournalState,
    today: LocalDate = LocalDate.now(),
): List<PeriodAccountLine> {
    val periodRows = state.rows.filterNot { it.operation.deleted }
    val activeIds = periodRows.flatMap { listOfNotNull(it.operation.accountFrom, it.operation.accountTo) }.toSet()
    if (activeIds.isEmpty()) return emptyList()
    val end = resolvePeriodEnd(state, today)
    val rates = RateService.of(dataset)
    val totals = activeIds.associateWith { AccountAccum() }
    val convert: (Operation) -> BigDecimal? = { op ->
        op.amount?.let { value -> rates.cross(op.currencyId, state.reductionCurrencyId, end)?.multiply(value) }
    }
    accumulatePeriodFlows(periodRows, totals, convert)
    accumulateClosingBalances(dataset, end, totals, convert)
    return totals.entries.sortedBy { dataset.account(it.key)?.name.orEmpty() }.map { (id, v) ->
        PeriodAccountLine(id, v.incoming, v.outgoing, v.balance, v.incomplete)
    }
}

private fun accumulatePeriodFlows(
    periodRows: List<kalita.core.JournalRow>,
    totals: Map<Long, AccountAccum>,
    convert: (Operation) -> BigDecimal?,
) {
    periodRows.forEach { row ->
        val converted = convert(row.operation)
        row.operation.accountFrom?.let { totals[it]?.addFlow(converted, isIncoming = false) }
        row.operation.accountTo?.let { totals[it]?.addFlow(converted, isIncoming = true) }
    }
}

private fun accumulateClosingBalances(
    dataset: Dataset,
    end: LocalDate,
    totals: Map<Long, AccountAccum>,
    convert: (Operation) -> BigDecimal?,
) {
    dataset.operations.asSequence().filter { !it.deleted }.forEach { op ->
        val date = op.date
        if (date == null) {
            op.accountFrom?.let { totals[it]?.incomplete = true }
            op.accountTo?.let { totals[it]?.incomplete = true }
        } else if (!date.isAfter(end)) {
            val converted = convert(op)
            op.accountFrom?.let { totals[it]?.addBalance(converted, sign = -1) }
            op.accountTo?.let { totals[it]?.addBalance(converted, sign = 1) }
        }
    }
}

private fun resolvePeriodEnd(
    state: JournalState,
    today: LocalDate,
): LocalDate {
    val condition =
        state.filter.conditions
            .filterIsInstance<DateCondition>()
            .singleOrNull()
    return condition?.intervals?.mapNotNull { it.to?.resolve(today) }?.maxOrNull() ?: LocalDate.MAX
}

@Composable
internal fun PeriodSummaryPanel(
    dataset: Dataset,
    state: JournalState,
) {
    val lines =
        remember(dataset, state.rows, state.filter, state.reductionCurrencyId) { periodAccountSummary(dataset, state) }
    val currency =
        dataset.currency(state.reductionCurrencyId)?.name ?: AndroidScreenStrings.PERIOD_CURRENCY_UNKNOWN
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(12.dp),
    ) {
        Text(
            AndroidScreenStrings.PERIOD_SUMMARY_HEADING,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )
        Text(AndroidScreenStrings.periodCurrencyRate(currency), style = MaterialTheme.typography.labelSmall)
        if (lines.isEmpty()) {
            Text(AndroidScreenStrings.PERIOD_NO_ACTIVITY, modifier = Modifier.padding(top = 8.dp))
        } else {
            PeriodSummaryTable(dataset, lines)
        }
    }
}

@Composable
private fun PeriodSummaryTable(
    dataset: Dataset,
    lines: List<PeriodAccountLine>,
) {
    val horizontalScroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        SummaryRow(
            AndroidScreenStrings.PERIOD_COL_ACCOUNT,
            listOf(Strings.RECEIVED, Strings.SPENT, Strings.BALANCE),
            horizontalScroll,
            header = true,
            columnHeader = true,
        )
        Column(Modifier.heightIn(max = 100.dp).verticalScroll(rememberScrollState())) {
            lines.forEach { line ->
                val name = dataset.account(line.accountId)?.name ?: "id:${line.accountId}"
                val cells =
                    if (line.incomplete) {
                        listOf("—", "—", "—")
                    } else {
                        listOf(journalAmount(line.received), journalAmount(line.spent), journalAmount(line.closing))
                    }
                SummaryRow(name, cells, horizontalScroll)
            }
        }
        val incomplete = lines.any { it.incomplete }
        val totals =
            if (incomplete) {
                listOf("—", "—", "—")
            } else {
                listOf(
                    journalAmount(lines.fold(BigDecimal.ZERO) { t, l -> t + l.received }),
                    journalAmount(lines.fold(BigDecimal.ZERO) { t, l -> t + l.spent }),
                    journalAmount(lines.fold(BigDecimal.ZERO) { t, l -> t + l.closing }),
                )
            }
        SummaryRow(AndroidScreenStrings.PERIOD_ALL_ACCOUNTS, totals, horizontalScroll, header = true)
    }
    Text(
        if (lines.any {
                it.incomplete
            }
        ) {
            AndroidScreenStrings.PERIOD_SCROLL_MISSING_HINT
        } else {
            AndroidScreenStrings.PERIOD_SCROLL_HINT
        },
        modifier = Modifier.padding(top = 4.dp),
        style = MaterialTheme.typography.labelSmall,
    )
}

@Composable
private fun SummaryRow(
    name: String,
    values: List<String>,
    scroll: ScrollState,
    header: Boolean = false,
    columnHeader: Boolean = false,
) {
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
            values.forEachIndexed { index, value ->
                Text(
                    value,
                    modifier = Modifier.width(120.dp).padding(end = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        when {
                            columnHeader && index == 0 -> Color(if (dark) DARK_INCOME_COLOR else LIGHT_INCOME_COLOR)
                            columnHeader && index == 1 -> Color(if (dark) DARK_EXPENSE_COLOR else LIGHT_EXPENSE_COLOR)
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
