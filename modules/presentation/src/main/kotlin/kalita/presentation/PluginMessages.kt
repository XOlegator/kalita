// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str

/**
 * Registers message keys belonging to built-in plugins (`backup`, `rates-cbr`, `import-apibank`,
 * `import-statement`), `plugin-host` (`RateLoader`), and `agent-api` UI models so that
 * `kalita.pot` and coverage counts always include them.
 */
object PluginMessages {
    val BACKUP_NAME by str("plugin.backup.name", "Database backups")
    val BACKUP_ON_CLOSE by str("plugin.backup.setting.backupOnClose", "Create backup before closing the program")
    val BACKUP_DIRECTORY by str("plugin.backup.setting.directory", "Backup folder")
    val BACKUP_DIR_PLACEHOLDER by str("plugin.backup.setting.directory.placeholder", "next to database")
    val BACKUP_KEEP by str("plugin.backup.setting.keep", "Keep last copies")
    val BACKUP_ACTION_NOW by str("plugin.backup.action.backup-now", "Create backup now")
    val BACKUP_UNKNOWN_ACTION by str("plugin.backup.unknown_action", "Unknown action: {actionId}")
    val BACKUP_NO_DB by str("plugin.backup.no_db", "No database is open")
    val BACKUP_DONE by str("plugin.backup.done", "Backup saved: {path}")
    val BACKUP_FAILED by str("plugin.backup.failed", "Failed to create backup in \"{dir}\": {reason}")

    val CBR_NAME by str("plugin.rates-cbr.name", "Bank of Russia exchange rates")
    val CBR_RANGE_INVALID by str("plugin.rates-cbr.range_invalid", "Start date is after end date")

    val APIBANK_NAME by str("plugin.import-apibank.name", "API Bank statement import (.xls)")
    val APIBANK_NO_HEADER by str("plugin.import-apibank.no_header", "Table header row (\"Value date\") not found")
    val APIBANK_NO_CLIENT by str("plugin.import-apibank.no_client", "\"Client name\" missing in statement header")
    val APIBANK_NO_ACCOUNT by str("plugin.import-apibank.no_account", "Account number not found in statement header")
    val APIBANK_NO_COLUMN by str("plugin.import-apibank.no_column", "Column \"{name}\" missing in table header")

    val STMT_NAME by str("plugin.import-statement.name", "CSV / OFX statement import")
    val STMT_CSV_NO_HEADER by str(
        "plugin.import-statement.csv_no_header",
        "CSV: header row not found — date and amount (or debit/credit) columns required, " +
            "e.g. Date, Amount, Currency, Description",
    )
    val STMT_CSV_BAD_DATE by str(
        "plugin.import-statement.csv_bad_date",
        "CSV: row {row}: unrecognized date \"{value}\"",
    )
    val STMT_CSV_BAD_AMOUNT by str(
        "plugin.import-statement.csv_bad_amount",
        "CSV: row {row}: unrecognized amount",
    )
    val STMT_CSV_BAD_START by str("plugin.import-statement.csv_bad_start", "CSV: invalid first data row index")
    val STMT_CSV_NEED_AMOUNT by str(
        "plugin.import-statement.csv_need_amount",
        "CSV: an amount column or debit/credit columns are required",
    )
    val STMT_CSV_COL_RANGE by str("plugin.import-statement.csv_col_range", "CSV: column index out of range")
    val STMT_CSV_COL_DUP by str(
        "plugin.import-statement.csv_col_dup",
        "CSV: the same column is mapped to multiple fields",
    )
    val STMT_OFX_NO_ROOT by str(
        "plugin.import-statement.ofx_no_root",
        "OFX: <OFX> section not found — not an OFX/QFX statement",
    )
    val STMT_OFX_NO_DATE by str("plugin.import-statement.ofx_no_date", "OFX: transaction missing DTPOSTED")
    val STMT_OFX_BAD_DATE by str("plugin.import-statement.ofx_bad_date", "OFX: unrecognized date \"{value}\"")
    val STMT_OFX_NO_AMOUNT by str("plugin.import-statement.ofx_no_amount", "OFX: transaction missing TRNAMT")

    val RATES_RANGE_INVALID by str("rates.loader.range_invalid", "Start date is after end date.")
    val RATES_QUOTE_MISSING by str(
        "rates.loader.quote_missing",
        "{source} quotes rates in \"{currency}\", which is not in the Currencies dictionary.",
    )
    val RATES_BASE_MISMATCH by str(
        "rates.loader.base_mismatch",
        "{source} quotes rates in \"{currency}\", while this database uses another base currency — " +
            "these rates cannot be imported.",
    )
    val RATES_IS_QUOTE by str(
        "rates.loader.is_quote",
        "This is the currency {source} quotes rates in — it does not need a rate.",
    )
    val RATES_UNKNOWN_CURRENCY by str(
        "rates.loader.unknown_currency",
        "{source} does not recognize currency \"{currency}\" — enter its code (e.g. USD).",
    )
    val RATES_NO_RATE_ON_DATE by str("rates.loader.no_rate_on_date", "{source}: no rate available for this date.")
    val RATES_FETCH_ERROR by str("rates.loader.fetch_error", "Failed to fetch rate ({source}): {reason}")

    val REC_NO_CONNECTION by str("recognition.no_connection", "Cannot connect to recognition service: {reason}")
    val REC_HTTP_ERROR by str("recognition.http_error", "Recognition service returned error {code}: {reason}")
    val REC_NO_IMAGES by str("recognition.no_images", "No receipt images provided")
    val REC_NOT_CONFIGURED by str(
        "recognition.not_configured",
        "Recognition is not configured: URL, model, and API key are required",
    )
    val REC_FAILED by str("recognition.failed", "Receipt not recognized: {reason}")
    val REC_NO_LINES by str("recognition.no_lines", "No receipt items found in the images")
    val REC_UNEXPECTED_REPLY by str(
        "recognition.unexpected_reply",
        "Unexpected response from recognition service",
    )
    val REC_UNPARSEABLE_REPLY by str(
        "recognition.unparseable_reply",
        "Could not parse model reply as receipt data",
    )
    val REC_NO_RECEIPT_DATA by str(
        "recognition.no_receipt_data",
        "Model did not return receipt data: {snippet}",
    )
    val REC_FRAME_LABEL by str("recognition.frame_label", "Photo {index} of {total}:")

    val FISCAL_HTTP_ERROR by str("fiscal.http_error", "Verification service returned an HTTP error")
    val FISCAL_TOO_LARGE by str("fiscal.too_large", "Verification response is too large")
    val FISCAL_INVALID_URL by str("fiscal.invalid_url", "Invalid receipt verification URL")
    val FISCAL_INVALID_RESPONSE by str("fiscal.invalid_response", "Verification response is invalid or unsupported")
    val FISCAL_FETCH_FAILED by str("fiscal.fetch_failed", "Failed to get response from verification service")
    val FISCAL_ITEM_FALLBACK by str("fiscal.item_fallback", "Receipt item")

    val REVIEW_EMPTY_LINES by str("receipt.review.empty_lines", "Receipt has no lines")
    val REVIEW_NO_ACCOUNT by str("receipt.review.no_account", "No payment account selected")
    val REVIEW_NO_DATE by str("receipt.review.no_date", "No date specified")
    val REVIEW_NON_POSITIVE_AMOUNT by str(
        "receipt.review.non_positive_amount",
        "Line {row}: amount must be greater than zero",
    )
    val REVIEW_NO_CATEGORY by str("receipt.review.no_category", "Line {row}: no category selected")
    val REVIEW_OP_ERROR by str("receipt.review.op_error", "Operation \"{comment}\": {error}")
    val INBOX_MIXED_CATEGORIES by str("inbox.mixed_categories", "Mixed ({count})")
}
