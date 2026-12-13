// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kalita.agent.api.InboxDisplayNode
import kalita.agent.api.InboxEntry
import kalita.core.Dataset
import kalita.core.OperationKind
import kalita.presentation.AppStrings
import kalita.presentation.DesktopStrings
import kalita.presentation.Formatter
import kalita.presentation.InboxUiStrings
import kalita.presentation.Strings

internal data class InboxCardActions(
    val onOpenNode: (InboxDisplayNode) -> Unit,
    val onEditAsOperation: (InboxDisplayNode.SingleEntry) -> Unit,
    val onApprove: (InboxDisplayNode) -> Unit,
    val onCheckDuplicates: (InboxDisplayNode) -> Unit,
    val onReject: (InboxDisplayNode) -> Unit,
)

internal data class InboxCardContext(
    val dataset: Dataset,
    val readOnly: Boolean,
    val busy: Boolean,
    val selectedId: String?,
    val actions: InboxCardActions,
)

@Composable
internal fun InboxReceiptGroupCard(
    node: InboxDisplayNode.ReceiptGroup,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    ctx: InboxCardContext,
) {
    val selected = ctx.selectedId == node.id
    val currency = node.currencyId?.let { ctx.dataset.currency(it)?.name } ?: "—"
    val border =
        if (selected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        }
    Card(
        shape = RoundedCornerShape(12.dp),
        border = border,
        modifier = Modifier.fillMaxWidth().clickable { ctx.actions.onOpenNode(node) },
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ReceiptGroupCardHeader(node, currency, expanded, onToggleExpand, ctx)
            if (node.duplicateHint.isNotEmpty()) {
                InboxDuplicateBadge(node.duplicateHint, node.isDuplicateError, node.isExpansionHint)
            }
            if (expanded) {
                HorizontalDivider()
                InboxReceiptExpandedLines(ctx.dataset, node, currency) { ctx.actions.onOpenNode(node) }
            }
        }
    }
}

@Composable
private fun ReceiptGroupCardHeader(
    node: InboxDisplayNode.ReceiptGroup,
    currency: String,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    ctx: InboxCardContext,
) {
    val title = node.merchant?.takeIf { it.isNotBlank() } ?: InboxUiStrings.INBOX_UNNAMED_RECEIPT
    val dateText = node.date?.let(Formatter::date) ?: InboxUiStrings.INBOX_NO_DATE
    val accountName = node.accountFromId?.let { ctx.dataset.account(it)?.name } ?: InboxUiStrings.INBOX_NO_ACCOUNT
    val expandDesc = if (expanded) InboxUiStrings.INBOX_COLLAPSE_RECEIPT else InboxUiStrings.INBOX_EXPAND_RECEIPT
    val titleStyle = MaterialTheme.typography.titleMedium
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier =
                Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clickable(onClick = onToggleExpand).semantics {
                    contentDescription = expandDesc
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(if (expanded) "−" else "+", style = titleStyle, fontWeight = FontWeight.Bold)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = titleStyle, fontWeight = FontWeight.Bold)
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Text(
                        InboxUiStrings.inboxItemsShort(node.entries.size),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text("$dateText · $accountName", style = MaterialTheme.typography.bodySmall)
            Text(
                "${node.budgetItemSummary} · ${node.device}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(journalAmount(node.totalAmount), style = titleStyle, fontWeight = FontWeight.Bold)
            Text(currency, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
        }
        if (!ctx.readOnly) {
            InboxOverflowMenu(
                items =
                    listOf(
                        Strings.INBOX_OPEN_AS_RECEIPT to { ctx.actions.onOpenNode(node) },
                        InboxUiStrings.INBOX_APPROVE to { ctx.actions.onApprove(node) },
                        Strings.DUPLICATES_CHECK_BUTTON to { ctx.actions.onCheckDuplicates(node) },
                        Strings.RECEIPT_REJECT to { ctx.actions.onReject(node) },
                    ),
                enabled = !ctx.busy,
            )
        }
    }
}

@Composable
private fun InboxReceiptExpandedLines(
    dataset: Dataset,
    node: InboxDisplayNode.ReceiptGroup,
    currency: String,
    onOpenReceipt: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        node.entries.forEachIndexed { index, entry ->
            val itemName = entry.draft.budgetItemId?.let { dataset.budgetItem(it)?.name } ?: "—"
            val lineText =
                entry.draft.comment?.takeIf { it.isNotBlank() } ?: InboxUiStrings.inboxLineFallback(index + 1)
            val hint = node.lineHints[entry.id].orEmpty()
            Column(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenReceipt).padding(vertical = 2.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "$lineText · $itemName",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${entry.draft.amount?.let(::journalAmount) ?: "—"} $currency",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
                if (hint.isNotEmpty()) {
                    Text(
                        hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun InboxSingleEntryCard(
    node: InboxDisplayNode.SingleEntry,
    ctx: InboxCardContext,
) {
    val draft = node.entry.draft
    val dark = isSystemInDarkTheme()
    val tinted = node.kind == OperationKind.Income || node.kind == OperationKind.Transfer
    val (tint, marker) =
        rowColors(node.kind, dark, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.outline)
    val selected = ctx.selectedId == node.id
    val shape = RoundedCornerShape(12.dp)
    val baseModifier =
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .let { mod ->
                if (tinted) {
                    mod.background(tint).drawBehind {
                        drawRect(marker, size = Size(ROW_MARKER_WIDTH_DP.dp.toPx(), size.height))
                    }
                } else {
                    val container =
                        if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        }
                    mod.background(container)
                }
            }.clickable { ctx.actions.onOpenNode(node) }
    Card(
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = if (selected || !tinted) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
        modifier = baseModifier,
    ) {
        SingleEntryCardContent(node, draft, ctx)
    }
}

private object SingleEntryFormatter {
    fun labels(
        node: InboxDisplayNode.SingleEntry,
        draft: kalita.core.OperationDraft,
        dataset: Dataset,
    ): SingleEntryDisplay {
        val typeName =
            draft.typeId?.let { Strings.operationTypeName(dataset.operationType(it)).ifEmpty { null } }
                ?: DesktopStrings.BANK_EXPENSE
        val itemName =
            draft.budgetItemId?.let {
                Strings.budgetItemName(dataset.operationTypes, dataset.budgetItem(it)).ifEmpty { null }
            }
                ?: "—"
        val currencyName = draft.currencyId?.let { dataset.currency(it)?.name } ?: "—"
        val dateText = draft.date?.let(Formatter::date) ?: InboxUiStrings.INBOX_NO_DATE
        return SingleEntryDisplay(
            typeName = typeName,
            title = "$itemName · $dateText",
            subtitle = subtitleText(node, draft, dataset),
            amountText = draft.amount?.let(::journalAmount) ?: "—",
            currencyName = currencyName,
        )
    }

    private fun subtitleText(
        node: InboxDisplayNode.SingleEntry,
        draft: kalita.core.OperationDraft,
        dataset: Dataset,
    ): String {
        val accountSummary =
            when (node.kind) {
                OperationKind.Transfer ->
                    "${accName(dataset, draft.accountFrom) ?: "?"} → ${accName(dataset, draft.accountTo) ?: "?"}"
                OperationKind.Income -> accName(dataset, draft.accountTo) ?: InboxUiStrings.INBOX_NO_ACCOUNT
                else -> accName(dataset, draft.accountFrom) ?: InboxUiStrings.INBOX_NO_ACCOUNT
            }
        return listOfNotNull(
            draft.counterpartyId?.let { dataset.counterparty(it)?.name },
            accountSummary,
            draft.comment?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }

    private fun accName(
        dataset: Dataset,
        id: Long?,
    ): String? = id?.let { dataset.account(it)?.name }
}

private data class SingleEntryDisplay(
    val typeName: String,
    val title: String,
    val subtitle: String,
    val amountText: String,
    val currencyName: String,
)

@Composable
private fun SingleEntryCardContent(
    node: InboxDisplayNode.SingleEntry,
    draft: kalita.core.OperationDraft,
    ctx: InboxCardContext,
) {
    val display = SingleEntryFormatter.labels(node, draft, ctx.dataset)
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(display.typeName, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text(display.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(display.subtitle, style = MaterialTheme.typography.bodySmall)
                Text(
                    node.device,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(modifier = Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.End) {
                Text(display.amountText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(display.currencyName, style = MaterialTheme.typography.labelSmall)
            }
            if (!ctx.readOnly) {
                InboxOverflowMenu(singleEntryMenuItems(node, ctx.actions), enabled = !ctx.busy)
            }
        }
        if (node.duplicateHint.isNotEmpty()) {
            InboxDuplicateBadge(node.duplicateHint, node.isDuplicateError, node.isExpansionHint)
        }
    }
}

private fun singleEntryMenuItems(
    node: InboxDisplayNode.SingleEntry,
    actions: InboxCardActions,
): List<Pair<String, () -> Unit>> =
    buildList {
        if (node.kind == null || node.kind == OperationKind.Expense) {
            add(Strings.INBOX_OPEN_AS_RECEIPT to { actions.onOpenNode(node) })
            add(Strings.INBOX_OPEN_AS_OPERATION to { actions.onEditAsOperation(node) })
        } else {
            add(InboxUiStrings.INBOX_EDIT_ACTION to { actions.onEditAsOperation(node) })
        }
        add(InboxUiStrings.INBOX_APPROVE to { actions.onApprove(node) })
        add(Strings.DUPLICATES_CHECK_BUTTON to { actions.onCheckDuplicates(node) })
        add(Strings.RECEIPT_REJECT to { actions.onReject(node) })
    }

@Composable
private fun InboxOverflowMenu(
    items: List<Pair<String, () -> Unit>>,
    enabled: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(
                painterResource(R.drawable.material_more_vert),
                contentDescription = InboxUiStrings.INBOX_ACTIONS_DESC,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { (label, onClick) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        onClick()
                    },
                )
            }
        }
    }
}

@Composable
private fun InboxDuplicateBadge(
    hint: String,
    isError: Boolean,
    isExpansion: Boolean,
) {
    val color =
        when {
            isError -> MaterialTheme.colorScheme.error
            isExpansion -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.tertiary
        }
    Text("${Strings.INBOX_POSSIBLE_DUPLICATES}: $hint", style = MaterialTheme.typography.labelSmall, color = color)
}

@Composable
internal fun InboxRecoveryCard(
    entry: InboxEntry,
    dataset: Dataset,
    readOnly: Boolean,
    busy: Boolean,
    onResolve: (String, Boolean) -> Unit,
) {
    val draft = entry.draft
    val item = draft.budgetItemId?.let { dataset.budgetItem(it)?.name } ?: "—"
    val amount = draft.amount?.let(::journalAmount) ?: "—"
    val currency = draft.currencyId?.let { dataset.currency(it)?.name } ?: "—"
    Card(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${entry.id} · $amount $currency · $item", fontWeight = FontWeight.Bold)
            Text(
                InboxUiStrings.INBOX_RECOVERY_ANDROID_HINT,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            if (!readOnly) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = !busy, onClick = { onResolve(entry.id, true) }) {
                        Text(InboxUiStrings.INBOX_COMMITTED)
                    }
                    TextButton(enabled = !busy, onClick = { onResolve(entry.id, false) }) {
                        Text(InboxUiStrings.INBOX_NOT_COMMITTED)
                    }
                }
            }
        }
    }
}

@Composable
internal fun InboxTopBar(
    showReconcile: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onReconcile: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextButton(onClick = onBack) { Text(AppStrings.BACK) }
        Text(
            Strings.INBOX_TITLE,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f),
        )
        if (showReconcile) {
            OutlinedButton(onClick = onReconcile) { Text(Strings.INBOX_RECONCILE_STATEMENTS) }
        }
        TextButton(onClick = onRefresh) { Text(Strings.REFRESH) }
    }
}

@Composable
internal fun InboxTabRow(
    showRecovery: Boolean,
    draftsCount: Int,
    recoveryCount: Int,
    onSelect: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = !showRecovery,
            onClick = { onSelect(false) },
            label = { Text(InboxUiStrings.inboxDraftsChip(draftsCount)) },
        )
        FilterChip(
            selected = showRecovery,
            onClick = { onSelect(true) },
            label = { Text(InboxUiStrings.inboxRecoveryChip(recoveryCount)) },
        )
    }
}
