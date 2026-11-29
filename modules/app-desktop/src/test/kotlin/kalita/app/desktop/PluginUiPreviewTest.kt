// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.qt.widgets.QApplication
import kalita.agent.api.AddOperationsTool
import kalita.agent.api.AgentSession
import kalita.agent.api.WriteMode
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateControl
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.OperationDraft
import kalita.presentation.Strings
import kalita.platform.NoopSecretStore
import kalita.storage.mdb.createDemoFixture
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.nio.file.Path
import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Opt-in rendering check of the plugin screens (dev_plan.md §9.11, §11.4) under Qt's offscreen
 * platform: `-Dkalita.ui.preview=/some/dir` makes it build the real dialogs over a real fixture
 * database and save each one as a PNG there — a way to eyeball layouts without a display, the
 * same trick `--self-test` uses for the main window. Skipped (not failed) without the property.
 */
class PluginUiPreviewTest {
    /** A duplicate window laid out on its first question, as the person would see it open. */
    private fun render(dialog: DuplicateConflictDialog, outDir: File, name: String) {
        assumeTrue(dialog.prepare(), "$name: nothing to ask in the preview data")
        dialog.show()
        dialog.grab().save(File(outDir, name).path) shouldBe true
        dialog.hide()
    }

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `renders the plugin screens to PNG files`() {
        val outDir = System.getProperty("kalita.ui.preview")?.let(::File)
        assumeTrue(outDir != null, "set -Dkalita.ui.preview=<dir> to render")
        outDir!!.mkdirs()
        QApplication.initialize(arrayOf("preview", "-platform", "offscreen"))
        try {
            val settings = AppSettings(tempDir.resolve("config"))
            val ctrl = AppController(settings, NoopSecretStore, externalPluginsDirectory = null)
            ctrl.openDatabase(createDemoFixture(tempDir.resolve("Data.mdb").toFile(), operationCount = 3))
            ctrl.addCurrency("Динар", null)
            ctrl.addBudgetItem(null, "Расход")
            var dataset = (ctrl.state.value as AppState.Ready).dataset
            val rsd = dataset.currencies.single { it.name == "Динар" }.id
            val card = dataset.accounts.single { it.name == "Карта" }.id
            val cash = dataset.accounts.single { it.name == "Кошелёк" }.id
            val expense = dataset.operationTypes.first { it.kind == kalita.core.OperationKind.Expense }.id
            val item = dataset.budgetItems.single { it.name == "Расход" }.id
            ctrl.addOperation(OperationDraft(LocalDate.of(2026, 11, 8), BigDecimal("1650.00"), rsd, item, expense, "чек", null, card, null))
            ctrl.addOperation(OperationDraft(LocalDate.of(2026, 11, 3), BigDecimal("700.00"), rsd, item, expense, "ошибочно наличными", null, cash, null))
            ctrl.addOperation(OperationDraft(LocalDate.of(2026, 11, 2), BigDecimal("55.00"), rsd, item, expense, "кофе", null, card, null))
            dataset = (ctrl.state.value as AppState.Ready).dataset

            val transactions = ctrl.readStatement("import-apibank", File(javaClass.getResource("/statement-text.xls")!!.toURI())).getOrThrow()
            val report = ctrl.reconcile(transactions, card, rsd)
            val importDialog = StatementImportDialog(null, dataset, report, card, "Карта · RSD")
            importDialog.show()
            importDialog.grab().save(File(outDir, "import-dialog.png").path) shouldBe true

            val plugins = PluginsDialog(null, ctrl.plugins) {}
            plugins.show()
            plugins.grab().save(File(outDir, "plugins-dialog.png").path) shouldBe true

            val backup = ctrl.plugins.entry("backup")!!
            val settingsDialog = PluginSettingsDialog(null, ctrl.plugins, backup)
            settingsDialog.show()
            settingsDialog.grab().save(File(outDir, "backup-settings.png").path) shouldBe true

            val mapping = BankMappingDialog(null, dataset, ctrl.bankMappings()!!, listOf("OLEG EXAMPLE"), listOf("RSD", "EUR"), requireAll = true)
            mapping.show()
            mapping.grab().save(File(outDir, "bank-mapping.png").path) shouldBe true

            ctrl.categoryRules()!!.add(kalita.plugin.reconcile.CategoryRule(kalita.plugin.reconcile.CategoryRule.Field.MERCHANT, kalita.plugin.reconcile.CategoryRule.Match.CONTAINS, "maxi", item, null))
            ctrl.categoryRules()!!.add(kalita.plugin.reconcile.CategoryRule(kalita.plugin.reconcile.CategoryRule.Field.MCC, kalita.plugin.reconcile.CategoryRule.Match.EQUALS, "4814", item, null))
            val rulesDialog = CategoryRulesDialog(null, dataset, ctrl.categoryRules()!!)
            rulesDialog.show()
            rulesDialog.grab().save(File(outDir, "category-rules.png").path) shouldBe true

            // The receipt review window (§12.18): an agent's guess with one line the person will fix.
            ctrl.addBudgetItem(item, "Продукты")
            ctrl.addBudgetItem(item, "Кафе")
            dataset = (ctrl.state.value as AppState.Ready).dataset
            val food = dataset.budgetItems.single { it.name == "Продукты" }.id
            val receipt = kalita.agent.api.ReceiptProposalStore(kalita.storage.local.defaultDataDirectory(tempDir.resolve("Data.mdb").toFile())).add(
                kalita.agent.api.ReceiptProposal(
                    "preview", java.time.Instant.now(), "agent:preview", "r", "Maxi 123, Beograd", LocalDate.of(2026, 11, 9), rsd, card,
                    BigDecimal("1650.00"), "Распознано с фото; кофе не уверен", null,
                    listOf(
                        kalita.agent.api.ReceiptLine("Молоко 3.2% 1л", BigDecimal("160.00"), food),
                        kalita.agent.api.ReceiptLine("Хлеб", BigDecimal("90.00"), food),
                        kalita.agent.api.ReceiptLine("Кофе капучино", BigDecimal("1300.00"), food),
                    ),
                    "pending", null,
                ),
            )
            val receiptDialog = ReceiptReviewDialog(null, ctrl, receipt)
            receiptDialog.show()
            receiptDialog.grab().save(File(outDir, "receipt-dialog.png").path) shouldBe true

            val rateDialog = RateLoadDialog(null, ctrl, LocalDate.of(2026, 11, 15))
            rateDialog.show()
            rateDialog.grab().save(File(outDir, "rate-load-dialog.png").path) shouldBe true

            val currencyDialog = CurrencyEditDialog(null, "Сербский динар", "") { _, _ -> kalita.plugin.host.RateLookup.Unavailable("") }
            currencyDialog.show()
            currencyDialog.grab().save(File(outDir, "currency-add-dialog.png").path) shouldBe true

            // The duplicate control (dev_plan.md «Контроль дублей»). The receipt's first two lines are
            // already in the journal verbatim, the first of them without its comment.
            val receiptDate = LocalDate.of(2026, 11, 9)
            ctrl.addOperation(OperationDraft(receiptDate, BigDecimal("160.00"), rsd, food, expense, null, null, card, null))
            ctrl.addOperation(OperationDraft(receiptDate, BigDecimal("90.00"), rsd, food, expense, "Хлеб", null, card, null))
            dataset = (ctrl.state.value as AppState.Ready).dataset
            val receiptModel = kalita.agent.api.ReceiptReviewModel(ctrl.pendingReceipts().single(), dataset).also { it.mergeByItem = false }
            val receiptCandidates = receiptModel.duplicateCandidates()
            val receiptSession = DuplicateSession(
                receiptCandidates,
                DuplicateControl.check(dataset, receiptCandidates, DuplicateSource.RECEIPT, sumTotal = true),
                DuplicateSource.RECEIPT,
            )
            render(DuplicateConflictDialog(null, dataset, receiptSession), outDir, "duplicate-conflict-receipt.png")

            // A taxi the agent drafted from the chat, entered by hand the same day from cash and without a comment.
            ctrl.addOperation(OperationDraft(LocalDate.of(2026, 11, 12), BigDecimal("420.00"), rsd, food, expense, null, null, cash, null))
            dataset = (ctrl.state.value as AppState.Ready).dataset
            val drafts = AgentSession.open(tempDir.resolve("Data.mdb").toFile()).use { agent ->
                AddOperationsTool(agent).execute(
                    drafts = listOf(
                        OperationDraft(LocalDate.of(2026, 11, 12), BigDecimal("420.00"), rsd, food, expense, "Такси, Белград", null, card, null),
                        OperationDraft(LocalDate.of(2026, 11, 12), BigDecimal("300.00"), rsd, food, expense, "Обед", null, card, null),
                    ),
                    mode = WriteMode.Draft,
                    clientRequestId = UUID.randomUUID().toString(),
                    device = "agent:claude-desktop",
                ).getValue("inbox").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
            }
            val taxi = DuplicateCandidate(Strings.INBOX_DRAFT, ctrl.agentInboxDraft(drafts[0])!!)
            render(
                DuplicateConflictDialog(
                    null, dataset,
                    DuplicateSession(listOf(taxi), ctrl.agentInboxDuplicateReport(drafts[0])!!, DuplicateSource.INBOX),
                ),
                outDir,
                "duplicate-conflict-inbox.png",
            )

            val inbox = InboxDialog(null, ctrl)
            inbox.show()
            inbox.grab().save(File(outDir, "inbox-dialog.png").path) shouldBe true
            inbox.hide()

            val duplicateSettings = DuplicateSettingsDialog(ctrl, null)
            duplicateSettings.show()
            duplicateSettings.grab().save(File(outDir, "duplicate-settings.png").path) shouldBe true

            // For the period check: the rest of the receipt's lines against one bank-style line, and a repeated coffee.
            ctrl.addOperation(OperationDraft(receiptDate, BigDecimal("1300.00"), rsd, food, expense, "Кофе капучино", null, card, null))
            ctrl.addOperation(OperationDraft(LocalDate.of(2026, 11, 10), BigDecimal("1550.00"), rsd, food, expense, "MAXI 123, BEOGRAD", null, card, null))
            ctrl.addOperation(OperationDraft(LocalDate.of(2026, 11, 2), BigDecimal("55.00"), rsd, food, expense, null, null, cash, null))
            val scan = DuplicateScanDialog(ctrl, null)
            scan.show()
            scan.grab().save(File(outDir, "duplicate-scan.png").path) shouldBe true
            ctrl.closeDatabase()
        } finally {
            QApplication.shutdown()
        }
    }
}
