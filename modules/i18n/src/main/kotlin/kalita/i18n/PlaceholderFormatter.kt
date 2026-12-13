// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

/**
 * Formats messages containing named `{placeholder}` tokens and extracts placeholder names
 * for translation validation. Unknown placeholders are kept verbatim so malformed user
 * translations never throw at runtime.
 */
object PlaceholderFormatter {
    private val PLACEHOLDER_REGEX = Regex("""\{([A-Za-z0-9_]+)\}""")

    /** Replaces `{name}` placeholders in [template] using values from [args]. */
    fun format(
        template: String,
        args: Map<String, Any?>,
    ): String {
        if (args.isEmpty() || '{' !in template) return template
        return PLACEHOLDER_REGEX.replace(template) { match ->
            val key = match.groupValues[1]
            if (key in args) args[key]?.toString().orEmpty() else match.value
        }
    }

    /** Returns the set of `{name}` placeholder names declared in [template]. */
    fun extract(template: String): Set<String> =
        PLACEHOLDER_REGEX
            .findAll(template)
            .map { it.groupValues[1] }
            .toSet()
}
