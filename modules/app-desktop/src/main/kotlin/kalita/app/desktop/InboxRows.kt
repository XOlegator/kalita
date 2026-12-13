// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.gui.QBrush
import kalita.core.OperationKind
import kalita.presentation.DesktopStrings
import kalita.presentation.Strings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal val agentHeaders: List<String>
    get() =
        listOf(
            DesktopStrings.INBOX_COL_CREATED,
            DesktopStrings.INBOX_COL_DATE,
            DesktopStrings.INBOX_COL_AMOUNT,
            DesktopStrings.INBOX_COL_CURRENCY,
            DesktopStrings.INBOX_COL_TYPE,
            DesktopStrings.INBOX_COL_CATEGORY,
            DesktopStrings.INBOX_COL_COUNTERPARTY,
            DesktopStrings.INBOX_COL_ACCOUNT_FROM,
            DesktopStrings.INBOX_COL_ACCOUNT_TO,
            DesktopStrings.INBOX_COL_COMMENT,
            Strings.INBOX_POSSIBLE_DUPLICATES,
            DesktopStrings.INBOX_COL_AGENT,
            DesktopStrings.INBOX_COL_REQUEST,
            "ID",
        )

internal val agentIdColumn: Int
    get() = agentHeaders.indexOf("ID")

internal fun agentInboxRows(
    result: JsonObject,
    locale: Locale = Locale.getDefault(Locale.Category.FORMAT),
    zone: ZoneId = ZoneId.systemDefault(),
): List<List<String>> =
    result.getValue("entries").jsonArray.map { element ->
        val entry = element.jsonObject
        val preview = entry.getValue("preview").jsonObject

        fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
        val created = entry.text("createdAt")
        val date = preview.text("date")
        val formattedCreated = formatInboxTimestamp(created, locale, zone)
        val formattedDate = formatInboxDate(date, locale)
        listOf(formattedCreated, formattedDate) +
            listOf(
                "amount",
                "currency",
                "operationType",
                "budgetItem",
                "counterparty",
                "accountFrom",
                "accountTo",
                "comment",
            ).map { preview.text(it) } +
            kalita.agent.api.inboxDuplicatesHint(entry) +
            listOf(entry.text("device"), entry.text("clientRequestId"), entry.text("id"))
    }

internal fun formatInboxTimestamp(
    iso: String,
    locale: Locale = Locale.getDefault(Locale.Category.FORMAT),
    zone: ZoneId = ZoneId.systemDefault(),
): String =
    runCatching {
        DateTimeFormatter
            .ofLocalizedDateTime(FormatStyle.MEDIUM)
            .withLocale(locale)
            .format(Instant.parse(iso).atZone(zone))
    }.getOrDefault(iso)

internal fun formatInboxDate(
    iso: String,
    locale: Locale = Locale.getDefault(Locale.Category.FORMAT),
): String =
    runCatching {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(LocalDate.parse(iso))
    }.getOrDefault(iso)

internal fun formatInboxLocalDate(
    date: LocalDate?,
    locale: Locale = Locale.getDefault(Locale.Category.FORMAT),
): String =
    date
        ?.let {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(it)
        }.orEmpty()

internal fun operationKindBackgroundBrush(
    kind: OperationKind?,
    darkTheme: Boolean = isDarkColorScheme(),
): QBrush? =
    when (kind) {
        OperationKind.Income -> QBrush(if (darkTheme) INCOME_BG_DARK else INCOME_BG_LIGHT)
        OperationKind.Transfer -> QBrush(if (darkTheme) TRANSFER_BG_DARK else TRANSFER_BG_LIGHT)
        else -> null
    }
