// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.qt.core.QSettings
import io.qt.core.Qt
import io.qt.widgets.QApplication
import kalita.core.DateAnchor
import kalita.core.DateBound
import kalita.core.DateCondition
import kalita.core.DateInterval
import kalita.core.JournalFilter
import kalita.core.JournalFilterJson
import kalita.core.TextCondition
import kalita.core.TextField
import kalita.presentation.AppStrings
import kalita.storage.mdb.createDemoFixture
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.LocalDate

/**
 * Offscreen Qt UI tests for the redesigned date filter ([DateFieldEditor]),
 * saved-filter dialog ([LoadFilterDialog]), quick-filter dock ([QuickFilterPanel]),
 * and journal quick-filter icon strip ([QuickFilterBar]).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FilterDateAndQuickFilterTest {
    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    private inline fun withIsolatedQSettings(block: () -> Unit) {
        val prevOrg = QApplication.organizationName()
        val prevApp = QApplication.applicationName()
        QApplication.setOrganizationName("kalita-test")
        QApplication.setApplicationName("kalita-test-filter-${System.nanoTime()}")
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
    fun `DateFieldEditor defaults to current month and disables input when current is checked`() {
        val editor = DateFieldEditor()
        editor.monthRadio.isChecked().shouldBeTrue()
        editor.monthCurrentCheck.isChecked().shouldBeTrue()
        editor.monthEdit.isEnabled().shouldBeFalse()
        editor.buildCondition() shouldBe DateCondition(listOf(DateInterval.CURRENT_MONTH))
    }

    @Test
    fun `DateFieldEditor quarter and month steppers navigate fixed periods`() {
        val editor = DateFieldEditor()
        editor.quarterRadio.setChecked(true)
        editor.quarterCurrentCheck.setChecked(false)
        val initialQ = editor.buildCondition() as DateCondition
        val initialFrom = (initialQ.intervals.single().from as DateBound.Fixed).date
        editor.quarterUpBtn.click()
        val nextQ = editor.buildCondition() as DateCondition
        val nextFrom = (nextQ.intervals.single().from as DateBound.Fixed).date
        nextFrom shouldBe initialFrom.plusMonths(MONTHS_PER_QUARTER.toLong())

        editor.monthRadio.setChecked(true)
        editor.monthCurrentCheck.setChecked(false)
        val initialM = editor.buildCondition() as DateCondition
        val mFrom = (initialM.intervals.single().from as DateBound.Fixed).date
        editor.monthDownBtn.click()
        val prevM = editor.buildCondition() as DateCondition
        val prevFrom = (prevM.intervals.single().from as DateBound.Fixed).date
        prevFrom shouldBe mFrom.minusMonths(1)
    }

    @Test
    fun `DateFieldEditor interval mode supports С and По relative presets`() {
        val editor = DateFieldEditor()
        editor.intervalRadio.setChecked(true)
        // 1 = Начало года, 2 = Начало квартала
        editor.fromControl.presetCombo.setCurrentIndex(1)
        editor.toControl.presetCombo.setCurrentIndex(2)
        val expectedInterval =
            DateInterval(
                DateBound.Relative(DateAnchor.YearStart),
                DateBound.Relative(DateAnchor.QuarterStart),
            )
        editor.buildCondition() shouldBe DateCondition(listOf(expectedInterval))
    }

    @Test
    fun `DateFieldEditor multi-interval mode transfers periods in and out`() {
        val editor = DateFieldEditor()
        editor.multiModeCheck.setChecked(true)
        editor.multiPanel.isHidden.shouldBeFalse()

        editor.dayRadio.setChecked(true)
        editor.dayCurrentCheck.setChecked(false)
        editor.dayEdit.setDate(toQDate(LocalDate.of(2026, 3, 15)))
        editor.multiPanel.addBtn.click()

        editor.intervalRadio.setChecked(true)
        editor.fromControl.presetCombo.setCurrentIndex(1)
        editor.toControl.presetCombo.setCurrentIndex(0)
        editor.multiPanel.addBtn.click()

        val condition = editor.buildCondition() as DateCondition
        condition.intervals shouldHaveSize 2

        editor.multiPanel.list.setCurrentRow(0)
        editor.multiPanel.removeBtn.click()
        val remaining = editor.buildCondition() as DateCondition
        remaining.intervals shouldHaveSize 1
        remaining.intervals.single() shouldBe
            DateInterval(DateBound.Relative(DateAnchor.YearStart), DateBound.Relative(DateAnchor.Today))
    }

    @Test
    fun `LoadFilterDialog toggles favorite and quickFilter flags and deletes entries`(
        @TempDir tempDir: Path,
    ) {
        val settings = AppSettings(tempDir)
        val json = JournalFilterJson.encodeToString(JournalFilter(listOf(TextCondition(TextField.Comment, "кофе"))))
        settings.addOrReplaceSavedFilter(SavedFilter("Кофе", json))
        val dialog = LoadFilterDialog(null, settings)

        dialog.listWidget.count() shouldBe 1
        dialog.favoriteButton.click()
        dialog.quickButton.click()

        val updated = settings.savedFilters.single()
        updated.favorite.shouldBeTrue()
        updated.quickFilter.shouldBeTrue()
        updated.showInJournal.shouldBeTrue()
        dialog.listWidget.item(0)?.text() shouldBe "★ ⚡ Кофе"

        dialog.deleteButton.click()
        dialog.listWidget.count() shouldBe 0
        settings.savedFilters shouldHaveSize 0
    }

    @Test
    fun `JournalGrid icon strip toggles quick filters even when docks are hidden`(
        @TempDir tempDir: Path,
    ) = withIsolatedQSettings {
        val file = createDemoFixture(tempDir.resolve("Data.mdb").toFile(), operationCount = 3)
        val settings = AppSettings(tempDir.resolve("config"))
        val taxiCondition = TextCondition(TextField.Comment, "такси")
        val json = JournalFilterJson.encodeToString(JournalFilter(listOf(taxiCondition)))
        settings.addOrReplaceSavedFilter(SavedFilter("Такси", json, quickFilter = true))

        val controller = AppController(settings)
        controller.openDatabase(file)
        controller.applyFilter(JournalFilter.NONE)
        try {
            val window = MainWindow(controller, settings)
            window.quickFilterPanel.listWidget.count() shouldBe 1
            window.journalGrid.quickFilterBar.buttonsByName.keys shouldContainExactly listOf("Такси")

            window.dockWidgets.values.forEach { it.setVisible(false) }
            window.journalGrid.quickFilterBar.buttonsByName
                .getValue("Такси")
                .click()
            controller.journal.state.value.filter.conditions shouldContainExactly listOf(taxiCondition)
            window.quickFilterPanel.listWidget
                .item(0)
                ?.checkState() shouldBe Qt.CheckState.Checked
            window.close()
        } finally {
            controller.closeDatabase()
        }
    }

    @Test
    fun `QuickFilterPanel updates icon toggles showInJournal and removes filter`(
        @TempDir tempDir: Path,
    ) = withIsolatedQSettings {
        val file = createDemoFixture(tempDir.resolve("Data.mdb").toFile(), operationCount = 3)
        val settings = AppSettings(tempDir.resolve("config"))
        val taxiCondition = TextCondition(TextField.Comment, "такси")
        val json = JournalFilterJson.encodeToString(JournalFilter(listOf(taxiCondition)))
        settings.addOrReplaceSavedFilter(SavedFilter("Такси", json, quickFilter = true))

        val controller = AppController(settings)
        controller.openDatabase(file)
        controller.applyFilter(JournalFilter.NONE)
        try {
            val window = MainWindow(controller, settings)
            window.quickFilterPanel.listWidget.setCurrentRow(0)
            window.quickFilterPanel.listWidget
                .item(0)
                ?.setCheckState(Qt.CheckState.Checked)
            controller.journal.state.value.filter.conditions shouldContainExactly listOf(taxiCondition)

            val cartAction =
                window.quickFilterPanel.iconMenu
                    .actions()
                    .first { it?.text() == AppStrings.ICON_SHOPPING_CART }
            cartAction?.trigger()
            settings.savedFilters.single().iconId shouldBe "shopping_cart"

            window.quickFilterPanel.showInJournalButton.click()
            settings.savedFilters
                .single()
                .showInJournal
                .shouldBeFalse()
            window.journalGrid.quickFilterBar.buttonsByName.size shouldBe 0

            window.quickFilterPanel.showInJournalButton.click()
            window.journalGrid.quickFilterBar.buttonsByName.size shouldBe 1
            window.quickFilterPanel.removeButton.click()
            window.quickFilterPanel.listWidget.count() shouldBe 0
            controller.journal.state.value.filter.conditions shouldHaveSize 0
            window.close()
        } finally {
            controller.closeDatabase()
        }
    }
}
