// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.i18n.PotTemplateEntry

/**
 * Source `.pot` catalog entries for modules that depend on `:modules:i18n` directly (`:modules:agent-api`,
 * `:modules:plugin-host`, `:plugins:*`) so a single exported template covers the entire application.
 * Synchronized and verified by `I18nVerificationTest`.
 */
internal object ExternalCatalogEntries {
    val entries: List<PotTemplateEntry> =
        listOf(
            PotTemplateEntry("inbox.mixed_categories", "Mixed ({count})"),
            PotTemplateEntry("fiscal.http_error", "Verification service returned an HTTP error"),
            PotTemplateEntry("fiscal.too_large", "Verification response is too large"),
            PotTemplateEntry("fiscal.invalid_url", "Invalid receipt verification URL"),
            PotTemplateEntry("fiscal.invalid_response", "Verification response is invalid or unsupported"),
            PotTemplateEntry("fiscal.fetch_failed", "Failed to get response from verification service"),
            PotTemplateEntry("fiscal.item_fallback", "Receipt item"),
            PotTemplateEntry("recognition.no_connection", "Cannot connect to recognition service: {reason}"),
            PotTemplateEntry("recognition.http_error", "Recognition service returned error {code}: {reason}"),
            PotTemplateEntry("recognition.no_images", "No receipt images provided"),
            PotTemplateEntry(
                "recognition.not_configured",
                "Recognition is not configured: URL, model, and API key are required",
            ),
            PotTemplateEntry("recognition.failed", "Receipt not recognized: {reason}"),
            PotTemplateEntry("recognition.no_lines", "No receipt items found in the images"),
            PotTemplateEntry("recognition.unexpected_reply", "Unexpected response from recognition service"),
            PotTemplateEntry("recognition.unparseable_reply", "Could not parse model reply as receipt data"),
            PotTemplateEntry("recognition.frame_label", "Photo {index} of {total}:"),
            PotTemplateEntry("recognition.no_receipt_data", "Model did not return receipt data: {snippet}"),
            PotTemplateEntry("receipt.review.empty_lines", "Receipt has no lines"),
            PotTemplateEntry("receipt.review.no_account", "No payment account selected"),
            PotTemplateEntry("receipt.review.no_date", "No date specified"),
            PotTemplateEntry("receipt.review.non_positive_amount", "Line {row}: amount must be greater than zero"),
            PotTemplateEntry("receipt.review.no_category", "Line {row}: no category selected"),
            PotTemplateEntry("receipt.review.op_error", "Operation \"{comment}\": {error}"),
            PotTemplateEntry("rates.loader.range_invalid", "Start date is after end date."),
            PotTemplateEntry(
                "rates.loader.quote_missing",
                "{source} quotes rates in \"{currency}\", which is not in the Currencies dictionary.",
            ),
            PotTemplateEntry(
                "rates.loader.base_mismatch",
                "{source} quotes rates in \"{currency}\", while this database uses another base currency — " +
                    "these rates cannot be imported.",
            ),
            PotTemplateEntry(
                "rates.loader.is_quote",
                "This is the currency {source} quotes rates in — it does not need a rate.",
            ),
            PotTemplateEntry(
                "rates.loader.unknown_currency",
                "{source} does not recognize currency \"{currency}\" — enter its code (e.g. USD).",
            ),
            PotTemplateEntry("rates.loader.no_rate_on_date", "{source}: no rate available for this date."),
            PotTemplateEntry("rates.loader.fetch_error", "Failed to fetch rate ({source}): {reason}"),
            PotTemplateEntry("plugin.rates-cbr.name", "Bank of Russia exchange rates"),
            PotTemplateEntry("plugin.rates-cbr.range_invalid", "Start date is after end date"),
            PotTemplateEntry("plugin.backup.name", "Database backups"),
            PotTemplateEntry("plugin.backup.setting.backupOnClose", "Create backup before closing the program"),
            PotTemplateEntry("plugin.backup.setting.directory", "Backup folder"),
            PotTemplateEntry("plugin.backup.setting.directory.placeholder", "next to database"),
            PotTemplateEntry("plugin.backup.setting.keep", "Keep last copies"),
            PotTemplateEntry("plugin.backup.action.backup-now", "Create backup now"),
            PotTemplateEntry("plugin.backup.unknown_action", "Unknown action: {actionId}"),
            PotTemplateEntry("plugin.backup.no_db", "No database is open"),
            PotTemplateEntry("plugin.backup.done", "Backup saved: {path}"),
            PotTemplateEntry("plugin.backup.failed", "Failed to create backup in \"{dir}\": {reason}"),
            PotTemplateEntry("plugin.import-statement.name", "CSV / OFX statement import"),
            PotTemplateEntry(
                "plugin.import-statement.ofx_no_root",
                "OFX: <OFX> section not found — not an OFX/QFX statement",
            ),
            PotTemplateEntry("plugin.import-statement.ofx_no_date", "OFX: transaction missing DTPOSTED"),
            PotTemplateEntry("plugin.import-statement.ofx_bad_date", "OFX: unrecognized date \"{value}\""),
            PotTemplateEntry("plugin.import-statement.ofx_no_amount", "OFX: transaction missing TRNAMT"),
            PotTemplateEntry(
                "plugin.import-statement.csv_no_header",
                "CSV: header row not found — date and amount (or debit/credit) columns required, " +
                    "e.g. Date, Amount, Currency, Description",
            ),
            PotTemplateEntry("plugin.import-statement.csv_bad_date", "CSV: row {row}: unrecognized date \"{value}\""),
            PotTemplateEntry("plugin.import-statement.csv_bad_amount", "CSV: row {row}: unrecognized amount"),
            PotTemplateEntry("plugin.import-statement.csv_bad_start", "CSV: invalid first data row index"),
            PotTemplateEntry(
                "plugin.import-statement.csv_need_amount",
                "CSV: an amount column or debit/credit columns are required",
            ),
            PotTemplateEntry("plugin.import-statement.csv_col_range", "CSV: column index out of range"),
            PotTemplateEntry(
                "plugin.import-statement.csv_col_dup",
                "CSV: the same column is mapped to multiple fields",
            ),
            PotTemplateEntry("plugin.import-apibank.name", "API Bank statement import (.xls)"),
            PotTemplateEntry("plugin.import-apibank.no_header", "Table header row (\"Value date\") not found"),
            PotTemplateEntry("plugin.import-apibank.no_client", "\"Client name\" missing in statement header"),
            PotTemplateEntry("plugin.import-apibank.no_account", "Account number not found in statement header"),
            PotTemplateEntry("plugin.import-apibank.no_column", "Column \"{name}\" missing in table header"),
        )
}
