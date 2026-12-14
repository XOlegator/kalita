// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.qt.core.QEvent
import io.qt.core.QItemSelectionModel
import io.qt.core.QMetaObject
import io.qt.core.QModelIndex
import io.qt.core.QPoint
import io.qt.core.QPointF
import io.qt.core.QTimer
import io.qt.core.Qt
import io.qt.gui.QKeyEvent
import io.qt.gui.QMouseEvent
import io.qt.widgets.QApplication
import io.qt.widgets.QLabel
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import kalita.core.JournalColumn
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.i18n.I18n
import kalita.presentation.Strings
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
import java.time.LocalDate

/**
 * The approved operation-form mockups of 2026-12-08, as behavior under Qt's offscreen platform:
 * the tree shows all three branches from the start, picking a статья switches the type combo,
 * the amount label sits level with its field while the currency shares its row, and the
 * in-field calculator button opens the compact 4×5 popup — aligned to the amount field's left
 * edge, mirroring keyboard entry into the field, restoring it on cancel, and writing the
 * formatted result back on "Ok".
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperationFormDialogTest {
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

    // createOperationFormFixture ids, insertion order: roots 1-3, items 4-7, types 1-3.
    private val incomeItemId = 4L // «Зарплата»

    private fun controller(): AppController {
        val ctrl = AppController(AppSettings(tempDir.resolve("config-${System.nanoTime()}")))
        ctrl.openDatabase(createOperationFormFixture(tempDir.resolve("Data-${System.nanoTime()}.mdb").toFile()))
        return ctrl
    }

    private fun dialog(ctrl: AppController): OperationFormDialog {
        ctrl.operationForm.newOperation()
        val dialog = OperationFormDialog(null, ctrl, "Добавление операции — Kalita")
        dialog.resize(700, 500)
        dialog.show()
        QApplication.processEvents()
        return dialog
    }

    /** Delivers a key press the way Qt itself would, through the event system, not a method call. */
    private fun press(
        popup: CalculatorPopup,
        key: Qt.Key,
        text: String,
    ) {
        val event =
            QKeyEvent(QEvent.Type.KeyPress, key.value(), Qt.KeyboardModifiers(Qt.KeyboardModifier.NoModifier), text)
        QApplication.sendEvent(popup, event)
    }

    private fun click(
        popup: CalculatorPopup,
        label: String,
    ) = popup.findChildren(QPushButton::class.java).single { it.text() == label }.click()

    private fun treeModel(dialog: OperationFormDialog) = checkNotNull(dialog.budgetItemPicker.treeView.model())

    @Test
    fun `the tree shows all three branches from the start`() {
        val dialog = dialog(controller())
        val model = treeModel(dialog)
        model.rowCount(QModelIndex()) shouldBe 3
        (0 until model.rowCount(QModelIndex())).map { model.index(it, 0, QModelIndex()).data().toString() } shouldBe
            listOf("Income", "Expense", "Transfer")
    }

    @Test
    fun `picking a статья switches the type combo and hides all other branches`() {
        val dialog = dialog(controller())
        val model = treeModel(dialog)
        val select = dialog.budgetItemPicker.treeView.selectionModel()!!
        val flags = QItemSelectionModel.SelectionFlags(QItemSelectionModel.SelectionFlag.ClearAndSelect)

        // «Продукты» under «Расход» (id 6)
        val expenseBranch = model.index(1, 0, QModelIndex())
        select.setCurrentIndex(model.index(0, 0, expenseBranch), flags)
        QApplication.processEvents()
        dialog.typeCombo.currentText() shouldBe "Expense"
        topLevelLabels(dialog) shouldBe listOf("Продукты", "Машина")
        dialog.budgetItemPicker.selectedId shouldBe 6L

        // Clearing type restores all three branches, then picking under «Приход» scopes to Income.
        dialog.typeCombo.setCurrentIndex(0)
        topLevelLabels(dialog) shouldBe listOf("Income", "Expense", "Transfer")

        val incomeBranch = model.index(0, 0, QModelIndex())
        select.setCurrentIndex(model.index(0, 0, incomeBranch), flags)
        QApplication.processEvents()
        dialog.typeCombo.currentText() shouldBe "Income"
        topLevelLabels(dialog) shouldBe listOf("Зарплата", "Подарки")
        dialog.budgetItemPicker.selectedId shouldBe incomeItemId
    }

    @Test
    fun `mouse clicking a статья switches type and hides other branches cleanly`() {
        val dialog = dialog(controller())
        val tree = dialog.budgetItemPicker.treeView
        val model = treeModel(dialog)
        val expenseBranch = model.index(1, 0, QModelIndex())
        tree.expand(expenseBranch)
        QApplication.processEvents()

        val itemIndex = model.index(0, 0, expenseBranch)
        val center = tree.visualRect(itemIndex).center()
        val viewport = checkNotNull(tree.viewport())
        val pos = QPointF(center)
        val globalPos = QPointF(viewport.mapToGlobal(center))
        QApplication.sendEvent(
            viewport,
            QMouseEvent(
                QEvent.Type.MouseButtonPress,
                pos,
                globalPos,
                Qt.MouseButton.LeftButton,
                Qt.MouseButtons(Qt.MouseButton.LeftButton),
                Qt.KeyboardModifiers(Qt.KeyboardModifier.NoModifier),
            ),
        )
        QApplication.sendEvent(
            viewport,
            QMouseEvent(
                QEvent.Type.MouseButtonRelease,
                pos,
                globalPos,
                Qt.MouseButton.LeftButton,
                Qt.MouseButtons(Qt.MouseButton.NoButton),
                Qt.KeyboardModifiers(Qt.KeyboardModifier.NoModifier),
            ),
        )
        QApplication.processEvents()

        dialog.typeCombo.currentText() shouldBe "Expense"
        topLevelLabels(dialog) shouldBe listOf("Продукты", "Машина")
        dialog.budgetItemPicker.selectedId shouldBe 6L
    }

    @Test
    fun `selecting operation type in combo filters left budget tree to matching branch`() {
        val dialog = dialog(controller())
        dialog.typeCombo.setCurrentText("Expense")
        topLevelLabels(dialog) shouldBe listOf("Продукты", "Машина")

        dialog.typeCombo.setCurrentText("Income")
        topLevelLabels(dialog) shouldBe listOf("Зарплата", "Подарки")

        dialog.typeCombo.setCurrentText("Transfer")
        topLevelLabels(dialog) shouldBe listOf("Transfer")

        dialog.typeCombo.setCurrentIndex(0)
        topLevelLabels(dialog) shouldBe listOf("Income", "Expense", "Transfer")
    }

    private fun topLevelLabels(dialog: OperationFormDialog): List<String> {
        val model = treeModel(dialog)
        return (0 until model.rowCount(QModelIndex())).map { model.index(it, 0, QModelIndex()).data().toString() }
    }

    @Test
    fun `an edited operation keeps its own type, its статья does not retag it`() {
        val ctrl = controller()
        // A historically mismatched row: type «Расход» carrying a «Приход»-branch статья.
        ctrl.operationForm.editOperation(
            OperationDraft(
                date = LocalDate.now(),
                amount = BigDecimal("10.00"),
                currencyId = 1,
                budgetItemId = incomeItemId,
                typeId = 2,
            ),
        )
        val dialog = OperationFormDialog(null, ctrl, "Изменение операции — Kalita")
        dialog.show()
        QApplication.processEvents()

        dialog.typeCombo.currentText() shouldBe "Expense"
        dialog.budgetItemPicker.selectedId shouldBe incomeItemId
    }

    @Test
    fun `the amount label is level with its field and the currency shares its row`() {
        val dialog = dialog(controller())
        val sumLabel =
            dialog.findChildren(QLabel::class.java).first {
                it.text() ==
                    Strings.columnName(JournalColumn.Amount)
            }
        // Label and field live in different parent widgets — compare in the dialog's own coordinates.
        val fieldTop = dialog.amountField.mapTo(dialog, QPoint(0, 0)).y()
        val labelTop = sumLabel.mapTo(dialog, QPoint(0, 0)).y()
        val fieldCenter = fieldTop + dialog.amountField.height() / 2
        val labelCenter = labelTop + sumLabel.height() / 2
        kotlin.math.abs(labelCenter - fieldCenter) shouldBeLessThanOrEqual 2
        dialog.currencyCombo.parentWidget() shouldBe dialog.amountField.parentWidget()
    }

    @Test
    fun `the calculator opens from the amount field, aligned to its left edge`() {
        val dialog = dialog(controller())
        dialog.amountField.openCalculator()
        val popup = dialog.amountField.findChildren(CalculatorPopup::class.java).single()

        popup.isVisible shouldBe true
        val belowField = dialog.amountField.mapToGlobal(QPoint(0, dialog.amountField.height()))
        // Straight under the field's bottom-left corner; the offscreen platform gives a popup
        // window a thin frame of its own, a hair inside the point it was moved to.
        popup.x() - belowField.x() shouldBeInRange 0..4
        popup.y() - belowField.y() shouldBeInRange 0..4
    }

    @Test
    fun `the calculator grid is the approved compact one, without sqrt and 1-x`() {
        val dialog = dialog(controller())
        dialog.amountField.openCalculator()
        val popup = dialog.amountField.findChildren(CalculatorPopup::class.java).single()
        popup.findChildren(QPushButton::class.java).map { it.text() }.toSet() shouldBe
            setOf("7", "8", "9", "÷", "4", "5", "6", "×", "1", "2", "3", "−", "0", "±", ".", "+", "C", "←", "%", "Ok")
    }

    @Test
    fun `keyboard entry lands in the calculator and mirrors into the amount field`() {
        val dialog = dialog(controller())
        dialog.amountField.openCalculator()
        val popup = dialog.amountField.findChildren(CalculatorPopup::class.java).single()

        press(popup, Qt.Key.Key_1, "1")
        press(popup, Qt.Key.Key_2, "2")
        press(popup, Qt.Key.Key_5, "5")

        popup.display.text() shouldBe "125"
        dialog.amountField.text() shouldBe "125"
    }

    @Test
    fun `Ok writes the formatted result back and a dismissed calculator restores the field`() {
        val dialog = dialog(controller())
        dialog.amountField.setText("200,00")
        dialog.amountField.openCalculator()
        var popup = dialog.amountField.findChildren(CalculatorPopup::class.java).single()

        click(popup, "+")
        click(popup, "1")
        click(popup, "0")
        click(popup, "%")
        popup.expressionDisplay.text() shouldBe "200 + 10%"
        popup.display.text() shouldBe "= 220"
        dialog.amountField.text() shouldBe "200 + 10%"
        click(popup, "Ok")

        dialog.amountField.text() shouldBe "220.00"
        popup.isVisible shouldBe false

        // Abandoned input: Esc restores what the field had before the popup opened. The reopened
        // calculator was seeded with 220 — typing appends to the seeded display, as always.
        dialog.amountField.openCalculator()
        popup = dialog.amountField.findChildren(CalculatorPopup::class.java).single()
        press(popup, Qt.Key.Key_7, "7")
        dialog.amountField.text() shouldBe "2207" // the live mirror typed along
        press(popup, Qt.Key.Key_Escape, "")
        dialog.amountField.text() shouldBe "220.00"
        popup.isVisible shouldBe false

        // The field opens a fresh calculator again after both a save and a cancel.
        dialog.amountField.openCalculator()
        val reopened = dialog.amountField.findChildren(CalculatorPopup::class.java).single()
        reopened.isVisible shouldBe true
    }

    @Test
    fun `check duplicates uses the current edited fields before saving`() {
        val ctrl = controller()
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val expense = dataset.operationTypes.first { it.kind == OperationKind.Expense }
        val expenseItem = dataset.budgetItems.first { it.parentId == expense.budgetRootId }
        ctrl.addOperation(
            OperationDraft(
                date = LocalDate.of(2026, 11, 10),
                amount = BigDecimal("350.00"),
                currencyId = dataset.currencies.first().id,
                budgetItemId = expenseItem.id,
                typeId = expense.id,
                accountFrom = dataset.accounts.first().id,
            ),
        )
        val journalId =
            (ctrl.state.value as AppState.Ready)
                .dataset.operations
                .single()
                .id
        ctrl.operationForm.editOperation(
            OperationDraft(
                date = LocalDate.of(2026, 11, 10),
                amount = BigDecimal("100.00"),
                currencyId = dataset.currencies.first().id,
                budgetItemId = expenseItem.id,
                typeId = expense.id,
                accountFrom = dataset.accounts.first().id,
            ),
        )
        val dialog = OperationFormDialog(null, ctrl, "Изменение операции — Kalita")
        dialog.amountField.setText("350,00")

        var shownText = ""
        val poller = QTimer()
        poller.timeout.connect(
            QMetaObject.Slot0 {
                val box = QApplication.activeModalWidget() as? QMessageBox ?: return@Slot0
                shownText = box.text()
                checkNotNull(box.button(QMessageBox.StandardButton.Ok)).click()
            },
        )
        poller.start(10)
        try {
            dialog.checkDuplicatesButton.click()
        } finally {
            poller.stop()
        }

        shownText shouldContain "#$journalId"
        shownText shouldContain "350.00"
    }
}
