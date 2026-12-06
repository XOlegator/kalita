// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.statement

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

private const val UTF8_BOM_SIZE = 3
private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
private const val DELIMITER_SAMPLE_LINES = 20
private const val MIN_DELIMITER_COLUMNS = 2
private const val DELIMITER_COUNT_WEIGHT = 100

/** Bytes → text: UTF-8 (BOM allowed) when valid, otherwise windows-1251 (the usual legacy export). */
internal fun decodeText(
    bytes: ByteArray,
    fallback: Charset = Charset.forName("windows-1251"),
): String {
    val hasBom =
        bytes.size >= UTF8_BOM_SIZE &&
            bytes[0] == UTF8_BOM[0] &&
            bytes[1] == UTF8_BOM[1] &&
            bytes[2] == UTF8_BOM[2]
    val body = if (hasBom) bytes.copyOfRange(UTF8_BOM_SIZE, bytes.size) else bytes
    return try {
        Charsets.UTF_8
            .newDecoder()
            .onMalformedInput(
                CodingErrorAction.REPORT,
            ).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(body))
            .toString()
    } catch (_: CharacterCodingException) {
        String(body, fallback)
    }
}

/** Picks the separator that gives the most consistent multi-column split over the first lines. */
internal fun detectDelimiter(text: String): Char {
    val lines =
        text
            .lineSequence()
            .filter { it.isNotBlank() }
            .take(DELIMITER_SAMPLE_LINES)
            .toList()
    return listOf(';', ',', '\t', '|').maxBy { d ->
        val counts = lines.map { l -> parseCsv(l, d).firstOrNull()?.size ?: 1 }
        val common = counts.groupingBy { it }.eachCount().maxByOrNull { it.value }
        if (common == null || common.key < MIN_DELIMITER_COLUMNS) {
            0
        } else {
            common.value * DELIMITER_COUNT_WEIGHT + common.key
        }
    }
}

/** RFC 4180 reader: quoted fields, doubled quotes, newlines inside quotes; blank rows are dropped. */
internal fun parseCsv(
    text: String,
    delimiter: Char,
): List<List<String>> {
    val state = CsvParserState(delimiter)
    var i = 0
    while (i < text.length) {
        i += state.step(text, i)
    }
    state.finish()
    return state.rows
}

private class CsvParserState(
    private val delimiter: Char,
) {
    val rows = ArrayList<List<String>>()
    private val row = ArrayList<String>()
    private val field = StringBuilder()
    private var quoted = false

    fun step(
        text: String,
        index: Int,
    ): Int {
        val c = text[index]
        return when {
            quoted -> stepQuoted(text, index, c)
            c == '"' && field.isBlank() -> {
                field.setLength(0)
                quoted = true
                1
            }
            c == delimiter -> {
                endField()
                1
            }
            c == '\r' -> {
                endRow()
                if (index + 1 < text.length && text[index + 1] == '\n') 2 else 1
            }
            c == '\n' -> {
                endRow()
                1
            }
            else -> {
                field.append(c)
                1
            }
        }
    }

    private fun stepQuoted(
        text: String,
        index: Int,
        c: Char,
    ): Int =
        when {
            c == '"' && index + 1 < text.length && text[index + 1] == '"' -> {
                field.append('"')
                2
            }
            c == '"' -> {
                quoted = false
                1
            }
            else -> {
                field.append(c)
                1
            }
        }

    fun finish() {
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()
    }

    private fun endField() {
        row.add(field.toString())
        field.setLength(0)
    }

    private fun endRow() {
        endField()
        if (row.any { it.isNotBlank() }) rows.add(row.toList())
        row.clear()
    }
}
