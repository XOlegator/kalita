// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.qt.core.QItemSelectionModel
import io.qt.core.QMetaObject
import io.qt.core.QSettings
import io.qt.core.QTimer
import io.qt.widgets.QApplication
import io.qt.widgets.QDialog
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import kalita.agent.api.AddOperationsRequest
import kalita.agent.api.AddOperationsTool
import kalita.agent.api.AgentSession
import kalita.agent.api.WriteMode
import kalita.core.DuplicateAction
import kalita.core.DuplicateCheckMode
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.presentation.Strings
import kalita.storage.mdb.createDemoFixture
import kotlinx.serialization.json.jsonArray
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Path
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offscreen Qt UI tests for multi-row selection in [InboxDialog]'s «Черновики агентов» tab.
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
                        comments.mapIndexed {
                            idx,
                            c,
                            ->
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
        val model = checkNotNull(dialog.agents.model())
        val selection = checkNotNull(dialog.agents.selectionModel())
        selection.clearSelection()
        val flags = QItemSelectionModel.SelectionFlag.Select.value() or QItemSelectionModel.SelectionFlag.Rows.value()
        for (row in rows) {
            selection.select(model.index(row, 0), QItemSelectionModel.SelectionFlags(flags))
        }
    }

    /** Clicks [button] and answers any modal [QMessageBox] or [DuplicateConflictDialog] that opens. */
    private fun triggerAndConfirm(
        button: QPushButton,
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
            button.click()
        } finally {
            poller.stop()
            watchdog.stop()
        }
        timedOut.get() shouldBe false
        return modalCount
    }

    @Test
    fun `approve and reject buttons process all selected drafts with one confirmation`(
        @TempDir dir: Path,
    ) {
        val ctrl = openControllerWithDrafts(dir, listOf("one", "two", "three", "four"))
        try {
            val dialog = InboxDialog(null, ctrl)
            dialog.agents.rowCount() shouldBe 4

            selectRows(dialog, 0, 2)
            val approveModals =
                triggerAndConfirm(dialog.approveButton) { modal ->
                    val box = modal as QMessageBox
                    checkNotNull(box.button(QMessageBox.StandardButton.Yes)).click()
                }
            approveModals shouldBe 1
            dialog.agents.rowCount() shouldBe 2
            (ctrl.state.value as AppState.Ready).dataset.operations.map { it.comment } shouldBe listOf("one", "three")

            selectRows(dialog, 0, 1)
            val rejectModals =
                triggerAndConfirm(dialog.rejectButton) { modal ->
                    val box = modal as QMessageBox
                    checkNotNull(box.button(QMessageBox.StandardButton.Yes)).click()
                }
            rejectModals shouldBe 1
            dialog.agents.rowCount() shouldBe 0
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
            // Add a journal row matching the sum of both drafts (10 + 11 = 21).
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
            dialog.agents.rowCount() shouldBe 0
            (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 3
        } finally {
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `inbox menu item lives under Agents menu and not as a top-level menu`(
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
            agentsMenu.actions().mapNotNull { it?.text() }.contains(Strings.INBOX_MENU_ITEM) shouldBe true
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
}
