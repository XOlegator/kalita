// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptReviewModel
import kalita.agent.api.budgetPath
import kalita.core.BudgetItem
import kalita.core.Dataset
import kalita.core.DuplicateSession
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AppStrings
import kalita.presentation.Formatter
import kalita.presentation.InboxUiStrings
import kalita.presentation.ReceiptDuplicateKind
import kalita.presentation.ReceiptDuplicateLine
import kalita.presentation.Strings
import java.io.File

private const val DARK_REPEAT_HEX = 0xFFE78284
private const val DARK_EXPAND_HEX = 0xFF72C987
private const val LIGHT_EXPAND_HEX = 0xFF2E7D32

internal data class ReceiptReviewBodyModel(
    val dataset: Dataset,
    val proposal: ReceiptProposal,
    val model: ReceiptReviewModel,
    val frames: List<File>,
    val frameError: String?,
    val choices: List<Pair<Long, String>>,
    val choiceItems: List<BudgetItem>,
    val readOnly: Boolean,
    val saveError: String?,
    val problems: List<String>,
    val duplicateLines: List<ReceiptDuplicateLine>,
    val duplicateTruncated: Boolean,
)

internal data class DecisionDialogsState(
    val duplicateSession: DuplicateSession?,
    val cleanInfo: Boolean,
    val truncatedInfo: Boolean,
    val rejecting: Boolean,
    val rejectHasBankTx: Boolean = false,
)

internal data class DecisionDialogsActions(
    val onDuplicateResult: (DuplicateSession, DuplicateSessionResult) -> Unit,
    val onDismissClean: () -> Unit,
    val onDismissReject: () -> Unit,
    val onConfirmReject: (String, Boolean) -> Unit,
)

private data class ReceiptLineContext(
    val dataset: Dataset,
    val proposal: ReceiptProposal,
    val model: ReceiptReviewModel,
    val choices: List<Pair<Long, String>>,
    val choiceItems: List<BudgetItem>,
)

@Composable
internal fun ReceiptReviewBodyContent(
    review: ReceiptReviewBodyModel,
    cb: ReceiptReviewBodyCallbacks,
    modifier: Modifier = Modifier,
) {
    val lineCtx = ReceiptLineContext(review.dataset, review.proposal, review.model, review.choices, review.choiceItems)
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ReceiptReviewMetaSection(review, cb)
        review.model.rows.forEachIndexed { index, row ->
            ReceiptLineCard(lineCtx, row, index, cb.onTouch)
        }
        OutlinedButton(onClick = {
            review.model.addRow()
            cb.onTouch()
        }, modifier = Modifier.fillMaxWidth()) { Text(Strings.RECEIPT_ADD_LINE) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = review.model.mergeByItem, onCheckedChange = {
                review.model.mergeByItem = it
                cb.onTouch()
            })
            Text(Strings.RECEIPT_MERGE, style = MaterialTheme.typography.bodyMedium)
        }
        ReceiptTotalsSummary(review.model, review.proposal)
        val shown = review.saveError ?: review.problems.joinToString("\n").ifEmpty { null }
        shown?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (review.readOnly) {
            Text(AndroidUiStrings.READ_ONLY_CANNOT_SAVE, color = MaterialTheme.colorScheme.error)
        }
        if (review.duplicateLines.isNotEmpty()) {
            ReceiptDuplicateBanner(review.duplicateLines, review.duplicateTruncated)
        }
        OutlinedButton(onClick = cb.onCheckDuplicates, modifier = Modifier.fillMaxWidth()) {
            Text(Strings.DUPLICATES_CHECK_BUTTON)
        }
    }
}

@Composable
private fun ReceiptDuplicateBanner(
    lines: List<ReceiptDuplicateLine>,
    truncated: Boolean,
) {
    val dark = isSystemInDarkTheme()
    val repeatColor = if (dark) Color(DARK_REPEAT_HEX) else MaterialTheme.colorScheme.error
    val expandColor = Color(if (dark) DARK_EXPAND_HEX else LIGHT_EXPAND_HEX)
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                Strings.DUPLICATES_RECEIPT_HEADER,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (line in lines) {
                val labelColor = if (line.kind == ReceiptDuplicateKind.REPEAT) repeatColor else expandColor
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = labelColor)) { append(line.label) }
                        append(" ")
                        append(line.text)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (truncated) {
                Text(
                    Strings.DUPLICATES_TRUNCATED,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ReceiptReviewMetaSection(
    review: ReceiptReviewBodyModel,
    cb: ReceiptReviewBodyCallbacks,
) {
    val dataset = review.dataset
    val model = review.model
    val accounts = remember(dataset) { dataset.accounts.filter { !it.deleted } }
    val currencies = remember(dataset) { dataset.currencies.filter { !it.deleted } }
    if (review.frames.isNotEmpty()) {
        Text(AndroidUiStrings.framesCount(review.frames.size), style = MaterialTheme.typography.titleSmall)
        review.frames.forEachIndexed { index, _ ->
            OutlinedButton(onClick = { cb.onSelectFrame(index) }, modifier = Modifier.fillMaxWidth()) {
                Text(AndroidUiStrings.openFrame(index + 1))
            }
        }
        TextButton(onClick = cb.onDeleteFrames) { Text(AndroidUiStrings.DELETE_PHOTOS_BUTTON) }
    }
    review.frameError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    review.proposal.note?.takeIf { it.isNotBlank() }?.let {
        Text(
            InboxUiStrings.receiptAgentNote(it),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    OutlinedTextField(
        value = model.merchant.orEmpty(),
        onValueChange = {
            model.merchant = it
            cb.onTouch()
        },
        label = { Text(Strings.RECEIPT_MERCHANT) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = model.date?.let(Formatter::date).orEmpty(),
        onValueChange = {},
        readOnly = true,
        label = { Text(Strings.RECEIPT_DATE) },
        trailingIcon = { TextButton(onClick = cb.onPickDate) { Text(AppStrings.CHOOSE) } },
        modifier = Modifier.fillMaxWidth(),
    )
    PickerField(
        label = Strings.RECEIPT_ACCOUNT,
        selectedText = accounts.firstOrNull { it.id == model.accountFromId }?.name ?: "—",
        items = accounts,
        itemText = { it.name ?: "id:${it.id}" },
        onSelect = {
            model.accountFromId = it.id
            cb.onTouch()
        },
    )
    PickerField(
        label = Strings.RECEIPT_CURRENCY,
        selectedText = currencies.firstOrNull { it.id == model.currencyId }?.name ?: "—",
        items = currencies,
        itemText = { it.name ?: "id:${it.id}" },
        onSelect = {
            model.currencyId = it.id
            cb.onTouch()
        },
    )
}

@Composable
private fun ReceiptLineCard(
    ctx: ReceiptLineContext,
    row: ReceiptReviewModel.Row,
    index: Int,
    onTouch: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${index + 1}",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(end = 8.dp),
                )
                OutlinedTextField(
                    value = row.text,
                    onValueChange = {
                        row.text = it
                        onTouch()
                    },
                    label = { Text(Strings.RECEIPT_COL_TEXT) },
                    modifier = Modifier.weight(1f),
                )
            }
            ReceiptLineAmountAndItemFields(row, ctx.proposal.id, ctx.choices, ctx.choiceItems, onTouch)
            val origin = row.originIndex?.let { ctx.proposal.lines.getOrNull(it) }
            val agentText =
                if (origin == null) Strings.RECEIPT_AGENT_ADDED else budgetPath(ctx.dataset, origin.budgetItemId) ?: "—"
            val changed = ctx.model.changedByPerson(row)
            Text(
                "${Strings.RECEIPT_COL_AGENT}: $agentText",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (changed) FontWeight.Bold else FontWeight.Normal,
                color = if (changed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = {
                ctx.model.rows.removeAt(index)
                onTouch()
            }) { Text(Strings.RECEIPT_REMOVE_LINE) }
        }
    }
}

@Composable
private fun ReceiptLineAmountAndItemFields(
    row: ReceiptReviewModel.Row,
    proposalId: String,
    choices: List<Pair<Long, String>>,
    choiceItems: List<BudgetItem>,
    onTouch: () -> Unit,
) {
    var amountText by remember(proposalId, row) {
        mutableStateOf(row.amount?.let { Formatter.amount(it) }.orEmpty())
    }
    OutlinedTextField(
        value = amountText,
        onValueChange = {
            amountText = it
            row.amount =
                it
                    .replace(" ", "")
                    .replace(',', '.')
                    .trim()
                    .toBigDecimalOrNull()
            onTouch()
        },
        label = { Text(Strings.RECEIPT_COL_AMOUNT) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    ClearableBudgetItemField(
        label = Strings.RECEIPT_COL_ITEM,
        selectedText = choices.firstOrNull { it.first == row.budgetItemId }?.second ?: Strings.RECEIPT_NO_ITEM,
        items = choiceItems,
        selectedId = row.budgetItemId,
        onPick = { picked ->
            row.budgetItemId = picked?.id
            onTouch()
        },
    )
}

@Composable
private fun ReceiptTotalsSummary(
    model: ReceiptReviewModel,
    proposal: ReceiptProposal,
) {
    val total = model.linesTotal()
    val diff = model.difference()
    Text(
        buildString {
            append("${InboxUiStrings.RECEIPT_LINES_TOTAL} ${Formatter.amount(total)}")
            proposal.total?.let { append(" · ${InboxUiStrings.RECEIPT_TICKET_TOTAL} ${Formatter.amount(it)}") }
            if (diff != null) {
                append(
                    if (diff.signum() == 0) {
                        " · ✓ ${InboxUiStrings.RECEIPT_MATCH}"
                    } else {
                        " · ${InboxUiStrings.receiptTotalDiff(Formatter.amount(diff))}"
                    },
                )
            }
        },
        style = MaterialTheme.typography.titleSmall,
        color =
            if (diff != null && diff.signum() != 0) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurface
            },
    )
}

@Composable
internal fun ReceiptReviewFooter(
    canSave: Boolean,
    onReject: () -> Unit,
    onSave: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onReject, modifier = Modifier.weight(1f)) { Text(Strings.RECEIPT_REJECT) }
        Button(enabled = canSave, onClick = onSave, modifier = Modifier.weight(1f)) { Text(Strings.RECEIPT_SAVE) }
    }
}

@Composable
internal fun ReceiptReviewDecisionDialogs(
    dataset: Dataset,
    state: DecisionDialogsState,
    actions: DecisionDialogsActions,
) {
    state.duplicateSession?.let { session ->
        DuplicateResolveDialog(session, dataset, onFinished = { result -> actions.onDuplicateResult(session, result) })
    }
    if (state.cleanInfo) {
        AlertDialog(
            onDismissRequest = actions.onDismissClean,
            title = { Text(Strings.DUPLICATES_TITLE) },
            text = {
                Text(
                    Strings.DUPLICATES_NONE + if (state.truncatedInfo) "\n" + Strings.DUPLICATES_TRUNCATED else "",
                )
            },
            confirmButton = { TextButton(onClick = actions.onDismissClean) { Text(AppStrings.OK) } },
        )
    }
    if (state.rejecting) {
        ReceiptRejectDialog(
            hasBankTx = state.rejectHasBankTx,
            onDismiss = actions.onDismissReject,
            onConfirm = actions.onConfirmReject,
        )
    }
}

@Composable
private fun ReceiptRejectDialog(
    hasBankTx: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, Boolean) -> Unit,
) {
    var reason by remember { mutableStateOf("") }
    var ignoreBankTx by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(Strings.RECEIPT_REJECT_REASON_TITLE) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text(Strings.RECEIPT_REJECT_REASON) },
                )
                if (hasBankTx) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = ignoreBankTx, onCheckedChange = { ignoreBankTx = it })
                        Text(
                            InboxUiStrings.RECEIPT_IGNORE_BANK_PROMPT,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(reason, ignoreBankTx) }) { Text(Strings.RECEIPT_REJECT) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    )
}
