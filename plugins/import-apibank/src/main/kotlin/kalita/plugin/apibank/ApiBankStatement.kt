// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.apibank

import kalita.i18n.I18n
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** One line of the statement's transaction table, as the bank wrote it. */
data class StatementLine(
    val valueDate: LocalDate,
    val otherPartyAccount: String?,
    val description: String,
    val status: String,
    val amount: BigDecimal,
    val currency: String,
    /** The bank's own conversion column («Amount in RSD») — kept for display, not used for matching. */
    val amountInBase: BigDecimal?,
)

data class Statement(
    val clientName: String,
    /** e.g. `375-5550000007089-69EUR` — the trailing ISO code is the account currency. */
    val accountNumber: String,
    val accountCurrency: String?,
    val from: LocalDate?,
    val to: LocalDate?,
    val lines: List<StatementLine>,
)

/**
 * Layout of API Bank's "AccountData_Transactions_<id>[_CUR].xls" export, as observed on real files
 * (not from any published spec): a label/value header block («Client name», the account number
 * with its currency suffix, «From … To …»), then a table whose header row holds «Value date»,
 * «Other party account», «Description», «Status», «Amount», «Currency», «Amount in RSD». Cells are
 * located by those labels, never by fixed row/column numbers, so a shifted or widened export
 * still parses; every cell is text in the real export, numeric/date cells are accepted too.
 */
internal object ApiBankStatementParser {
    private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/uuuu")
    private val ACCOUNT = Regex("""^\s*(\d{3}-\d{6,}-\d{2})\s*([A-Z]{3})?\s*$""")
    private val EXCEL_EPOCH: LocalDate = LocalDate.of(1899, 12, 30)
    private const val MONEY_SCALE = 2

    private data class StatementHeader(
        val clientName: String?,
        val accountNumber: String?,
        val accountCurrency: String?,
        val from: LocalDate?,
        val to: LocalDate?,
    )

    private data class ColumnMap(
        val date: Int,
        val description: Int,
        val status: Int,
        val amount: Int,
        val currency: Int?,
        val other: Int?,
        val base: Int?,
    )

    fun parse(sheet: BiffSheet): Statement {
        val headerRow =
            (0 until sheet.rowCount).firstOrNull { r ->
                sheet.row(r).any { (_, v) -> v.toString().trim().equals("Value date", ignoreCase = true) }
            } ?: error(
                I18n.t("plugin.import-apibank.no_header", "Table header row (\"Value date\") not found"),
            )
        val columns = sheet.row(headerRow).associate { (c, v) -> v.toString().trim().lowercase() to c }
        val cols = mapColumns(columns)
        val header = parseHeaderMetadata(sheet, headerRow)
        val lines = parseStatementRows(sheet, headerRow, cols, header.accountCurrency)
        return Statement(
            clientName =
                header.clientName?.takeIf { it.isNotEmpty() }
                    ?: error(
                        I18n.t("plugin.import-apibank.no_client", "\"Client name\" missing in statement header"),
                    ),
            accountNumber =
                header.accountNumber
                    ?: error(
                        I18n.t("plugin.import-apibank.no_account", "Account number not found in statement header"),
                    ),
            accountCurrency = header.accountCurrency,
            from = header.from,
            to = header.to,
            lines = lines,
        )
    }

    private fun mapColumns(columns: Map<String, Int>): ColumnMap {
        fun col(name: String) =
            columns[name.lowercase()]
                ?: error(
                    I18n.t(
                        "plugin.import-apibank.no_column",
                        "Column \"{name}\" missing in table header",
                        mapOf("name" to name),
                    ),
                )
        return ColumnMap(
            date = col("Value date"),
            description = col("Description"),
            status = col("Status"),
            amount = col("Amount"),
            currency = columns["currency"],
            other = columns["other party account"],
            base = columns.entries.firstOrNull { it.key.startsWith("amount in ") }?.value,
        )
    }

    private fun parseHeaderMetadata(
        sheet: BiffSheet,
        headerRow: Int,
    ): StatementHeader {
        var clientName: String? = null
        var accountNumber: String? = null
        var accountCurrency: String? = null
        var from: LocalDate? = null
        var to: LocalDate? = null
        for (r in 0 until headerRow) {
            val row = sheet.row(r)
            for ((i, cell) in row.withIndex()) {
                val label = cell.second.toString().trim()
                val nextCell = row.getOrNull(i + 1)?.second
                val next = nextCell?.toString()?.trim()
                when {
                    label.equals("Client name", ignoreCase = true) -> clientName = next
                    label.equals("From", ignoreCase = true) -> from = nextCell?.let(::parseDate)
                    label.equals("To", ignoreCase = true) -> to = nextCell?.let(::parseDate)
                    else ->
                        ACCOUNT.matchEntire(label)?.let { m ->
                            accountNumber = m.groupValues[1] + m.groupValues[2]
                            accountCurrency = m.groupValues[2].takeIf { it.isNotEmpty() }
                        }
                }
            }
        }
        return StatementHeader(clientName, accountNumber, accountCurrency, from, to)
    }

    private fun parseStatementRows(
        sheet: BiffSheet,
        headerRow: Int,
        cols: ColumnMap,
        accountCurrency: String?,
    ): List<StatementLine> =
        (headerRow + 1 until sheet.rowCount).mapNotNull { r ->
            val date = sheet.value(r, cols.date)?.let(::parseDate)
            val amount = sheet.value(r, cols.amount)?.let(::parseAmount)
            if (date == null || amount == null) {
                null
            } else {
                StatementLine(
                    valueDate = date,
                    otherPartyAccount =
                        cols.other
                            ?.let { sheet.value(r, it) }
                            ?.toString()
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() },
                    description =
                        sheet
                            .value(r, cols.description)
                            ?.toString()
                            ?.trim()
                            .orEmpty(),
                    status =
                        sheet
                            .value(r, cols.status)
                            ?.toString()
                            ?.trim()
                            .orEmpty(),
                    amount = amount,
                    currency =
                        (
                            cols.currency
                                ?.let { sheet.value(r, it) }
                                ?.toString()
                                ?.trim()
                                ?.takeIf { it.isNotEmpty() }
                                ?: accountCurrency.orEmpty()
                        ).uppercase(),
                    amountInBase = cols.base?.let { sheet.value(r, it) }?.let(::parseAmount),
                )
            }
        }

    private fun parseDateOrNull(text: String): LocalDate? =
        runCatching { LocalDate.parse(text.trim(), DATE) }.getOrNull()

    /** Text `MM/dd/yyyy` as the bank writes it, or an Excel serial day if a cell came through as a number. */
    fun parseDate(cell: Any): LocalDate? =
        when (cell) {
            is Double -> if (cell > 1) EXCEL_EPOCH.plusDays(cell.toLong()) else null
            else -> parseDateOrNull(cell.toString())
        }

    /** `"-16,835.00"` / `"1,650.00"` / `"-0.00"` (thousands separated by commas, dot decimals), or a numeric cell. */
    fun parseAmount(cell: Any): BigDecimal? =
        when (cell) {
            is Double -> BigDecimal.valueOf(cell).setScale(MONEY_SCALE, RoundingMode.HALF_UP)
            else -> {
                val t =
                    cell
                        .toString()
                        .trim()
                        .replace(",", "")
                        .replace("\u00A0", "")
                        .replace(" ", "")
                if (t.isEmpty()) {
                    null
                } else {
                    runCatching { BigDecimal(t).setScale(MONEY_SCALE, RoundingMode.HALF_UP) }.getOrNull()
                }
            }
        }
}
