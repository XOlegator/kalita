// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.qt.widgets.QApplication
import kalita.i18n.I18n
import kalita.presentation.KalitaTranslations
import kalita.presentation.OnboardingStrings
import kalita.storage.mdb.NewDatabasePaths
import kalita.storage.mdb.NewDatabaseTemplate
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FirstLaunchAndCreateDatabaseTest {
    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    @BeforeEach
    fun setUp() {
        KalitaTranslations.ensureInitialized()
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun tearDown() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @Test
    fun `creating new database preserves previous database in recent list and switches safely`(
        @TempDir tempDir: Path,
    ) {
        val settings = AppSettings(tempDir.resolve("cfg"))
        val controller = AppController(settings, externalPluginsDirectory = null)
        val firstDir = tempDir.resolve("workspace").toFile().apply { mkdirs() }
        val firstDb = File(firstDir, "Data.mdb")

        val firstRes = controller.createDatabase(firstDb, NewDatabaseTemplate.CLEAN, "en")
        firstRes.shouldBeInstanceOf<OpenResult.Success>()
        (controller.state.value as AppState.Ready).dataset.accounts shouldHaveSize 0

        val secondDb = NewDatabasePaths.resolveSafeTargetInDirectory(firstDir)
        secondDb.parentFile shouldBe File(firstDir, secondDb.parentFile.name)
        secondDb.absolutePath shouldBe File(secondDb.parentFile, "Data.mdb").absolutePath

        val secondRes = controller.createDatabase(secondDb, NewDatabaseTemplate.RECOMMENDED, "ru")
        secondRes.shouldBeInstanceOf<OpenResult.Success>()
        val secondDataset = (controller.state.value as AppState.Ready).dataset
        secondDataset.accounts.map { it.name } shouldContain "Наличные"
        settings.recentDatabases shouldContain firstDb.absolutePath
        settings.recentDatabases shouldContain secondDb.absolutePath

        val reopen = controller.openDatabase(firstDb)
        reopen.shouldBeInstanceOf<OpenResult.Success>()
        (controller.state.value as AppState.Ready).dataset.accounts shouldHaveSize 0
        controller.closeDatabase()
    }

    @Test
    fun `first launch dialog relocalizes live and create dialog resolves safe target path`(
        @TempDir tempDir: Path,
    ) {
        val settings = AppSettings(tempDir.resolve("qt-cfg"))
        val existingDir = tempDir.resolve("existing").toFile().apply { mkdirs() }
        File(existingDir, "Data.mdb").writeText("existing")

        val welcome = FirstLaunchDialog(null, settings, nextcloudAvailable = true)
        welcome.windowTitle() shouldBe OnboardingStrings.WELCOME_TITLE
        val ruIdx =
            (0 until welcome.languageCombo.count()).first {
                welcome.languageCombo.itemData(it) == "ru"
            }
        welcome.languageCombo.setCurrentIndex(ruIdx)
        I18n.activeLanguageCode shouldBe "ru"
        welcome.windowTitle() shouldBe OnboardingStrings.WELCOME_TITLE

        val createDialog = CreateDatabaseDialog(null, settings, remotePath = null, showBackButton = true)
        createDialog.folderEdit.setText(existingDir.absolutePath)
        val resolved = createDialog.resolvedTargetFile()
        resolved.name shouldBe "Data.mdb"
        resolved.parentFile.parentFile shouldBe existingDir

        welcome.close()
        createDialog.close()
    }

    @Test
    fun `main window File menu exposes New database and Create database in Nextcloud`(
        @TempDir tempDir: Path,
    ) {
        val settings = AppSettings(tempDir.resolve("menu-cfg"))
        val controller = AppController(settings, externalPluginsDirectory = null)
        val window = MainWindow(controller, settings)
        val fileMenu =
            window
                .menuBar()
                ?.actions()
                ?.firstOrNull()
                ?.menu()
        val labels = fileMenu?.actions()?.mapNotNull { it?.text() }.orEmpty()
        labels shouldContain OnboardingStrings.MENU_NEW_DATABASE
        labels shouldContain OnboardingStrings.MENU_CREATE_IN_NEXTCLOUD
        window.close()
    }
}
