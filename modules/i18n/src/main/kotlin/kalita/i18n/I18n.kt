// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** One available UI language in the selector (built-in or user-installed `.po`). */
data class LanguageOption(
    val code: String,
    val nativeName: String,
    val englishName: String,
    val builtIn: Boolean,
    val translatedCount: Int,
    val totalCount: Int,
    val filePath: String? = null,
    val overridesBuiltIn: Boolean = false,
) {
    val completenessPercent: Int
        get() =
            if (totalCount <= 0) {
                HUNDRED_PERCENT
            } else {
                ((translatedCount * HUNDRED_PERCENT) / totalCount).coerceIn(0, HUNDRED_PERCENT)
            }

    private companion object {
        const val HUNDRED_PERCENT = 100
    }
}

/** Reactive translation state observed by UI shells (Compose and desktop listeners). */
data class TranslationSnapshot(
    val configuredChoice: String,
    val activeLanguage: String,
    val locale: Locale,
    val revision: Long,
)

/** Warning produced when an external `.po` file in the user translations folder fails to load. */
data class ExternalLoadWarning(
    val filePath: Path,
    val reason: String,
)

/**
 * Global runtime localization engine shared across `presentation`, `plugin-api`, `app-desktop`,
 * `app-android`, and `app-cli`.
 *
 * English (`en`) is always the source language and fallback when a key is missing or untranslated.
 */
object I18n {
    const val SYSTEM_LANGUAGE = "system"
    const val SOURCE_LANGUAGE = "en"

    private val revisionCounter = AtomicLong(0L)
    private val builtInBundles = ConcurrentHashMap<String, TranslationBundle>()
    private val externalBundles = ConcurrentHashMap<String, TranslationBundle>()
    private val baseMessages = ConcurrentHashMap<Pair<String, String>, String>()

    @Volatile
    private var defaultLocaleProvider: () -> Locale = { Locale.getDefault() }

    private val englishBundle =
        TranslationBundle(
            code = SOURCE_LANGUAGE,
            nativeName = "English",
            englishName = "English",
            catalog = PoCatalog.EMPTY,
            pluralSpec = PluralForms.defaultForLanguage(SOURCE_LANGUAGE),
            builtIn = true,
        )

    private val _state =
        MutableStateFlow(
            TranslationSnapshot(
                configuredChoice = SYSTEM_LANGUAGE,
                activeLanguage = SOURCE_LANGUAGE,
                locale = Locale.ENGLISH,
                revision = 0L,
            ),
        )
    val state: StateFlow<TranslationSnapshot> = _state.asStateFlow()

    val currentLocale: Locale get() = _state.value.locale
    val activeLanguageCode: String get() = _state.value.activeLanguage
    val configuredChoice: String get() = _state.value.configuredChoice

    init {
        builtInBundles[SOURCE_LANGUAGE] = englishBundle
    }

    /** Registers a source message key so translation coverage can be computed for `.po` files. */
    fun registerSourceKey(
        context: String,
        english: String,
    ) {
        baseMessages[context to english] = english
    }

    /** Registers a built-in language bundle from a UTF-8 `.po` string. */
    fun registerBuiltIn(
        code: String,
        nativeName: String,
        englishName: String,
        poContent: String,
    ) {
        val catalog = PoParser.parse(poContent)
        val normalized = normalizeTag(code)
        builtInBundles[normalized] =
            TranslationBundle(
                code = normalized,
                nativeName = catalog.languageName ?: nativeName,
                englishName = englishName,
                catalog = catalog,
                pluralSpec = PluralForms.parseHeader(catalog.pluralFormsHeader, normalized),
                builtIn = true,
            )
        setLanguage(_state.value.configuredChoice)
    }

    internal fun updateExternalBundles(
        add: TranslationBundle? = null,
        removeCode: String? = null,
        clearAll: Boolean = false,
    ) {
        if (clearAll) externalBundles.clear()
        removeCode?.let { externalBundles.remove(normalizeTag(it)) }
        add?.let { externalBundles[it.code] = it }
        setLanguage(_state.value.configuredChoice)
    }

    /** Selects `"system"` or a BCP-47 language code and updates [state]. */
    fun setLanguage(choice: String) {
        val normalizedChoice =
            if (choice.equals(SYSTEM_LANGUAGE, ignoreCase = true)) SYSTEM_LANGUAGE else normalizeTag(choice)
        val available = builtInBundles.keys + externalBundles.keys
        val resolved = resolveConfiguredCode(normalizedChoice, available, defaultLocaleProvider())
        _state.value =
            TranslationSnapshot(
                configuredChoice = normalizedChoice,
                activeLanguage = resolved,
                locale = Locale.forLanguageTag(resolved),
                revision = revisionCounter.incrementAndGet(),
            )
    }

    /** Translates a singular message identified by ([context], [english]) with optional [args]. */
    fun t(
        context: String,
        english: String,
        args: Map<String, Any?> = emptyMap(),
    ): String {
        baseMessages.putIfAbsent(context to english, english)
        return activeBundle().translate(context, english, args)
    }

    /** Translates a pluralizable message identified by ([context], [singular], [plural]). */
    fun tp(
        context: String,
        singular: String,
        plural: String,
        count: Int,
        args: Map<String, Any?> = emptyMap(),
    ): String {
        baseMessages.putIfAbsent(context to singular, singular)
        return activeBundle().translatePlural(context, singular, plural, count, args)
    }

    /** Lists all available built-in and externally installed languages sorted consistently. */
    fun availableLanguages(): List<LanguageOption> {
        val keys = baseMessages.keys.toSet()
        val total = keys.size
        return (builtInBundles.keys + externalBundles.keys)
            .distinct()
            .map { code -> toOption(code, keys, total) }
            .sortedWith(
                compareBy<LanguageOption> { !it.builtIn }
                    .thenBy { builtInLanguageOrder(it.code) }
                    .thenBy { it.code },
            )
    }

    /** The resolved language code when `"system"` mode is active for the current OS locale. */
    val resolvedSystemLanguageCode: String
        get() =
            resolveConfiguredCode(
                SYSTEM_LANGUAGE,
                builtInBundles.keys + externalBundles.keys,
                defaultLocaleProvider(),
            )

    internal fun baseMessageKeys(): Set<Pair<String, String>> = baseMessages.keys.toSet()

    internal fun setSystemLocaleProviderForTest(provider: () -> Locale) {
        defaultLocaleProvider = provider
        setLanguage(_state.value.configuredChoice)
    }

    private fun toOption(
        code: String,
        keys: Set<Pair<String, String>>,
        total: Int,
    ): LanguageOption {
        val ext = externalBundles[code]
        val builtIn = builtInBundles[code]
        val active = ext ?: builtIn ?: englishBundle
        val translated = if (code == SOURCE_LANGUAGE && ext == null) total else active.countTranslated(keys)
        return LanguageOption(
            code = active.code,
            nativeName = active.nativeName,
            englishName = active.englishName,
            builtIn = builtIn != null && ext == null,
            translatedCount = translated,
            totalCount = total,
            filePath = ext?.filePath,
            overridesBuiltIn = builtIn != null && ext != null,
        )
    }

    private fun activeBundle(): TranslationBundle {
        val code = _state.value.activeLanguage
        return externalBundles[code] ?: builtInBundles[code] ?: englishBundle
    }
}
