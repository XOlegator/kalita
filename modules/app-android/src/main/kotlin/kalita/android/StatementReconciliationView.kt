// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kalita.core.Dataset
import kalita.plugin.reconcile.CategoryRule
import kalita.plugin.reconcile.Decision
import kalita.plugin.reconcile.LinkKind
import kalita.plugin.reconcile.Proposal
import kalita.plugin.reconcile.ReconciliationReport
import kalita.plugin.statement.CsvColumns
import kalita.plugin.statement.CsvPreview

private const val PREVIEW_ROW_COUNT = 5

private enum class CsvFieldKind(
    val label: String,
) {
    DATE("Дата"),
    AMOUNT("Сумма"),
    DEBIT("Расход"),
    CREDIT("Приход"),
    CURRENCY("Валюта"),
    DESCRIPTION("Описание"),
    ACCOUNT("Счёт"),
    ID("ID"),
    STATUS("Статус"),
}

private fun initialCsvFieldMap(preview: CsvPreview): Map<CsvFieldKind, Int?> {
    val suggested = preview.suggestedColumns
    return mapOf(
        CsvFieldKind.DATE to suggested?.date,
        CsvFieldKind.AMOUNT to suggested?.amount,
        CsvFieldKind.DEBIT to suggested?.debit,
        CsvFieldKind.CREDIT to suggested?.credit,
        CsvFieldKind.CURRENCY to suggested?.currency,
        CsvFieldKind.DESCRIPTION to suggested?.description,
        CsvFieldKind.ACCOUNT to suggested?.account,
        CsvFieldKind.ID to suggested?.id,
        CsvFieldKind.STATUS to suggested?.status,
    )
}

private fun validatedCsvSelection(
    startText: String,
    rowCount: Int,
    fields: Map<CsvFieldKind, Int?>,
): Pair<Int, CsvColumns>? {
    val first = startText.toIntOrNull()?.minus(1)?.takeIf { it in 0 until rowCount }
    val dateColumn = fields[CsvFieldKind.DATE]
    val amountKinds = listOf(CsvFieldKind.AMOUNT, CsvFieldKind.DEBIT, CsvFieldKind.CREDIT)
    val selected = fields.values.filterNotNull()
    val validColumns =
        amountKinds.any { fields[it] != null } && selected.distinct().size == selected.size
    return when {
        first == null || dateColumn == null || !validColumns -> null
        else ->
            first to
                CsvColumns(
                    date = dateColumn,
                    amount = fields[CsvFieldKind.AMOUNT],
                    debit = fields[CsvFieldKind.DEBIT],
                    credit = fields[CsvFieldKind.CREDIT],
                    currency = fields[CsvFieldKind.CURRENCY],
                    description = fields[CsvFieldKind.DESCRIPTION],
                    account = fields[CsvFieldKind.ACCOUNT],
                    id = fields[CsvFieldKind.ID],
                    status = fields[CsvFieldKind.STATUS],
                )
    }
}

@Composable
internal fun CsvMappingScreen(
    preview: CsvPreview,
    onImport: (Int, CsvColumns) -> Unit,
) {
    var fields by remember(preview) { mutableStateOf(initialCsvFieldMap(preview)) }
    var start by remember(preview) { mutableStateOf(((preview.headerRow ?: -1) + 2).toString()) }
    val width = preview.rows.maxOfOrNull { it.size } ?: 0
    val headerRow = preview.rows.getOrNull(preview.headerRow ?: 0)

    fun columnLabel(col: Int): String = "${col + 1}: ${headerRow?.getOrNull(col).orEmpty()}"

    Text("Предпросмотр (пустые строки исключены)")
    preview.rows.take(PREVIEW_ROW_COUNT).forEachIndexed { i, row -> Text("${i + 1}: ${row.joinToString(" | ")}") }
    OutlinedTextField(start, { start = it }, label = { Text("Первая строка данных (с 1)") })
    CsvFieldKind.entries.forEach { kind ->
        val selectedColumn = fields[kind]
        ClearablePickerField(
            label = kind.label,
            selectedText = selectedColumn?.let(::columnLabel) ?: "—",
            items = (0 until width).toList(),
            itemText = ::columnLabel,
            onPick = { column -> fields = fields + (kind to column) },
        )
        if (selectedColumn != null) {
            TextButton(onClick = { fields = fields + (kind to null) }) { Text("Очистить: ${kind.label}") }
        }
    }
    val ready = validatedCsvSelection(start, preview.rows.size, fields)
    Button(
        enabled = ready != null,
        onClick = { ready?.let { (firstRow, columns) -> onImport(firstRow, columns) } },
    ) { Text("Прочитать") }
}

private fun proposalChoices(proposal: Proposal): List<Pair<String, Decision?>> {
    val choices =
        mutableListOf<Pair<String, Decision?>>(
            "Пропустить" to null,
            "Игнорировать навсегда" to Decision.Ignore(proposal),
        )
    when (proposal) {
        is Proposal.Exact -> {
            choices +=
                "Связать #${proposal.operation.id}" to
                Decision.Link(proposal, listOf(proposal.operation), LinkKind.EXACT)
            proposal.alternatives.forEach { alt ->
                choices += "Связать #${alt.id}" to Decision.Link(proposal, listOf(alt), LinkKind.MANUAL)
            }
        }
        is Proposal.Sum -> {
            val ids = proposal.operations.joinToString { "#${it.id}" }
            choices += "Связать группу $ids" to Decision.Link(proposal, proposal.operations, LinkKind.SUM)
        }
        is Proposal.New -> {
            choices += "Создать" to Decision.Create(proposal, proposal.draft)
            proposal.similarElsewhere.forEach { similar ->
                choices += "Перенести #${similar.id}" to Decision.MoveToAccount(proposal, similar)
            }
        }
    }
    return choices
}

@Composable
internal fun ReconciliationScreen(
    dataset: Dataset,
    report: ReconciliationReport,
    onApply: (List<Decision>, List<CategoryRule>) -> Unit,
    onSkip: () -> Unit,
) {
    var decisions by remember(report) { mutableStateOf<Map<Int, Decision>>(emptyMap()) }
    var rememberRules by remember(report) { mutableStateOf<Set<Int>>(emptySet()) }
    Text("Уже связаны: ${report.skippedAlreadyLinked}; ожидают: ${report.skippedPending}")
    report.proposals.forEachIndexed { i, proposal ->
        ReconciliationProposalRow(
            dataset = dataset,
            rowState = ProposalRowState(proposal, decisions[i], i in rememberRules),
            onDecisionChange = { next ->
                decisions = if (next == null) decisions - i else decisions + (i to next)
            },
            onRememberRuleChange = { checked ->
                rememberRules = if (checked) rememberRules + i else rememberRules - i
            },
        )
    }
    Text("Нет в выписке:")
    report.notInBank.forEach { Text("#${it.id} · ${it.date} · ${it.amount} · ${it.comment.orEmpty()}") }
    Row {
        TextButton(onClick = onSkip) { Text("Пропустить группу") }
        Button(onClick = {
            val rules =
                decisions
                    .filterKeys { it in rememberRules }
                    .values
                    .filterIsInstance<Decision.Create>()
                    .map {
                        CategoryRule.fromBankLine(
                            it.proposal.transaction.description,
                            it.proposal.transaction.merchant,
                            it.draft.budgetItemId,
                            it.draft.counterpartyId,
                        )
                    }.filter { it.usable }
            onApply(decisions.toSortedMap().values.toList(), rules)
        }) { Text("Применить") }
    }
}

private data class ProposalRowState(
    val proposal: Proposal,
    val decision: Decision?,
    val rememberRule: Boolean,
)

@Composable
private fun ReconciliationProposalRow(
    dataset: Dataset,
    rowState: ProposalRowState,
    onDecisionChange: (Decision?) -> Unit,
    onRememberRuleChange: (Boolean) -> Unit,
) {
    val (proposal, decision, rememberRule) = rowState
    HorizontalDivider()
    Text("${proposal.transaction.postedAt} · ${proposal.transaction.amount} · ${proposal.transaction.description}")
    val choices = remember(proposal) { proposalChoices(proposal) }
    PickerField(
        label = "Действие",
        selectedText =
            choices.firstOrNull { it.second == decision }?.first
                ?: if (decision is Decision.Create) "Создать" else "Пропустить",
        items = choices,
        itemText = { it.first },
        onSelect = { onDecisionChange(it.second) },
    )
    if (decision is Decision.Create) {
        PickerField(
            label = "Статья",
            selectedText = dataset.budgetItem(decision.draft.budgetItemId)?.name ?: "—",
            items = dataset.budgetItems.filter { !it.deleted },
            itemText = { it.name ?: "id:${it.id}" },
            onSelect = { onDecisionChange(decision.copy(draft = decision.draft.copy(budgetItemId = it.id))) },
        )
        ClearablePickerField(
            label = "Кто/кому",
            selectedText = dataset.counterparty(decision.draft.counterpartyId)?.name ?: "—",
            items = dataset.counterparties.filter { !it.deleted },
            itemText = { it.name ?: "id:${it.id}" },
            onPick = { item ->
                onDecisionChange(decision.copy(draft = decision.draft.copy(counterpartyId = item?.id)))
            },
        )
        TextButton(onClick = { onDecisionChange(decision.copy(draft = decision.draft.copy(counterpartyId = null))) }) {
            Text("Очистить кто/кому")
        }
        Row {
            Checkbox(checked = rememberRule, onCheckedChange = onRememberRuleChange)
            Text("Запомнить правило")
        }
    }
}
