// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.qt.core.QModelIndex
import io.qt.core.Qt
import io.qt.gui.QBrush
import io.qt.widgets.QApplication
import kalita.agent.api.AddOperationsRequest
import kalita.agent.api.AddOperationsTool
import kalita.agent.api.AgentSession
import kalita.agent.api.ProposeReceiptTool
import kalita.agent.api.ReceiptLine
import kalita.agent.api.ReceiptProposalInput
import kalita.agent.api.WriteMode
import kalita.core.Dataset
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.i18n.I18n
import kalita.presentation.ImportUiStrings
import kalita.presentation.KalitaTranslations
import kalita.storage.mdb.createOperationFormFixture
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InboxTreeModelTest {
    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    @Test
    fun `tree model groups receipts with child rows and tints income and transfer rows`(
        @TempDir dir: Path,
    ) {
        val file = createOperationFormFixture(dir.resolve("Data.mdb").toFile())
        val ctrl = AppController(AppSettings(dir.resolve("config")))
        ctrl.openDatabase(file)
        try {
            val dataset = (ctrl.state.value as AppState.Ready).dataset
            seedMixedInbox(file, dataset)
            val snap = checkNotNull(ctrl.unifiedInbox())
            val model = InboxTreeModel(Locale.US, ZoneId.of("UTC"))
            model.setNodes(snap.nodes, dataset)

            model.rowCount(QModelIndex()) shouldBe 3
            val groupIdx = model.index(0, 0, QModelIndex())
            model.rowCount(groupIdx) shouldBe 2
            model.data(model.index(0, INBOX_COL_TYPE, QModelIndex()), Qt.ItemDataRole.DisplayRole) shouldBe
                ImportUiStrings.receiptGroupLabel(2)
            model.data(model.index(0, INBOX_COL_AMOUNT, groupIdx), Qt.ItemDataRole.DisplayRole) shouldBe "150.00"
            model.data(model.index(1, INBOX_COL_COMMENT, groupIdx), Qt.ItemDataRole.DisplayRole) shouldBe "Milk"

            val incIdx = model.index(1, 0, QModelIndex())
            val trIdx = model.index(2, 0, QModelIndex())
            model.rowCount(incIdx) shouldBe 0
            (model.data(incIdx, Qt.ItemDataRole.BackgroundRole) as QBrush).color() shouldBe
                operationKindBackgroundBrush(OperationKind.Income)!!.color()
            (model.data(trIdx, Qt.ItemDataRole.BackgroundRole) as QBrush).color() shouldBe
                operationKindBackgroundBrush(OperationKind.Transfer)!!.color()
        } finally {
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `tree model formats Created and Date numerically for the active I18n language`(
        @TempDir dir: Path,
    ) {
        KalitaTranslations.ensureInitialized()
        I18n.setLanguage("ru")
        val file = createOperationFormFixture(dir.resolve("Data.mdb").toFile())
        val ctrl = AppController(AppSettings(dir.resolve("config")))
        ctrl.openDatabase(file)
        try {
            val dataset = (ctrl.state.value as AppState.Ready).dataset
            seedMixedInbox(file, dataset)
            val snap = checkNotNull(ctrl.unifiedInbox())
            val model = InboxTreeModel(zone = ZoneId.of("UTC"))
            model.setNodes(snap.nodes, dataset)

            val created = model.data(model.index(1, INBOX_COL_CREATED, QModelIndex()), Qt.ItemDataRole.DisplayRole)
            val date = model.data(model.index(1, INBOX_COL_DATE, QModelIndex()), Qt.ItemDataRole.DisplayRole)
            (created as String).matches(Regex("""\d{2}\.\d{2}\.\d{4}, \d{2}:\d{2}:\d{2}""")) shouldBe true
            date shouldBe "11.11.2026"
        } finally {
            I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `nextAutoShowAgentDraft skips imports and snoozed ids`(
        @TempDir dir: Path,
    ) {
        val file = createOperationFormFixture(dir.resolve("Data.mdb").toFile())
        val ctrl = AppController(AppSettings(dir.resolve("config")))
        ctrl.openDatabase(file)
        try {
            val dataset = (ctrl.state.value as AppState.Ready).dataset
            seedMixedInbox(file, dataset)
            val first = ctrl.nextAutoShowAgentDraft(emptySet())
            (first is AutoShowAgentTarget.Receipt) shouldBe true
            ctrl.nextAutoShowAgentDraft(setOf(first!!.id)) shouldBe null
        } finally {
            ctrl.closeDatabase()
        }
    }

    private fun seedMixedInbox(
        file: File,
        dataset: Dataset,
    ) {
        val expType = dataset.operationTypes.first { it.kind == OperationKind.Expense }
        val incType = dataset.operationTypes.first { it.kind == OperationKind.Income }
        val trType = dataset.operationTypes.first { it.kind == OperationKind.Transfer }
        val expItem = dataset.budgetItems.first { it.parentId == expType.budgetRootId }
        val expItem2 = dataset.budgetItems.filter { it.parentId == expType.budgetRootId }.getOrElse(1) { expItem }
        val incItem = dataset.budgetItems.first { it.parentId == incType.budgetRootId }
        val accountId = dataset.accounts.first().id
        val secondAccountId = dataset.accounts[1].id
        val currencyId = dataset.currencies.first().id

        AgentSession.open(file).use { agent ->
            val lines =
                listOf(
                    ReceiptLine("Bread", BigDecimal("150.00"), expItem.id),
                    ReceiptLine("Milk", BigDecimal("200.00"), expItem2.id),
                )
            val receiptInput =
                ReceiptProposalInput(
                    "Maxi",
                    LocalDate.of(2026, 11, 10),
                    currencyId,
                    accountId,
                    BigDecimal("350.00"),
                    null,
                    null,
                    lines,
                )
            ProposeReceiptTool(agent).execute(receiptInput, WriteMode.Draft, "tree-rec", "agent:test")["ok"] shouldBe
                JsonPrimitive(true)
            val income =
                OperationDraft(
                    date = LocalDate.of(2026, 11, 11),
                    amount = BigDecimal("1000.00"),
                    currencyId = currencyId,
                    budgetItemId = incItem.id,
                    typeId = incType.id,
                    comment = "Salary",
                    accountTo = accountId,
                )
            val transfer =
                OperationDraft(
                    date = LocalDate.of(2026, 11, 12),
                    amount = BigDecimal("500.00"),
                    currencyId = currencyId,
                    budgetItemId = trType.budgetRootId,
                    typeId = trType.id,
                    comment = "Move",
                    accountFrom = accountId,
                    accountTo = secondAccountId,
                )
            AddOperationsTool(agent).execute(
                AddOperationsRequest(
                    drafts = listOf(income, transfer),
                    mode = WriteMode.Draft,
                    clientRequestId = "tree-ops",
                    device = "import:raif",
                ),
            )["ok"] shouldBe JsonPrimitive(true)
        }
    }
}
