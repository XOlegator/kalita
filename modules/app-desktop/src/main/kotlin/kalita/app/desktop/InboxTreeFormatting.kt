// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.gui.QBrush
import io.qt.gui.QColor
import io.qt.gui.QFont
import kalita.agent.api.InboxDisplayNode
import kalita.agent.api.InboxEntry
import kalita.core.Dataset
import kalita.core.OperationKind
import kalita.presentation.DesktopStrings
import kalita.presentation.Formatter
import kalita.presentation.ImportUiStrings
import kalita.presentation.InboxUiStrings
import kalita.presentation.Strings
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal const val INBOX_COL_CREATED = 0
internal const val INBOX_COL_DATE = 1
internal const val INBOX_COL_AMOUNT = 2
internal const val INBOX_COL_CURRENCY = 3
internal const val INBOX_COL_TYPE = 4
internal const val INBOX_COL_ITEM = 5
internal const val INBOX_COL_PARTY = 6
internal const val INBOX_COL_FROM = 7
internal const val INBOX_COL_TO = 8
internal const val INBOX_COL_COMMENT = 9
internal const val INBOX_COL_DUPLICATES = 10
internal const val INBOX_COL_DEVICE = 11
internal const val INBOX_COL_REQUEST = 12
internal const val INBOX_COL_ID = 13

internal data class InboxFormatContext(
    val dataset: Dataset,
    val locale: Locale,
    val zone: ZoneId,
)

internal fun inboxRowDisplayText(
    row: InboxTreeRow,
    col: Int,
    ctx: InboxFormatContext,
): String =
    when (row) {
        is InboxTreeRow.Group -> groupCells(row.node, ctx).getOrElse(col) { "" }
        is InboxTreeRow.Child ->
            entryCells(
                createdText = InboxUiStrings.inboxLineFallback(row.index + 1),
                entry = row.entry,
                duplicateHint = row.group.lineHints[row.entry.id].orEmpty(),
                ctx = ctx,
            ).getOrElse(col) { "" }
        is InboxTreeRow.Single ->
            entryCells(
                createdText = formatInstantText(row.node.createdAt, ctx),
                entry = row.node.entry,
                duplicateHint = row.node.duplicateHint,
                ctx = ctx,
            ).getOrElse(col) { "" }
    }

internal fun inboxRowBackgroundBrush(row: InboxTreeRow): QBrush? =
    when (row) {
        is InboxTreeRow.Single -> operationKindBackgroundBrush(row.node.kind)
        is InboxTreeRow.Group, is InboxTreeRow.Child -> null
    }

internal fun inboxRowForegroundBrush(
    row: InboxTreeRow,
    col: Int,
): QBrush? =
    when {
        row is InboxTreeRow.Child && col == INBOX_COL_CREATED -> QBrush(QColor(mutedTextColor()))
        col != INBOX_COL_DUPLICATES -> null
        row is InboxTreeRow.Group && row.node.isExpansionHint -> QBrush(QColor(successTextColor()))
        row is InboxTreeRow.Group && row.node.isDuplicateError -> QBrush(QColor(repeatLabelColor()))
        row is InboxTreeRow.Single && row.node.isDuplicateError -> QBrush(QColor(repeatLabelColor()))
        else -> null
    }

internal fun inboxRowFont(
    row: InboxTreeRow,
    col: Int,
): QFont? {
    val nonExpenseSingle =
        row is InboxTreeRow.Single &&
            (row.node.kind == OperationKind.Income || row.node.kind == OperationKind.Transfer)
    return if (col == INBOX_COL_TYPE && (row is InboxTreeRow.Group || nonExpenseSingle)) {
        QFont().apply { setBold(true) }
    } else {
        null
    }
}

private fun groupCells(
    node: InboxDisplayNode.ReceiptGroup,
    ctx: InboxFormatContext,
): List<String> =
    listOf(
        formatInstantText(node.createdAt, ctx),
        formatInboxLocalDate(node.date, ctx.locale),
        Formatter.amount(node.totalAmount),
        ctx.dataset
            .currency(node.currencyId)
            ?.name
            .orEmpty(),
        ImportUiStrings.receiptGroupLabel(node.entries.size),
        node.budgetItemSummary,
        node.merchant.orEmpty(),
        ctx.dataset
            .account(node.accountFromId)
            ?.name
            .orEmpty(),
        "",
        node.meta?.note?.takeIf { it.isNotBlank() } ?: node.merchant.orEmpty(),
        node.duplicateHint,
        node.device,
        node.clientRequestId,
        node.groupId,
    )

private fun entryCells(
    createdText: String,
    entry: InboxEntry,
    duplicateHint: String,
    ctx: InboxFormatContext,
): List<String> {
    val d = entry.draft
    val ds = ctx.dataset
    val kindName =
        ds.operationType(d.typeId)?.let(Strings::operationTypeName)?.takeIf(String::isNotEmpty)
            ?: entry.bankTx
                ?.let {
                    if (it.amount.signum() < 0) DesktopStrings.BANK_EXPENSE else DesktopStrings.BANK_INCOME
                }.orEmpty()
    val currencyName = ds.currency(d.currencyId)?.name ?: entry.bankTx?.currency.orEmpty()
    return listOf(
        createdText,
        formatInboxLocalDate(d.date, ctx.locale),
        d.amount
            ?.setScale(2, RoundingMode.HALF_UP)
            ?.toPlainString()
            .orEmpty(),
        currencyName,
        kindName,
        Strings.budgetItemName(ds.operationTypes, ds.budgetItem(d.budgetItemId)),
        ds.counterparty(d.counterpartyId)?.name ?: entry.bankTx?.merchant.orEmpty(),
        ds.account(d.accountFrom)?.name.orEmpty(),
        ds.account(d.accountTo)?.name.orEmpty(),
        d.comment.orEmpty(),
        duplicateHint,
        entry.device,
        entry.clientRequestId,
        entry.id,
    )
}

private fun formatInstantText(
    instant: Instant,
    ctx: InboxFormatContext,
): String =
    DateTimeFormatter
        .ofLocalizedDateTime(FormatStyle.MEDIUM)
        .withLocale(ctx.locale)
        .format(instant.atZone(ctx.zone))
