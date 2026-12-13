// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

/** One source entry used to generate the `kalita.pot` translation template. */
data class PotTemplateEntry(
    val context: String,
    val id: String,
    val pluralId: String? = null,
    val comment: String? = null,
)

/** Formats GNU Gettext `.pot` template catalogs deterministically. */
object PoWriter {
    /** Renders [entries] as a valid UTF-8 GNU Gettext `.pot` template with SPDX headers. */
    fun formatPot(
        entries: List<PotTemplateEntry>,
        projectVersion: String = "1.0",
    ): String =
        buildString {
            // REUSE-IgnoreStart
            appendLine("# SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>")
            appendLine("# SPDX-License-Identifier: GPL-3.0-only")
            // REUSE-IgnoreEnd
            appendLine("#")
            appendLine("# Translation template for Kalita.")
            appendLine("# Do not edit generated msgid values; copy this file to <lang>.po to translate.")
            appendLine("""msgid """"")
            appendLine("""msgstr """"")
            appendLine(""""Project-Id-Version: Kalita $projectVersion\n"""")
            appendLine(""""MIME-Version: 1.0\n"""")
            appendLine(""""Content-Type: text/plain; charset=UTF-8\n"""")
            appendLine(""""Content-Transfer-Encoding: 8bit\n"""")
            appendLine(""""Plural-Forms: nplurals=2; plural=(n != 1);\n"""")
            for (entry in entries) {
                appendLine()
                entry.comment?.takeIf { it.isNotBlank() }?.let { appendLine("#. $it") }
                appendQuotedDirective("msgctxt", entry.context)
                appendQuotedDirective("msgid", entry.id)
                if (entry.pluralId != null) {
                    appendQuotedDirective("msgid_plural", entry.pluralId)
                    appendLine("msgstr[0] \"\"")
                    appendLine("msgstr[1] \"\"")
                } else {
                    appendLine("msgstr \"\"")
                }
            }
        }

    private fun StringBuilder.appendQuotedDirective(
        keyword: String,
        value: String,
    ) {
        if ('\n' !in value) {
            append(keyword)
                .append(' ')
                .append('"')
                .append(escape(value))
                .appendLine('"')
            return
        }
        append(keyword).appendLine(" \"\"")
        val lines = value.split('\n')
        lines.forEachIndexed { idx, part ->
            val suffix = if (idx < lines.lastIndex) "\n" else ""
            append('"').append(escape(part + suffix)).appendLine('"')
        }
    }

    private fun escape(text: String): String =
        buildString(text.length) {
            for (ch in text) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(ch)
                }
            }
        }
}
