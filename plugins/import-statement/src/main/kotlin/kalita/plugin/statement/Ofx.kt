// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.statement

import kalita.i18n.I18n
import kalita.plugin.api.BankTransaction
import java.nio.charset.Charset

private const val OFX_HEAD_BYTES = 600
private const val OFX_DATE_PREFIX_LEN = 14
private const val OFX_DATE_ONLY_LEN = 8

private val OFX_BLOCK_REGEX =
    Regex(
        "<(?:STMTRS|CCSTMTRS)>(.*?)(?:</(?:STMTRS|CCSTMTRS)>|(?=<(?:STMTRS|CCSTMTRS)>)|$)",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
private val OFX_TX_REGEX =
    Regex(
        "<STMTTRN>(.*?)(?:</STMTTRN>|(?=<STMTTRN>)|(?=</BANKTRANLIST>)|$)",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

/**
 * OFX/QFX (1.x SGML and 2.x XML) → transactions. Tag-based, not a full parser: closing tags are
 * optional in OFX 1.x, so a value runs to the next `<`.
 */
internal fun parseOfxStatement(
    bytes: ByteArray,
    source: String,
): List<BankTransaction> {
    val text = decodeOfxText(bytes)
    require(text.contains("<OFX", ignoreCase = true) || text.contains("<STMTTRN", ignoreCase = true)) {
        I18n.t("plugin.import-statement.ofx_no_root", "OFX: <OFX> section not found — not an OFX/QFX statement")
    }
    val seen = HashMap<String, Int>()
    val blocks =
        OFX_BLOCK_REGEX
            .findAll(text)
            .map { it.groupValues[1] }
            .toList()
            .ifEmpty { listOf(text) }
    return blocks.flatMap { parseOfxBlock(it, source, seen) }
}

private fun decodeOfxText(bytes: ByteArray): String {
    val head = String(bytes, 0, minOf(bytes.size, OFX_HEAD_BYTES), Charsets.ISO_8859_1)
    val charset = Regex("CHARSET:\\s*(\\w+)").find(head)?.groupValues?.get(1)
    val windows1252 = Charset.forName("windows-1252")
    return if (charset == "1252") String(bytes, windows1252) else decodeText(bytes, windows1252)
}

private fun parseOfxBlock(
    block: String,
    source: String,
    seen: MutableMap<String, Int>,
): List<BankTransaction> {
    val currency = tag(block, "CURDEF")?.uppercase() ?: "XXX"
    val account = tag(block, "ACCTID") ?: "ofx"
    return OFX_TX_REGEX
        .findAll(block)
        .map { match -> parseOfxTransaction(match.groupValues[1], source, account, currency, seen) }
        .toList()
}

private fun parseOfxTransaction(
    txBlock: String,
    source: String,
    account: String,
    blockCurrency: String,
    seen: MutableMap<String, Int>,
): BankTransaction {
    val posted =
        requireNotNull(tag(txBlock, "DTPOSTED")) {
            I18n.t("plugin.import-statement.ofx_no_date", "OFX: transaction missing DTPOSTED")
        }
    val dateToken = posted.take(OFX_DATE_PREFIX_LEN).substringBefore('[').substringBefore('.')
    val at =
        requireNotNull(parseDateTime(dateToken, DateOrder.DayFirst)) {
            I18n.t(
                "plugin.import-statement.ofx_bad_date",
                "OFX: unrecognized date \"{value}\"",
                mapOf("value" to posted),
            )
        }
    val amount =
        requireNotNull(tag(txBlock, "TRNAMT")?.let(::parseAmount)) {
            I18n.t("plugin.import-statement.ofx_no_amount", "OFX: transaction missing TRNAMT")
        }
    val name = tag(txBlock, "NAME")
    val memo = tag(txBlock, "MEMO")
    val description = listOfNotNull(name, memo).filter { it.isNotBlank() }.distinct().joinToString(", ")
    val fitId = tag(txBlock, "FITID")
    val base = "$account|${at.toLocalDate()}|${amount.toPlainString()}|$blockCurrency|$description"
    val externalId =
        if (!fitId.isNullOrBlank()) {
            sha("$account|$fitId")
        } else {
            sha("$base|${seen.merge(base, 1, Int::plus)}")
        }
    return BankTransaction(
        source = source,
        externalId = externalId,
        bankAccount = account,
        postedAt = at.toLocalDate(),
        operationAt = at.takeIf { posted.length > OFX_DATE_ONLY_LEN && it.toLocalTime().toSecondOfDay() != 0 },
        amount = amount,
        currency = tag(txBlock, "CURRENCY")?.uppercase() ?: blockCurrency,
        description = description,
        merchant = name?.takeIf { it.isNotBlank() },
        mcc = null,
        status = BankTransaction.Status.Posted,
    )
}

private fun tag(
    block: String,
    name: String,
): String? =
    Regex("<$name>([^<\\r\\n]*)", RegexOption.IGNORE_CASE)
        .find(block)
        ?.groupValues
        ?.get(1)
        ?.trim()
        ?.replace("&amp;", "&")
        ?.replace("&lt;", "<")
        ?.replace("&gt;", ">")
        ?.takeIf { it.isNotEmpty() }
