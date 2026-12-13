// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotBeBlank
import kalita.i18n.PluralForms
import kalita.i18n.PoCatalog
import kalita.i18n.PoEntry
import kalita.i18n.PoParser
import kalita.i18n.PotTemplateEntry
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Automated CI gate for localization completeness and structural integrity:
 * - `kalita.pot` stays synchronized with `KalitaTranslations.exportPot("1.0")`,
 * - every built-in `.po` catalog translates 100% of `.pot` entries (all plural forms included),
 * - placeholders (`{name}`), Qt file filters (`;;`), and menu mnemonics (`&`) match the source.
 */
class I18nVerificationTest {
    private val placeholderRegex = Regex("""\{([A-Za-z0-9_]+)\}""")
    private val mnemonicRegex = Regex("""&[^\s&]""")

    @Test
    fun `committed kalita pot matches KalitaTranslations exportPot output`() {
        val potText = readResourceText("/i18n/kalita.pot")
        val generated = KalitaTranslations.exportPot("1.0")
        potText shouldBe generated

        val diskPot = locateModuleResource("kalita.pot")
        if (diskPot != null) {
            Files.readString(diskPot, StandardCharsets.UTF_8) shouldBe generated
        }
    }

    @Test
    fun `built-in translations cover 100 percent of template entries cleanly`() {
        val entries = KalitaTranslations.allTemplateEntries()
        val expectedLanguages =
            listOf(
                "ru" to 3,
                "sr" to 3,
                "sr-Latn" to 3,
            )
        for ((code, expectedPlurals) in expectedLanguages) {
            val catalog = PoParser.parse(readResourceText("/i18n/$code.po"))
            verifyCatalog(code, expectedPlurals, catalog, entries)
        }
    }

    private fun verifyCatalog(
        code: String,
        expectedPlurals: Int,
        catalog: PoCatalog,
        entries: List<PotTemplateEntry>,
    ) {
        catalog.languageCode shouldBe code
        catalog.languageName.orEmpty().shouldNotBeBlank()
        val pluralSpec = PluralForms.parseHeader(catalog.pluralFormsHeader, code)
        pluralSpec.nplurals shouldBe expectedPlurals

        for (source in entries) {
            val translated = catalog.find(source.context, source.id)
            translated shouldNotBe null
            verifyEntry(code, expectedPlurals, source, translated!!)
        }
    }

    private fun verifyEntry(
        code: String,
        expectedPlurals: Int,
        source: PotTemplateEntry,
        translated: PoEntry,
    ) {
        translated.id shouldBe source.id
        val sourcePlaceholders = placeholders(source.id) + source.pluralId?.let(::placeholders).orEmpty()
        val forms: List<String> =
            if (source.pluralId != null) {
                translated.pluralId shouldBe source.pluralId
                (0 until expectedPlurals).map { idx ->
                    val text = translated.translations[idx].orEmpty()
                    check(text.isNotBlank()) { "[$code] ${source.context}[$idx] is blank" }
                    text
                }
            } else {
                val text = translated.translations[0].orEmpty()
                check(text.isNotBlank()) { "[$code] ${source.context} is blank" }
                listOf(text)
            }

        for (form in forms) {
            val actualPlaceholders = placeholders(form)
            check(actualPlaceholders == sourcePlaceholders) {
                "[$code] ${source.context}: placeholder mismatch $actualPlaceholders != $sourcePlaceholders"
            }
        }
        if (mnemonicRegex.containsMatchIn(source.id)) {
            check(mnemonicRegex.containsMatchIn(forms.first())) {
                "[$code] ${source.context}: missing '&' menu mnemonic in '${forms.first()}'"
            }
        }
        if (";;" in source.id) {
            forms.first().split(";;") shouldHaveSize source.id.split(";;").size
        }
    }

    private fun placeholders(text: String): Set<String> =
        placeholderRegex.findAll(text).map { it.groupValues[1] }.toSet()

    private fun readResourceText(resourcePath: String): String =
        checkNotNull(javaClass.getResourceAsStream(resourcePath)) { "Missing resource $resourcePath" }
            .bufferedReader(StandardCharsets.UTF_8)
            .use { it.readText() }

    private fun locateModuleResource(fileName: String): Path? =
        listOf(
            Path.of("src/main/resources/i18n/$fileName"),
            Path.of("modules/presentation/src/main/resources/i18n/$fileName"),
        ).firstOrNull { Files.isRegularFile(it) }
}
