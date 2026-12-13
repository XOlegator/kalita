// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import kalita.i18n.I18n
import kalita.presentation.Strings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class AndroidLanguageStoreTest {
    @BeforeEach
    fun forceEnglish() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun resetLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @Test
    fun `language store defaults to system and persists chosen built-in language`(
        @TempDir tempDir: Path,
    ) {
        val dir = tempDir.toFile()
        val store = AndroidLanguageStore(dir)
        store.readChoice() shouldBe I18n.SYSTEM_LANGUAGE

        store.writeChoice("sr-Latn")
        AndroidLanguageStore(dir).readChoice() shouldBe "sr-Latn"

        File(dir, "language.txt").writeText("   ")
        store.readChoice() shouldBe I18n.SYSTEM_LANGUAGE
    }

    @Test
    fun `initAndroidLocalization and setLanguageChoice switch active built-in languages`(
        @TempDir tempDir: Path,
    ) {
        val dir = tempDir.toFile()
        AndroidLanguageStore(dir).writeChoice("en")
        initAndroidLocalization(dir)

        I18n.availableLanguages().filter { it.builtIn }.map { it.code }.shouldContainAll(
            "en",
            "ru",
            "sr",
            "sr-Latn",
        )
        I18n.activeLanguageCode shouldBe "en"
        Strings.JOURNAL_TITLE shouldBe "Operations journal"

        val controller = AndroidAppController(dir)
        controller.setLanguageChoice("sr")
        I18n.activeLanguageCode shouldBe "sr"
        Strings.JOURNAL_TITLE shouldBe "Дневник операција"
        AndroidLanguageStore(dir).readChoice() shouldBe "sr"

        controller.setLanguageChoice("ru")
        Strings.JOURNAL_TITLE shouldBe "Журнал операций"
    }
}
