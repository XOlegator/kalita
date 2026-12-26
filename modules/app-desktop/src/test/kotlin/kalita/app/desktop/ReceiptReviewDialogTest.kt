// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.qt.widgets.QApplication
import io.qt.widgets.QLabel
import io.qt.widgets.QPushButton
import io.qt.widgets.QTableWidget
import kalita.agent.api.ReceiptLine
import kalita.agent.api.ReceiptProposal
import kalita.i18n.I18n
import kalita.presentation.InboxUiStrings
import kalita.storage.mdb.createOperationFormFixture
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate

/**
 * The receipt-review «Сумма» column under Qt's offscreen platform: every amount cell is the
 * operation form's [AmountField], so the trailing icon opens the same in-field calculator —
 * and its "Ok" lands back in the cell, where the dialog's own wiring turns it into the row's
 * amount (the lines-total label recomputes from it).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReceiptReviewDialogTest {
    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @BeforeEach
    fun forceEnglish() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun resetLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    @TempDir
    lateinit var tempDir: Path

    private fun dialogWithReceipt(): ReceiptReviewDialog {
        val ctrl =
            AppController(AppSettings(tempDir.resolve("config-${System.nanoTime()}"))).also {
                it.openDatabase(createOperationFormFixture(tempDir.resolve("Data-${System.nanoTime()}.mdb").toFile()))
            }
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val item = dataset.budgetItems.first { it.parentId != null }
        val receipt =
            ReceiptProposal(
                "test",
                Instant.now(),
                "agent:test",
                "r",
                "Maxi 123, Beograd",
                LocalDate.of(2026, 11, 9),
                dataset.currencies.first().id,
                dataset.accounts.first().id,
                BigDecimal("160.00"),
                null,
                null,
                listOf(ReceiptLine("Молоко", BigDecimal("160.00"), item.id)),
                "pending",
                null,
            )
        return ReceiptReviewDialog(null, ctrl, receipt)
    }

    private fun ReceiptReviewDialog.amountCell(row: Int): AmountField {
        show()
        val table = findChildren(QTableWidget::class.java).single()
        return table.cellWidget(row, 1) as AmountField
    }

    @Test
    fun `every amount cell is an AmountField with the calculator action`() {
        val dialog = dialogWithReceipt()
        dialog.amountCell(0) shouldBeInstanceOf AmountField::class
    }

    @Test
    fun `the calculator opens below the cell and Ok writes the result back into the row`() {
        val dialog = dialogWithReceipt()
        val cell = dialog.amountCell(0)
        cell.openCalculator()
        val popup = cell.findChildren(CalculatorPopup::class.java).single()
        popup.isVisible shouldBe true

        // C first: the popup is seeded with the cell's 160,00; then 12 × 3 = 36,00 and "Ok".
        listOf("C", "1", "2", "×", "3").forEach { label ->
            popup.findChildren(QPushButton::class.java).first { it.text() == label }.click()
        }
        popup.findChildren(QPushButton::class.java).first { it.text() == "Ok" }.click()
        cell.text() shouldBe "36.00"

        // The dialog's own textChanged wiring picked the new amount up: the lines total follows.
        dialog
            .findChildren(QLabel::class.java)
            .first { it.text().contains(InboxUiStrings.RECEIPT_LINES_TOTAL) }
            .text() shouldContain "36.00"
    }
}
