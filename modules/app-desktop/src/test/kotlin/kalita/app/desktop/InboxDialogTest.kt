// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.qt.core.QDate
import io.qt.core.QItemSelectionModel
import io.qt.core.QMetaObject
import io.qt.core.QModelIndex
import io.qt.core.QSettings
import io.qt.core.QTimer
import io.qt.widgets.QApplication
import io.qt.widgets.QDialog
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import kalita.agent.api.AddOperationsRequest
import kalita.agent.api.AddOperationsTool
import kalita.agent.api.AgentSession
import kalita.agent.api.ProposeReceiptTool
import kalita.agent.api.ReceiptLine
import kalita.agent.api.ReceiptProposalInput
import kalita.agent.api.WriteMode
import kalita.core.DuplicateAction
import kalita.core.DuplicateCheckMode
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.i18n.I18n
import kalita.presentation.DesktopStrings
import kalita.presentation.Strings
import kalita.storage.mdb.createDemoFixture
import kalita.storage.mdb.createOperationFormFixture
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offscreen Qt UI tests for unified [InboxDialog] (`QTreeView`, collapsible receipt groups,
 * double-click routing to `ReceiptReviewDialog` / `OperationFormDialog`, 2 tabs).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InboxDialogTest {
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

    private fun openControllerWithDrafts(
        dir: Path,
        comments: List<String>,
    ): AppController {
        val file = createDemoFixture(dir.resolve("Data.mdb").toFile(), operationCount = 0)
        val ctrl = AppController(AppSettings(dir.resolve("config")))
        ctrl.openDatabase(file)
        ctrl.addCurrency("RUB", "RUB")
        ctrl.addBudgetItem(null, "Расход")
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val base =
            OperationDraft(
                LocalDate.of(2026, 1, 5),
                BigDecimal("10.00"),
                dataset.currencies.first().id,
                dataset.budgetItems.first().id,
                dataset.operationTypes.first { it.kind == OperationKind.Expense }.id,
                "draft",
                null,
                dataset.accounts.first().id,
                null,
            )
        AgentSession.open(file).use { agent ->
            AddOperationsTool(agent).execute(
                AddOperationsRequest(
                    drafts =
                        comments.mapIndexed { idx, c ->
                            base.copy(amount = BigDecimal("${10 + idx}.00"), comment = c)
                        },
                    mode = WriteMode.Draft,
                    clientRequestId = "ui-multi",
                    device = "agent:test",
                ),
            )
        }
        return ctrl
    }

    private fun selectRows(
        dialog: InboxDialog,
        vararg rows: Int,
    ) {
        val model = dialog.treeModel
        val selection = checkNotNull(dialog.agents.selectionModel())
        selection.clearSelection()
        val flags = QItemSelectionModel.SelectionFlag.Select.value() or QItemSelectionModel.SelectionFlag.Rows.value()
        for (row in rows) {
            selection.select(model.index(row, 0, QModelIndex()), QItemSelectionModel.SelectionFlags(flags))
        }
    }

    private fun triggerAndConfirm(
        button: QPushButton,
        onModal: (QDialog) -> Unit,
    ): Int = runWithModal({ button.click() }, onModal)

    private fun runWithModal(
        action: () -> Unit,
        onModal: (QDialog) -> Unit,
    ): Int {
        var modalCount = 0
        val timedOut = AtomicBoolean(false)
        val watchdog =
            QTimer().apply {
                setSingleShot(true)
                timeout.connect(
                    QMetaObject.Slot0 {
                        timedOut.set(true)
                        (QApplication.activeModalWidget() as? QDialog)?.reject()
                    },
                )
                start(15_000)
            }
        val handled = HashSet<QDialog>()
        val poller = QTimer()
        poller.timeout.connect(
            QMetaObject.Slot0 {
                val modal = QApplication.activeModalWidget() as? QDialog ?: return@Slot0
                if (!modal.isVisible || !handled.add(modal)) return@Slot0
                modalCount++
                onModal(modal)
            },
        )
        poller.start(10)
        try {
            action()
        } finally {
            poller.stop()
            watchdog.stop()
        }
        timedOut.get() shouldBe false
        return modalCount
    }

    @Test
    fun `approve and reject buttons process all selected drafts with two tabs only`(
        @TempDir dir: Path,
    ) {
        val ctrl = openControllerWithDrafts(dir, listOf("one", "two", "three", "four"))
        try {
            val dialog = InboxDialog(null, ctrl)
            dialog.tabs.count() shouldBe 2
            dialog.treeModel.rowCount(QModelIndex()) shouldBe 4

            selectRows(dialog, 0, 2)
            val approveModals =
                triggerAndConfirm(dialog.approveButton) { modal ->
                    val box = modal as QMessageBox
                    checkNotNull(box.button(QMessageBox.StandardButton.Yes)).click()
                }
            approveModals shouldBe 1
            dialog.treeModel.rowCount(QModelIndex()) shouldBe 2
            (ctrl.state.value as AppState.Ready).dataset.operations.map { it.comment } shouldBe listOf("one", "three")

            selectRows(dialog, 0, 1)
            val rejectModals =
                triggerAndConfirm(dialog.rejectButton) { modal ->
                    val box = modal as QMessageBox
                    checkNotNull(box.button(QMessageBox.StandardButton.Yes)).click()
                }
            rejectModals shouldBe 1
            dialog.treeModel.rowCount(QModelIndex()) shouldBe 0
            ctrl
                .agentInbox()
                .getValue("entries")
                .jsonArray.size shouldBe 0
            (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 2
        } finally {
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `check duplicates processes all selected rows together through one conflict dialog`(
        @TempDir dir: Path,
    ) {
        val ctrl = openControllerWithDrafts(dir, listOf("first", "second"))
        try {
            val dataset = (ctrl.state.value as AppState.Ready).dataset
            ctrl.addOperation(
                OperationDraft(
                    LocalDate.of(2026, 1, 5),
                    BigDecimal("21.00"),
                    dataset.currencies.first().id,
                    dataset.budgetItems.first().id,
                    dataset.operationTypes.first { it.kind == OperationKind.Expense }.id,
                    null,
                    null,
                    dataset.accounts.first().id,
                    null,
                ),
            )
            ctrl.setDuplicateOptions(ctrl.duplicateOptions().copy(mode = DuplicateCheckMode.MANUAL))

            val dialog = InboxDialog(null, ctrl)
            selectRows(dialog, 0, 1)
            val modals =
                triggerAndConfirm(dialog.checkDuplicatesButton) { modal ->
                    when (modal) {
                        is DuplicateConflictDialog -> {
                            modal.radios
                                .single { it.second == DuplicateAction.KEEP_BOTH }
                                .first
                                .click()
                            modal.okButton.click()
                        }
                        is QMessageBox -> checkNotNull(modal.button(QMessageBox.StandardButton.Yes)).click()
                    }
                }
            modals shouldBe 1
            dialog.treeModel.rowCount(QModelIndex()) shouldBe 0
            (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 3
        } finally {
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `unified inbox menu item lives under Agents without separate receipt menu item`(
        @TempDir dir: Path,
    ) {
        val prevOrg = QApplication.organizationName()
        val prevApp = QApplication.applicationName()
        QApplication.setOrganizationName("kalita-test")
        QApplication.setApplicationName("kalita-test-inbox-${System.nanoTime()}")
        QSettings().apply {
            clear()
            sync()
        }
        try {
            val settings = AppSettings(dir.resolve("config"))
            val ctrl = AppController(settings)
            val window = MainWindow(ctrl, settings)
            val menuBar = requireNotNull(window.menuBar())
            val topTitles = menuBar.actions().mapNotNull { it?.text() }
            topTitles.contains("Входящие") shouldBe false
            val agentsMenu =
                menuBar.actions().firstNotNullOf { action ->
                    action?.takeIf { it.text() == Strings.AGENTS_MENU }?.menu()
                }
            val agentItems = agentsMenu.actions().mapNotNull { it?.text() }
            agentItems.contains(Strings.INBOX_MENU_ITEM) shouldBe true
            agentItems.contains("Чеки на проверку…") shouldBe false
            window.close()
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
    fun `double clicking receipt parent or child opens ReceiptReviewDialog and later saves draft`(
        @TempDir dir: Path,
    ) {
        val file = createOperationFormFixture(dir.resolve("Data.mdb").toFile())
        val ctrl = AppController(AppSettings(dir.resolve("config")))
        ctrl.openDatabase(file)
        ctrl.addCurrency("RSD", "RSD")
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val expenseType = dataset.operationTypes.first { it.kind == OperationKind.Expense }
        val expenseItem = dataset.budgetItems.first { it.parentId == expenseType.budgetRootId }
        AgentSession.open(file).use { agent ->
            ProposeReceiptTool(agent).execute(
                ReceiptProposalInput(
                    merchant = "Idea",
                    date = LocalDate.of(2026, 11, 10),
                    currencyId = dataset.currencies.first().id,
                    accountFromId = dataset.accounts.first().id,
                    total = BigDecimal("300.00"),
                    note = null,
                    imagePath = null,
                    lines =
                        listOf(
                            ReceiptLine("Bread", BigDecimal("100.00"), expenseItem.id),
                            ReceiptLine("Milk", BigDecimal("200.00"), expenseItem.id),
                        ),
                ),
                WriteMode.Draft,
                "ui-rec",
                "agent:test",
            )
        }
        try {
            val dialog = InboxDialog(null, ctrl)
            val parentIndex = dialog.treeModel.index(0, 0, QModelIndex())
            dialog.treeModel.rowCount(parentIndex) shouldBe 2
            val childIndex = dialog.treeModel.index(1, 0, parentIndex)

            val modals =
                runWithModal(action = { dialog.agents.doubleClicked.emit(childIndex) }) { modal ->
                    val review = modal as ReceiptReviewDialog
                    review.reject()
                }
            modals shouldBe 1
            dialog.treeModel.rowCount(QModelIndex()) shouldBe 1
        } finally {
            ctrl.closeDatabase()
        }
    }

    private fun openRichDraftController(
        dir: Path,
        kind: OperationKind = OperationKind.Income,
    ): Pair<AppController, String> {
        val file = createOperationFormFixture(dir.resolve("Data.mdb").toFile())
        val ctrl = AppController(AppSettings(dir.resolve("config")))
        ctrl.openDatabase(file)
        ctrl.addCurrency("Евро", "EUR")
        ctrl.addAccount("Наличные")
        ctrl.addCounterparty("Олег")
        ctrl.addCounterparty("Магазин")
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val opType = dataset.operationTypes.first { it.kind == kind }
        val opItem = dataset.budgetItems.first { it.parentId == opType.budgetRootId }
        val accountId = dataset.accounts.first().id
        val draft =
            OperationDraft(
                date = LocalDate.of(2026, 11, 10),
                amount = BigDecimal("150.00"),
                currencyId = dataset.currencies.first().id,
                budgetItemId = opItem.id,
                typeId = opType.id,
                comment = "initial comment",
                counterpartyId = dataset.counterparties.first { it.name == "Олег" }.id,
                accountFrom = if (kind == OperationKind.Income) null else accountId,
                accountTo = if (kind == OperationKind.Income) accountId else null,
            )
        val draftId =
            AgentSession.open(file).use { agent ->
                AddOperationsTool(agent)
                    .execute(
                        AddOperationsRequest(
                            drafts = listOf(draft),
                            mode = WriteMode.Draft,
                            clientRequestId = "edit-ui",
                            device = "agent:test",
                        ),
                    ).getValue("inbox")
                    .jsonArray
                    .single()
                    .jsonObject
                    .getValue("id")
                    .jsonPrimitive.content
            }
        return ctrl to draftId
    }

    private fun editDraftIntoIncomeAndSave(
        form: OperationFormDialog,
        ctrl: AppController,
        draftId: String,
    ): Boolean {
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val eur = dataset.currencies.first { it.name == "Евро" }
        val cash = dataset.accounts.first { it.name == "Наличные" }
        val shop = dataset.counterparties.first { it.name == "Магазин" }
        val incomeType = dataset.operationTypes.first { it.kind == OperationKind.Income }
        val incomeItem = dataset.budgetItems.first { it.parentId == incomeType.budgetRootId }

        form.amountField.text() shouldBe "150.00"
        form.commentField.toPlainText() shouldBe "initial comment"
        form.dateEdit.setDate(QDate(2026, 11, 16))
        form.amountField.setText("500,25")
        form.currencyCombo.setCurrentText(eur.name!!)
        val treeModel = checkNotNull(form.budgetItemPicker.treeView.model())
        val incomeBranch = treeModel.index(0, 0, QModelIndex())
        form.budgetItemPicker.treeView.setCurrentIndex(treeModel.index(0, 0, incomeBranch))
        form.typeCombo.currentText() shouldBe Strings.operationTypeName(incomeType)
        form.accountFromCombo.isEnabled shouldBe false
        form.accountToCombo.isEnabled shouldBe true
        form.counterpartyCombo.setCurrentText(shop.name!!)
        form.accountToCombo.setCurrentText(cash.name!!)
        form.commentField.setPlainText("income draft")
        form.saveButton.click()

        val savedVisible = form.isVisible
        val midDraft = checkNotNull(ctrl.agentInboxDraft(draftId))
        midDraft.date shouldBe LocalDate.of(2026, 11, 16)
        midDraft.amount shouldBe BigDecimal("500.25")
        midDraft.currencyId shouldBe eur.id
        midDraft.typeId shouldBe incomeType.id
        midDraft.budgetItemId shouldBe incomeItem.id
        midDraft.counterpartyId shouldBe shop.id
        midDraft.accountFrom shouldBe null
        midDraft.accountTo shouldBe cash.id
        midDraft.comment shouldBe "income draft"
        (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 0
        return savedVisible
    }

    @Test
    fun `double clicking an income draft opens OperationFormDialog and saves only to the inbox`(
        @TempDir dir: Path,
    ) {
        val (ctrl, draftId) = openRichDraftController(dir, OperationKind.Income)
        try {
            val dialog = InboxDialog(null, ctrl)
            val model = dialog.treeModel
            val dataset = (ctrl.state.value as AppState.Ready).dataset
            val eur = dataset.currencies.first { it.name == "Евро" }
            val cash = dataset.accounts.first { it.name == "Наличные" }
            val card = dataset.accounts.first { it.id != cash.id }
            val shop = dataset.counterparties.first { it.name == "Магазин" }
            val transferType = dataset.operationTypes.first { it.kind == OperationKind.Transfer }

            var savedVisibleAfterSave = false
            val modals =
                runWithModal(action = { dialog.agents.doubleClicked.emit(model.index(0, 0, QModelIndex())) }) { modal ->
                    val form = modal as OperationFormDialog
                    savedVisibleAfterSave = editDraftIntoIncomeAndSave(form, ctrl, draftId)
                    form.typeCombo.setCurrentText(Strings.operationTypeName(transferType))
                    form.accountFromCombo.isEnabled shouldBe true
                    form.accountToCombo.isEnabled shouldBe true
                    form.accountFromCombo.setCurrentText(card.name!!)
                    form.accountToCombo.setCurrentText(cash.name!!)
                    form.amountField.setText("777,00")
                    form.commentField.setPlainText("transfer draft")
                    form.saveCloseButton.click()
                }

            modals shouldBe 1
            savedVisibleAfterSave shouldBe true
            (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 0
            val finalDraft = checkNotNull(ctrl.agentInboxDraft(draftId))
            finalDraft.typeId shouldBe transferType.id
            finalDraft.accountFrom shouldBe card.id
            finalDraft.accountTo shouldBe cash.id
            finalDraft.amount shouldBe BigDecimal("777.00")
            finalDraft.comment shouldBe "transfer draft"

            val row =
                (0 until agentHeaders.size).map { col ->
                    model
                        .data(
                            model.index(0, col, QModelIndex()),
                            io.qt.core.Qt.ItemDataRole.DisplayRole,
                        )?.toString()
                        .orEmpty()
                }
            row[agentHeaders.indexOf(DesktopStrings.INBOX_COL_AMOUNT)] shouldBe "777.00"
            row[agentHeaders.indexOf(DesktopStrings.INBOX_COL_CURRENCY)] shouldBe eur.name
            row[agentHeaders.indexOf(DesktopStrings.INBOX_COL_TYPE)] shouldBe Strings.operationTypeName(transferType)
            row[agentHeaders.indexOf(DesktopStrings.INBOX_COL_CATEGORY)] shouldBe
                Strings.budgetItemName(dataset.operationTypes, dataset.budgetItem(transferType.budgetRootId))
            row[agentHeaders.indexOf(DesktopStrings.INBOX_COL_COUNTERPARTY)] shouldBe shop.name
            row[agentHeaders.indexOf(DesktopStrings.INBOX_COL_ACCOUNT_FROM)] shouldBe card.name
            row[agentHeaders.indexOf(DesktopStrings.INBOX_COL_ACCOUNT_TO)] shouldBe cash.name
            row[agentHeaders.indexOf(DesktopStrings.INBOX_COL_COMMENT)] shouldBe "transfer draft"
        } finally {
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `check duplicates in draft edit dialog checks the currently edited draft against the main database`(
        @TempDir dir: Path,
    ) {
        val (ctrl, _) = openRichDraftController(dir, OperationKind.Income)
        try {
            val dataset = (ctrl.state.value as AppState.Ready).dataset
            val incomeType = dataset.operationTypes.first { it.kind == OperationKind.Income }
            val incomeItem = dataset.budgetItems.first { it.parentId == incomeType.budgetRootId }
            ctrl.addOperation(
                OperationDraft(
                    date = LocalDate.of(2026, 11, 10),
                    amount = BigDecimal("420.00"),
                    currencyId = dataset.currencies.first().id,
                    budgetItemId = incomeItem.id,
                    typeId = incomeType.id,
                    comment = "existing income",
                    counterpartyId = null,
                    accountFrom = null,
                    accountTo = dataset.accounts.first().id,
                ),
            )
            val journalId =
                (ctrl.state.value as AppState.Ready)
                    .dataset.operations
                    .single()
                    .id

            val dialog = InboxDialog(null, ctrl)
            val model = dialog.treeModel
            var duplicateReportText = ""
            var activeForm: OperationFormDialog? = null

            val modals =
                runWithModal(
                    action = { dialog.agents.doubleClicked.emit(model.index(0, 0, QModelIndex())) },
                ) { modal ->
                    when (modal) {
                        is OperationFormDialog -> {
                            activeForm = modal
                            modal.amountField.setText("420,00")
                            QTimer().apply {
                                setSingleShot(true)
                                timeout.connect(QMetaObject.Slot0 { modal.checkDuplicatesButton.click() })
                                start(10)
                            }
                        }
                        is QMessageBox -> {
                            duplicateReportText = modal.text()
                            checkNotNull(modal.button(QMessageBox.StandardButton.Ok)).click()
                            activeForm?.cancelButton?.click()
                        }
                    }
                }

            modals shouldBe 2
            duplicateReportText shouldContain "#$journalId"
            duplicateReportText shouldContain "420.00"
        } finally {
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `created column is movable and flat drafts have no tree branch indent`(
        @TempDir dir: Path,
    ) {
        val ctrl = openControllerWithDrafts(dir, listOf("flat-op"))
        try {
            val dialog = InboxDialog(null, ctrl)
            val header = checkNotNull(dialog.agents.header())
            header.sectionsMovable() shouldBe true
            header.isFirstSectionMovable() shouldBe true
            header.moveSection(0, 2)
            header.visualIndex(INBOX_COL_CREATED) shouldBe 2
            header.moveSection(2, 0)

            // No receipt groups -> no branch gutter indentation on Created column.
            dialog.agents.rootIsDecorated() shouldBe false
            dialog.agents.visualRect(dialog.treeModel.index(0, INBOX_COL_CREATED, QModelIndex())).x() shouldBe 0

            // Adding a receipt group turns branch decoration back on for expand/collapse.
            val dataset = (ctrl.state.value as AppState.Ready).dataset
            val expenseType = dataset.operationTypes.first { it.kind == OperationKind.Expense }
            val expenseItem = dataset.budgetItems.first { it.parentId == expenseType.budgetRootId }
            val file = java.io.File((ctrl.state.value as AppState.Ready).filePath)
            AgentSession.open(file).use { agent ->
                ProposeReceiptTool(agent).execute(
                    ReceiptProposalInput(
                        merchant = "Market",
                        date = LocalDate.of(2026, 11, 10),
                        currencyId = dataset.currencies.first().id,
                        accountFromId = dataset.accounts.first().id,
                        total = BigDecimal("100.00"),
                        note = null,
                        imagePath = null,
                        lines = listOf(ReceiptLine("Apple", BigDecimal("100.00"), expenseItem.id)),
                    ),
                    WriteMode.Draft,
                    "indent-rec",
                    "agent:test",
                )
            }
            dialog.refresh()
            dialog.agents.rootIsDecorated() shouldBe true
        } finally {
            ctrl.closeDatabase()
        }
    }
}
