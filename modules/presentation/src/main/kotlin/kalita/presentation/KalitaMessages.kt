// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.i18n.I18n
import kalita.i18n.PoWriter
import kalita.i18n.PotTemplateEntry
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty

/** Parameterized singular message entry registered in the shared translation catalog. */
class MsgTemplate internal constructor(
    val context: String,
    val english: String,
) {
    operator fun getValue(
        thisRef: Any?,
        property: KProperty<*>,
    ): MsgTemplate = this

    fun format(vararg args: Pair<String, Any?>): String = I18n.t(context, english, args.toMap())
}

/** Parameterized pluralizable message entry registered in the shared translation catalog. */
class MsgPluralTemplate internal constructor(
    val context: String,
    val singular: String,
    val plural: String,
) {
    operator fun getValue(
        thisRef: Any?,
        property: KProperty<*>,
    ): MsgPluralTemplate = this

    fun format(
        count: Int,
        vararg args: Pair<String, Any?>,
    ): String = I18n.tp(context, singular, plural, count, args.toMap())
}

/** Collects every declared UI message for `.pot` export and translation completeness checks. */
object MsgRegistry {
    private val entries = CopyOnWriteArrayList<PotTemplateEntry>()

    internal fun str(
        context: String,
        english: String,
        comment: String? = null,
    ): ReadOnlyProperty<Any?, String> {
        register(PotTemplateEntry(context, english, comment = comment))
        return ReadOnlyProperty { _, _ ->
            KalitaTranslations.ensureBuiltInsLoaded()
            I18n.t(context, english)
        }
    }

    internal fun tpl(
        context: String,
        english: String,
        comment: String? = null,
    ): MsgTemplate {
        register(PotTemplateEntry(context, english, comment = comment))
        return MsgTemplate(context, english)
    }

    internal fun tplPlural(
        context: String,
        singular: String,
        plural: String,
        comment: String? = null,
    ): MsgPluralTemplate {
        register(PotTemplateEntry(context, singular, pluralId = plural, comment = comment))
        return MsgPluralTemplate(context, singular, plural)
    }

    private fun register(entry: PotTemplateEntry) {
        entries += entry
        I18n.registerSourceKey(entry.context, entry.id)
    }

    internal fun snapshotEntries(): List<PotTemplateEntry> = entries.distinctBy { it.context to it.id }
}

/** Bootstraps built-in translation bundles (`en`, `ru`, `sr`, `sr-Latn`) and exports `.pot` templates. */
object KalitaTranslations {
    private val builtInsLoaded = AtomicBoolean(false)

    private val builtInSpecs =
        listOf(
            Triple("ru", "Русский", "Russian"),
            Triple("sr", "Српски (ћирилица)", "Serbian (Cyrillic)"),
            Triple("sr-Latn", "Srpski (latinica)", "Serbian (Latin)"),
        )

    /** Loads built-in `.po` resources into [I18n] once (safe to call from any thread). */
    fun ensureBuiltInsLoaded() {
        if (!builtInsLoaded.compareAndSet(false, true)) return
        for ((code, nativeName, englishName) in builtInSpecs) {
            val stream = KalitaTranslations::class.java.getResourceAsStream("/i18n/$code.po")
            if (stream != null) {
                val content = stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                I18n.registerBuiltIn(code, nativeName, englishName, content)
            }
        }
    }

    /** Ensures built-in catalogs and all declared message groups are registered in [I18n]. */
    fun ensureInitialized() {
        ensureBuiltInsLoaded()
        touchAllCatalogs()
        for (entry in ExternalCatalogEntries.entries) {
            I18n.registerSourceKey(entry.context, entry.id)
        }
    }

    /** Returns every registered template entry across all UI shells and built-in plugins. */
    fun allTemplateEntries(): List<PotTemplateEntry> {
        ensureInitialized()
        return (MsgRegistry.snapshotEntries() + ExternalCatalogEntries.entries).distinctBy { it.context to it.id }
    }

    /** Formats an up-to-date GNU Gettext `.pot` template containing every registered message. */
    fun exportPot(projectVersion: String = "1.0"): String = PoWriter.formatPot(allTemplateEntries(), projectVersion)

    private fun touchAllCatalogs() {
        Strings.JOURNAL_TITLE
        AppStrings.ABOUT_TITLE
        HistoryStrings.HIST_ADD_OP
        AgentHistoryStrings.RECEIPT_ITEM_FALLBACK
        DesktopStrings.DELETED_BADGE
        ImportUiStrings.importerNotActive("")
        InboxUiStrings.INBOX_APPROVE
        StatementUiStrings.STATEMENT_PENDING_MENU
        LanguageStrings.MENU_LANGUAGE
        AndroidUiStrings.OPEN_DATABASE_BUTTON
        AndroidScreenStrings.DICTIONARIES_TITLE
        AndroidWorkflowStrings.CHECKING_PROGRESS
        AndroidStatementStrings.STATEMENT_DONE
        PluginMessages.BACKUP_NAME
        ImportStrings.rulesRemembered(0)
        RateStrings.currencyCodeSuggested("")
        ReceiptStrings.receiptUnavailableItem(0L)
        DuplicateStrings.duplicatesProgress(1, 1)
        touchObjects(
            DuplicateTexts,
            ReceiptDuplicateTexts,
            OnboardingStrings,
            CompanionStrings,
            CompanionFormatStrings,
            CompanionCleanupStrings,
            CompanionDesktopStrings,
            CompanionGuideStrings,
        )
    }

    private fun touchObjects(vararg objects: Any) {
        check(objects.isNotEmpty())
    }
}
