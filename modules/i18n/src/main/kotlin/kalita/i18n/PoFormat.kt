// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

/** One parsed message entry from a GNU Gettext `.po` or `.pot` file. */
data class PoEntry(
    val context: String?,
    val id: String,
    val pluralId: String? = null,
    val translations: Map<Int, String> = emptyMap(),
    val comments: List<String> = emptyList(),
)

/** Parsed GNU Gettext `.po`/`.pot` translation catalog. */
class PoCatalog(
    val headers: Map<String, String>,
    val entries: List<PoEntry>,
) {
    private val byContextAndId: Map<Pair<String?, String>, PoEntry> =
        entries.associateBy { it.context to it.id }

    private val byIdFallback: Map<String, PoEntry> =
        entries.associateBy { it.id }

    val languageCode: String?
        get() = headers["Language"]?.trim()?.takeIf { it.isNotEmpty() }

    val languageName: String?
        get() = headers["X-Language-Name"]?.trim()?.takeIf { it.isNotEmpty() }

    val pluralFormsHeader: String?
        get() = headers["Plural-Forms"]?.trim()?.takeIf { it.isNotEmpty() }

    /** Looks up an entry by `(context, id)`, falling back to matching `id` without context. */
    fun find(
        context: String?,
        id: String,
    ): PoEntry? = byContextAndId[context to id] ?: byContextAndId[null to id] ?: byIdFallback[id]

    companion object {
        val EMPTY = PoCatalog(emptyMap(), emptyList())
    }
}

/** Raised when a `.po`/`.pot` file contains invalid Gettext syntax. */
class PoParseException(
    val line: Int,
    message: String,
) : IllegalArgumentException("Line $line: $message")
