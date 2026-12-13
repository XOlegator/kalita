// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.qt.core.QSettings
import io.qt.widgets.QApplication
import kalita.i18n.ExternalTranslations
import kalita.i18n.I18n
import kalita.presentation.LanguageStrings
import kalita.presentation.Strings
import kalita.storage.mdb.createDemoFixture
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LanguageDialogTest {
    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    @BeforeEach
    fun resetEnglish() {
        val settings = AppSettings(Files.createTempDirectory("kalita-lang-setup"))
        initializeDesktopLocalization(settings)
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun cleanup(
        @TempDir emptyDir: Path,
    ) {
        ExternalTranslations.loadDirectory(emptyDir)
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @Test
    fun `lists system and built-in languages and switching updates settings and I18n`(
        @TempDir tempDir: Path,
    ) {
        val settings = AppSettings(tempDir.resolve("config"))
        val dialog = LanguageDialog(null, settings)
        val codes = (0 until dialog.table.rowCount()).map { dialog.table.item(it, 1)?.text() }
        codes.shouldContainAll("auto", "en", "ru", "sr", "sr-Latn")

        val srRow = (0 until dialog.table.rowCount()).first { dialog.table.item(it, 1)?.text() == "sr" }
        dialog.table.selectRow(srRow)
        dialog.removeButton.isEnabled.shouldBeFalse()
        dialog.applySelectedAndAccept()

        settings.language shouldBe "sr"
        I18n.activeLanguageCode shouldBe "sr"
        Strings.JOURNAL_TITLE shouldBe "Дневник операција"
    }

    @Test
    fun `installs external po file prompts on missing header rejects broken files and removes cleanly`(
        @TempDir tempDir: Path,
    ) {
        val settings = AppSettings(tempDir.resolve("config"))
        val dialog = LanguageDialog(null, settings)

        val validPo = tempDir.resolve("french.po")
        Files.writeString(
            validPo,
            """
            msgid ""
            msgstr ""
            "Language: fr\n"
            "X-Language-Name: Français\n"
            "Content-Type: text/plain; charset=UTF-8\n"
            "Plural-Forms: nplurals=2; plural=(n > 1);\n"

            msgctxt "journal.title"
            msgid "Operations journal"
            msgstr "Journal des opérations"
            """.trimIndent(),
        )

        val switched = dialog.installFromPath(validPo, askSwitch = { true })
        switched.shouldBeTrue()
        settings.language shouldBe "fr"
        I18n.activeLanguageCode shouldBe "fr"
        Strings.JOURNAL_TITLE shouldBe "Journal des opérations"

        val dialogAfter = LanguageDialog(null, settings)
        dialogAfter.selectedRowCode() shouldBe "fr"
        dialogAfter.removeButton.isEnabled.shouldBeTrue()

        val headerlessPo = tempDir.resolve("de.po")
        Files.writeString(
            headerlessPo,
            """
            msgctxt "journal.title"
            msgid "Operations journal"
            msgstr "Vorgangsjournal"
            """.trimIndent(),
        )
        dialogAfter
            .installFromPath(
                headerlessPo,
                codePrompt = { suggested, _ -> suggested to "Deutsch" },
                askSwitch = { false },
            ).shouldBeFalse()
        I18n.availableLanguages().any { it.code == "de" }.shouldBeTrue()

        dialogAfter.table.selectRow(
            (0 until dialogAfter.table.rowCount()).first {
                dialogAfter.table.item(it, 1)?.text() ==
                    "fr"
            },
        )
        dialogAfter.removeSelected(confirm = { true }).shouldBeTrue()
        Files.exists(settings.translationsDir.resolve("fr.po")).shouldBeFalse()
        settings.language shouldBe I18n.SYSTEM_LANGUAGE

        val brokenPo = tempDir.resolve("broken.po")
        Files.writeString(brokenPo, "not valid po text")
        val err = ExternalTranslations.installFile(brokenPo, settings.translationsDir)
        err.shouldBeInstanceOf<kalita.i18n.InstallOutcome.Invalid>()
    }

    @Test
    fun `exports pot template with source entries`(
        @TempDir tempDir: Path,
    ) {
        val dialog = LanguageDialog(null, AppSettings(tempDir.resolve("config")))
        val potPath = tempDir.resolve("out.pot")
        dialog.exportPotTo(potPath)
        val potText = Files.readString(potPath)
        potText shouldContain "msgctxt \"language.menu\""
        potText shouldContain "msgid \"Language…\""
    }

    @Test
    fun `relocalizeWindow rebuilds MainWindow in new language without closing active database`(
        @TempDir tempDir: Path,
    ) {
        val prevOrg = QApplication.organizationName()
        val prevApp = QApplication.applicationName()
        QApplication.setOrganizationName("kalita-test")
        QApplication.setApplicationName("kalita-test-relocalize-${System.nanoTime()}")
        QSettings().clear()
        val file = createDemoFixture(tempDir.resolve("Data.mdb").toFile(), operationCount = 3)
        val settings = AppSettings(tempDir.resolve("config"))
        val controller = AppController(settings)
        controller.openDatabase(file)
        try {
            val window = MainWindow(controller, settings)
            window.show()
            QApplication.processEvents()

            val menuActions =
                window
                    .menuBar()
                    ?.actions()
                    ?.filterNotNull()
                    .orEmpty()
            menuActions.any {
                it
                    .menu()
                    ?.actions()
                    ?.filterNotNull()
                    ?.any { act -> act.text() == LanguageStrings.MENU_LANGUAGE } ==
                    true
            } shouldBe true

            settings.language = "sr-Latn"
            I18n.setLanguage("sr-Latn")
            window.relocalizeWindow()
            QApplication.processEvents()

            controller.state.value.shouldBeInstanceOf<AppState.Ready>()
            val newWindow =
                checkNotNull(
                    QApplication.topLevelWidgets().filterIsInstance<MainWindow>().firstOrNull { !it.isHidden },
                )
            newWindow
                .menuBar()
                ?.actions()
                ?.firstOrNull()
                ?.text() shouldBe "&Datoteka"
            newWindow.close()
            QApplication.processEvents()
        } finally {
            controller.closeDatabase()
            QSettings().clear()
            QApplication.setOrganizationName(prevOrg)
            QApplication.setApplicationName(prevApp)
        }
    }
}
