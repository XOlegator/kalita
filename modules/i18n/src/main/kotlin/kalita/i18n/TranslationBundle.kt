// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

import java.util.Locale

private const val SCRIPT_SUBTAG_LENGTH = 4
private const val REGION_SUBTAG_LENGTH = 2

internal data class TranslationBundle(
    val code: String,
    val nativeName: String,
    val englishName: String,
    val catalog: PoCatalog,
    val pluralSpec: PluralRuleSpec,
    val builtIn: Boolean,
    val filePath: String? = null,
) {
    fun translate(
        context: String,
        english: String,
        args: Map<String, Any?>,
    ): String {
        val raw =
            catalog
                .find(context, english)
                ?.translations
                ?.get(0)
                ?.takeIf { it.isNotEmpty() }
                ?: english
        return PlaceholderFormatter.format(raw, args)
    }

    fun translatePlural(
        context: String,
        singular: String,
        plural: String,
        count: Int,
        args: Map<String, Any?>,
    ): String {
        val entry = catalog.find(context, singular)
        val slot = pluralSpec.selector.select(count)
        val translated =
            entry
                ?.translations
                ?.get(slot)
                ?.takeIf { it.isNotEmpty() }
                ?: if (count == 1) singular else plural
        return PlaceholderFormatter.format(translated, args)
    }

    fun countTranslated(baseKeys: Set<Pair<String, String>>): Int =
        if (baseKeys.isEmpty()) {
            catalog.entries.count { entry -> entry.translations.values.any { it.isNotEmpty() } }
        } else {
            baseKeys.count { (ctx, id) ->
                val entry = catalog.find(ctx, id)
                entry != null && entry.translations.values.any { it.isNotEmpty() }
            }
        }
}

/** Normalizes a language tag (e.g. `sr_latn` -> `sr-Latn`, `RU` -> `ru`). */
fun normalizeTag(raw: String): String {
    val parts =
        raw
            .trim()
            .replace('_', '-')
            .split('-')
            .filter { it.isNotEmpty() }
    return parts
        .mapIndexed { idx, part ->
            when {
                idx == 0 -> part.lowercase()
                part.length == SCRIPT_SUBTAG_LENGTH ->
                    part.lowercase().replaceFirstChar { it.uppercaseChar() }
                part.length == REGION_SUBTAG_LENGTH -> part.uppercase()
                else -> part.lowercase()
            }
        }.joinToString("-")
}

/** Resolves the best matching language tag from [availableCodes] for [systemLocale]. */
fun resolveSystemLanguage(
    systemLocale: Locale,
    availableCodes: Set<String>,
): String {
    val tag = normalizeTag(systemLocale.toLanguageTag())
    val language = systemLocale.language.lowercase()
    val script = systemLocale.script
    return when {
        tag in availableCodes -> tag
        language == "sr" && script.equals("Latn", ignoreCase = true) && "sr-Latn" in availableCodes -> "sr-Latn"
        language in availableCodes -> language
        else -> I18n.SOURCE_LANGUAGE
    }
}

internal fun resolveConfiguredCode(
    choice: String,
    availableCodes: Set<String>,
    systemLocale: Locale,
): String {
    val base = choice.substringBefore('-')
    return when {
        choice == I18n.SYSTEM_LANGUAGE -> resolveSystemLanguage(systemLocale, availableCodes)
        choice in availableCodes -> choice
        base in availableCodes -> base
        else -> I18n.SOURCE_LANGUAGE
    }
}

private val BUILT_IN_ORDER = listOf("en", "ru", "sr", "sr-Latn")

internal fun builtInLanguageOrder(code: String): Int {
    val idx = BUILT_IN_ORDER.indexOf(code)
    return if (idx >= 0) idx else Int.MAX_VALUE
}
