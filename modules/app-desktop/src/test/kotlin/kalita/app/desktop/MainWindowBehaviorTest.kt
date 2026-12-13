// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.qt.core.QSettings
import io.qt.widgets.QApplication
import kalita.i18n.I18n
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MainWindowBehaviorTest {
    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    @BeforeEach
    fun pinSourceLanguage() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun restoreLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    private inline fun withIsolatedQSettings(block: () -> Unit) {
        val prevOrg = QApplication.organizationName()
        val prevApp = QApplication.applicationName()
        QApplication.setOrganizationName("kalita-test")
        QApplication.setApplicationName("kalita-test-mainwindow-${System.nanoTime()}")
        QSettings().apply {
            clear()
            sync()
        }
        try {
            block()
        } finally {
            QSettings().apply {
                clear()
                sync()
            }
            QApplication.setOrganizationName(prevOrg)
            QApplication.setApplicationName(prevApp)
        }
    }

    @Test
    fun `recent menu shows full database paths so same-named files stay distinct`(
        @TempDir dir: Path,
    ) = withIsolatedQSettings {
        val settings = AppSettings(dir.resolve("config"))
        val first = dir.resolve("first/Data.mdb").toString()
        val second = dir.resolve("second/Data.mdb").toString()
        settings.addRecent(first)
        settings.addRecent(second)

        val window = MainWindow(AppController(settings), settings)
        try {
            window.recentMenu.isEnabled shouldBe true
            window.recentMenu.actions().mapNotNull { it?.text() } shouldContainExactly listOf(second, first)
        } finally {
            window.close()
        }
    }
}
