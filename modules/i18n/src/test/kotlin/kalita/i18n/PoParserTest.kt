// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PoParserTest {
    @Test
    fun `parses headers, context, multiline strings, escapes, and plurals`() {
        val raw =
            "\uFEFF" +
                """
                # Comment
                msgid ""
                msgstr ""
                "Language: ru\n"
                "X-Language-Name: Русский\n"
                "Plural-Forms: nplurals=3; plural=(n%10==1 && n%100!=11 ? 0 : n%10>=2 && n%10<=4 && (n%100<10 || n%100>=20) ? 1 : 2);\n"

                #. Button label
                msgctxt "common.save"
                msgid "Save"
                msgstr "Сохранить"

                msgctxt "common.multiline"
                msgid ""
                "Line 1\n"
                "Line \"2\""
                msgstr ""
                "Строка 1\n"
                "Строка \"2\""

                msgctxt "duplicates.found"
                msgid "{count} similar entry found."
                msgid_plural "{count} similar entries found."
                msgstr[0] "Найдена {count} похожая запись."
                msgstr[1] "Найдено {count} похожих записи."
                msgstr[2] "Найдено {count} похожих записей."
                """.trimIndent()

        val catalog = PoParser.parse(raw)
        catalog.languageCode shouldBe "ru"
        catalog.languageName shouldBe "Русский"
        catalog.entries shouldHaveSize 3

        val save = catalog.find("common.save", "Save")!!
        save.translations[0] shouldBe "Сохранить"
        save.comments shouldBe listOf("Button label")

        val multi = catalog.find("common.multiline", """Line 1${'\n'}Line "2"""")!!
        multi.translations[0] shouldBe """Строка 1${'\n'}Строка "2""""

        val plural = catalog.find("duplicates.found", "{count} similar entry found.")!!
        plural.pluralId shouldBe "{count} similar entries found."
        plural.translations[1] shouldBe "Найдено {count} похожих записи."
    }

    @Test
    fun `falls back to matching id when context differs`() {
        val raw =
            """
            msgid "Save"
            msgstr "Сачувај"
            """.trimIndent()
        val catalog = PoParser.parse(raw)
        catalog.find("dialog.save", "Save")?.translations?.get(0) shouldBe "Сачувај"
    }

    @Test
    fun `rejects invalid syntax with line number`() {
        val bad =
            """
            msgid "Hello"
            unknown "Oops"
            """.trimIndent()
        val ex = shouldThrow<PoParseException> { PoParser.parse(bad) }
        ex.line shouldBe 2
    }

    @Test
    fun `writer formats valid pot template round-tripped by parser`() {
        val pot =
            PoWriter.formatPot(
                listOf(
                    PotTemplateEntry("menu.file", "&Open…", comment = "Open database"),
                    PotTemplateEntry("ops.delete", "Delete 1 operation?", "Delete {count} operations?"),
                ),
                projectVersion = "0.26.0",
            )
        val parsed = PoParser.parse(pot)
        parsed.entries shouldHaveSize 2
        parsed.find("menu.file", "&Open…")?.comments shouldBe listOf("Open database")
        parsed.find("ops.delete", "Delete 1 operation?")?.pluralId shouldBe "Delete {count} operations?"
    }
}
