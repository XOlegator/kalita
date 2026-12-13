// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

/**
 * Pure-Kotlin parser for GNU Gettext `.po` and `.pot` files.
 * Supports UTF-8 (including optional BOM), `msgctxt`, `msgid`, `msgid_plural`, `msgstr`,
 * `msgstr[n]`, multiline quoted strings, standard C escapes, and header extraction.
 */
object PoParser {
    private enum class Field { Context, Id, PluralId, Translation }

    private class BuilderState {
        val comments = mutableListOf<String>()
        var context: String? = null
        var id: String? = null
        var pluralId: String? = null
        val translations = linkedMapOf<Int, StringBuilder>()
        var activeField: Field? = null
        var activePluralIndex: Int = 0
        var activeBuffer: StringBuilder? = null
        var hasContent: Boolean = false

        fun flushActive() {
            val buf = activeBuffer ?: return
            when (activeField) {
                Field.Context -> context = buf.toString()
                Field.Id -> id = buf.toString()
                Field.PluralId -> pluralId = buf.toString()
                Field.Translation -> translations[activePluralIndex] = buf
                null -> Unit
            }
            activeBuffer = null
        }

        fun buildAndReset(): PoEntry? {
            flushActive()
            val entryId = id ?: return null
            val entry =
                PoEntry(
                    context = context,
                    id = entryId,
                    pluralId = pluralId,
                    translations = translations.mapValues { it.value.toString() },
                    comments = comments.toList(),
                )
            comments.clear()
            context = null
            id = null
            pluralId = null
            translations.clear()
            activeField = null
            activePluralIndex = 0
            hasContent = false
            return entry
        }
    }

    /** Parses the full text of a `.po` or `.pot` file into a [PoCatalog]. */
    fun parse(text: String): PoCatalog {
        val clean = text.removePrefix("\uFEFF")
        val state = BuilderState()
        val parsed = mutableListOf<PoEntry>()
        clean.lineSequence().forEachIndexed { zeroIndex, rawLine ->
            processLine(zeroIndex + 1, rawLine.trim(), state, parsed)
        }
        state.buildAndReset()?.let(parsed::add)
        return splitHeaderEntry(parsed)
    }

    private fun processLine(
        lineNum: Int,
        line: String,
        state: BuilderState,
        parsed: MutableList<PoEntry>,
    ) {
        when {
            line.isEmpty() -> state.buildAndReset()?.let(parsed::add)
            line.startsWith("#") -> {
                if (state.id != null) state.buildAndReset()?.let(parsed::add)
                if (line.startsWith("#.")) state.comments += line.removePrefix("#.").trim()
            }
            line.startsWith("\"") -> {
                val buf =
                    state.activeBuffer
                        ?: throw PoParseException(lineNum, "Quoted string without preceding keyword")
                buf.append(decodeQuoted(lineNum, line))
            }
            else -> handleDirective(lineNum, line, state, parsed)
        }
    }

    private fun handleDirective(
        lineNum: Int,
        line: String,
        state: BuilderState,
        parsed: MutableList<PoEntry>,
    ) {
        when {
            line.startsWith("msgctxt ") || line.startsWith("msgctxt\"") -> {
                if (state.hasContent) state.buildAndReset()?.let(parsed::add)
                startField(lineNum, Field.Context, line.removePrefix("msgctxt").trimStart(), 0, state)
            }
            line.startsWith("msgid_plural ") || line.startsWith("msgid_plural\"") ->
                startField(lineNum, Field.PluralId, line.removePrefix("msgid_plural").trimStart(), 0, state)
            line.startsWith("msgid ") || line.startsWith("msgid\"") -> {
                if (state.id != null) state.buildAndReset()?.let(parsed::add)
                startField(lineNum, Field.Id, line.removePrefix("msgid").trimStart(), 0, state)
            }
            line.startsWith("msgstr[") -> handlePluralTranslation(lineNum, line, state)
            line.startsWith("msgstr ") || line.startsWith("msgstr\"") ->
                startField(lineNum, Field.Translation, line.removePrefix("msgstr").trimStart(), 0, state)
            else -> throw PoParseException(lineNum, "Unexpected token: $line")
        }
    }

    private fun handlePluralTranslation(
        lineNum: Int,
        line: String,
        state: BuilderState,
    ) {
        val close = line.indexOf(']')
        if (close <= "msgstr[".length) {
            throw PoParseException(lineNum, "Invalid plural translation header")
        }
        val idx =
            line.substring("msgstr[".length, close).toIntOrNull()
                ?: throw PoParseException(lineNum, "Invalid plural index")
        val rest = line.substring(close + 1).trimStart()
        startField(lineNum, Field.Translation, rest, idx, state)
    }

    private fun startField(
        lineNum: Int,
        field: Field,
        quotedPart: String,
        pluralIdx: Int,
        state: BuilderState,
    ) {
        state.flushActive()
        state.hasContent = true
        state.activeField = field
        state.activePluralIndex = pluralIdx
        state.activeBuffer = StringBuilder(decodeQuoted(lineNum, quotedPart))
    }

    private fun decodeQuoted(
        lineNum: Int,
        raw: String,
    ): String {
        val trimmed = raw.trim()
        if (trimmed.length < 2 || !trimmed.startsWith('"') || !trimmed.endsWith('"')) {
            throw PoParseException(lineNum, "Expected quoted string")
        }
        val body = trimmed.substring(1, trimmed.length - 1)
        val out = StringBuilder(body.length)
        var i = 0
        while (i < body.length) {
            val ch = body[i]
            if (ch == '\\') {
                if (i + 1 >= body.length) throw PoParseException(lineNum, "Trailing backslash in string")
                out.append(unescapeChar(lineNum, body[i + 1]))
                i += 2
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }

    private fun unescapeChar(
        lineNum: Int,
        code: Char,
    ): Char =
        when (code) {
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            '\\' -> '\\'
            '"' -> '"'
            '0' -> '\u0000'
            else -> throw PoParseException(lineNum, "Unsupported escape sequence \\$code")
        }

    private fun splitHeaderEntry(entries: List<PoEntry>): PoCatalog {
        val headers = linkedMapOf<String, String>()
        val messages = mutableListOf<PoEntry>()
        for (entry in entries) {
            if (entry.context == null && entry.id.isEmpty()) {
                entry.translations[0].orEmpty().lineSequence().forEach { line ->
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        headers[line.substring(0, colon).trim()] = line.substring(colon + 1).trim()
                    }
                }
            } else {
                messages += entry
            }
        }
        return PoCatalog(headers, messages)
    }
}
