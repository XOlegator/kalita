// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

class I18nAndExternalTest {
    @TempDir
    lateinit var tempDir: Path

    @AfterEach
    fun resetI18n() {
        I18n.updateExternalBundles(clearAll = true)
        I18n.setSystemLocaleProviderForTest { Locale.ENGLISH }
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @Test
    fun `resolves system language including Serbian script variants`() {
        val available = setOf("en", "ru", "sr", "sr-Latn")
        resolveSystemLanguage(Locale.forLanguageTag("ru-RU"), available) shouldBe "ru"
        resolveSystemLanguage(Locale.forLanguageTag("sr-RS"), available) shouldBe "sr"
        resolveSystemLanguage(Locale.forLanguageTag("sr-Latn-RS"), available) shouldBe "sr-Latn"
        resolveSystemLanguage(Locale.forLanguageTag("de-DE"), available) shouldBe "en"
    }

    @Test
    fun `translates, formats placeholders, and falls back to English for missing keys`() {
        I18n.registerSourceKey("test.greeting", "Hello, {name}!")
        I18n.registerSourceKey("test.missing", "Only in English")
        I18n.registerBuiltIn(
            code = "ru",
            nativeName = "Русский",
            englishName = "Russian",
            poContent =
                """
                msgid ""
                msgstr ""
                "Language: ru\n"
                "X-Language-Name: Русский\n"
                "Plural-Forms: nplurals=3; plural=(n%10==1 && n%100!=11 ? 0 : n%10>=2 && n%10<=4 && (n%100<10 || n%100>=20) ? 1 : 2);\n"

                msgctxt "test.greeting"
                msgid "Hello, {name}!"
                msgstr "Привет, {name}!"

                msgctxt "test.items"
                msgid "{count} item"
                msgid_plural "{count} items"
                msgstr[0] "{count} запись"
                msgstr[1] "{count} записи"
                msgstr[2] "{count} записей"
                """.trimIndent(),
        )

        I18n.setLanguage("ru")
        I18n.t("test.greeting", "Hello, {name}!", mapOf("name" to "Oleg")) shouldBe "Привет, Oleg!"
        I18n.t("test.missing", "Only in English") shouldBe "Only in English"
        I18n.tp("test.items", "{count} item", "{count} items", 1, mapOf("count" to 1)) shouldBe "1 запись"
        I18n.tp("test.items", "{count} item", "{count} items", 3, mapOf("count" to 3)) shouldBe "3 записи"
        I18n.tp("test.items", "{count} item", "{count} items", 5, mapOf("count" to 5)) shouldBe "5 записей"

        I18n.setLanguage("en")
        I18n.t("test.greeting", "Hello, {name}!", mapOf("name" to "Oleg")) shouldBe "Hello, Oleg!"
        I18n.tp("test.items", "{count} item", "{count} items", 3, mapOf("count" to 3)) shouldBe "3 items"
    }

    @Test
    fun `installs, loads, validates, and removes external single-file translations`() {
        val sourceDir = tempDir.resolve("src")
        val targetDir = tempDir.resolve("translations")
        Files.createDirectories(sourceDir)
        I18n.registerSourceKey("test.save", "Save")

        val frFile = sourceDir.resolve("french.po")
        Files.writeString(
            frFile,
            """
            msgid ""
            msgstr ""
            "Language: fr\n"
            "X-Language-Name: Français\n"

            msgctxt "test.save"
            msgid "Save"
            msgstr "Enregistrer"
            """.trimIndent(),
        )

        val installed =
            ExternalTranslations
                .installFile(frFile, targetDir)
                .shouldBeInstanceOf<InstallOutcome.Installed>()
        installed.option.code shouldBe "fr"
        installed.option.nativeName shouldBe "Français"
        installed.option.builtIn shouldBe false

        I18n.setLanguage("fr")
        I18n.t("test.save", "Save") shouldBe "Enregistrer"

        val noHeaderFile = sourceDir.resolve("de.po")
        Files.writeString(
            noHeaderFile,
            """
            msgctxt "test.save"
            msgid "Save"
            msgstr "Speichern"
            """.trimIndent(),
        )
        val needsCode =
            ExternalTranslations
                .installFile(noHeaderFile, targetDir)
                .shouldBeInstanceOf<InstallOutcome.NeedsLanguageCode>()
        needsCode.suggestedCode shouldBe "de"

        val deInstalled =
            ExternalTranslations
                .installFile(noHeaderFile, targetDir, overrideCode = "de", overrideName = "Deutsch")
                .shouldBeInstanceOf<InstallOutcome.Installed>()
        deInstalled.option.nativeName shouldBe "Deutsch"

        val brokenFile = targetDir.resolve("broken.po")
        Files.writeString(brokenFile, "not valid gettext")
        val warnings = ExternalTranslations.loadDirectory(targetDir)
        warnings shouldHaveSize 1

        ExternalTranslations.remove("fr", targetDir) shouldBe true
        I18n.availableLanguages().none { it.code == "fr" } shouldBe true
    }

    @Test
    fun `placeholder extraction preserves declared names`() {
        PlaceholderFormatter.extract("Move from {account} on {date} ({unknown})") shouldBe
            setOf("account", "date", "unknown")
        PlaceholderFormatter.format("Hi {name} {other}", mapOf("name" to "Ana")) shouldBe "Hi Ana {other}"
    }
}
