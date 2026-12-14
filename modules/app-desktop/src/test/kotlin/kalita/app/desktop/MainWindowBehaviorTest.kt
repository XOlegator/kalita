// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.qt.core.QMetaObject
import io.qt.core.QSettings
import io.qt.core.QTimer
import io.qt.widgets.QApplication
import io.qt.widgets.QDialog
import kalita.agent.api.AddOperationsRequest
import kalita.agent.api.AddOperationsTool
import kalita.agent.api.AgentSession
import kalita.agent.api.WriteMode
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.i18n.I18n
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

    @Test
    fun `saving and closing auto-shown income draft advances to next draft without reopening`(
        @TempDir dir: Path,
    ) = withIsolatedQSettings {
        val file = createOperationFormFixture(dir.resolve("Data.mdb").toFile())
        val settings = AppSettings(dir.resolve("config"))
        val ctrl = AppController(settings)
        ctrl.openDatabase(file)
        val draftIds = seedTwoIncomeDrafts(file, (ctrl.state.value as AppState.Ready).dataset)

        val window = MainWindow(ctrl, settings)
        try {
            val seenComments = ArrayList<String>()
            runWithModal({ window.showNextAgentDraft() }) { modal ->
                val form = modal as OperationFormDialog
                seenComments += form.commentField.toPlainText()
                form.commentField.setPlainText("edited-first")
                form.saveCloseButton.click()
            } shouldBe 1

            runWithModal({ window.showNextAgentDraft() }) { modal ->
                val form = modal as OperationFormDialog
                seenComments += form.commentField.toPlainText()
                form.commentField.setPlainText("edited-second")
                form.saveCloseButton.click()
            } shouldBe 1

            runWithModal({ window.showNextAgentDraft() }) {} shouldBe 0

            seenComments shouldContainExactly listOf("first-income", "second-income")
            ctrl.agentInboxDraft(draftIds[0])?.comment shouldBe "edited-first"
            ctrl.agentInboxDraft(draftIds[1])?.comment shouldBe "edited-second"
        } finally {
            window.close()
        }
    }

    private fun seedTwoIncomeDrafts(
        file: java.io.File,
        dataset: kalita.core.Dataset,
    ): List<String> {
        val incomeType = dataset.operationTypes.first { it.kind == OperationKind.Income }
        val incomeItem = dataset.budgetItems.first { it.parentId == incomeType.budgetRootId }
        val base =
            OperationDraft(
                date = LocalDate.of(2026, 12, 13),
                amount = BigDecimal("100.00"),
                currencyId = dataset.currencies.first().id,
                budgetItemId = incomeItem.id,
                typeId = incomeType.id,
                accountTo = dataset.accounts.first().id,
            )
        return AgentSession.open(file).use { agent ->
            AddOperationsTool(agent)
                .execute(
                    AddOperationsRequest(
                        drafts =
                            listOf(
                                base.copy(comment = "first-income"),
                                base.copy(amount = BigDecimal("200.00"), comment = "second-income"),
                            ),
                        mode = WriteMode.Draft,
                        clientRequestId = "auto-show-ops",
                        device = "agent:test",
                    ),
                ).getValue("inbox")
                .jsonArray
                .map {
                    it.jsonObject
                        .getValue("id")
                        .jsonPrimitive.content
                }
        }
    }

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
}
