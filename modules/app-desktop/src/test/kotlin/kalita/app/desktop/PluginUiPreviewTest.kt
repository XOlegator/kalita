// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.qt.widgets.QApplication
import kalita.agent.api.AddOperationsRequest
import kalita.agent.api.AddOperationsTool
import kalita.agent.api.AgentSession
import kalita.agent.api.WriteMode
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateControl
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.OperationDraft
import kalita.platform.NoopSecretStore
import kalita.presentation.Strings
import kalita.storage.mdb.createDemoFixture
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.nio.file.Path
import java.time.LocalDate
import java.util.UUID

/**
 * Opt-in rendering check of the plugin screens (dev_plan.md §9.11, §11.4) under Qt's offscreen
 * platform: `-Dkalita.ui.preview=/some/dir` makes it build the real dialogs over a real fixture
 * database and save each one as a PNG there — a way to eyeball layouts without a display, the
 * same trick `--self-test` uses for the main window. Skipped (not failed) without the property.
 */
class PluginUiPreviewTest {
    /** A duplicate window laid out on its first question, as the person would see it open. */
    private fun render(
        dialog: DuplicateConflictDialog,
        outDir: File,
        name: String,
    ) {
        assumeTrue(dialog.prepare(), "$name: nothing to ask in the preview data")
        dialog.show()
        dialog.grab().save(File(outDir, name).path) shouldBe true
        dialog.hide()
    }

    @TempDir
    lateinit var tempDir: Path

    private data class PreviewContext(
        val rsd: Long,
        val card: Long,
        val cash: Long,
        val expense: Long,
        val item: Long,
    )

    @Test
    fun `renders the plugin screens to PNG files`() {
        val outDir = System.getProperty("kalita.ui.preview")?.let(::File)
        assumeTrue(outDir != null, "set -Dkalita.ui.preview=<dir> to render")
        outDir!!.mkdirs()
        QApplication.initialize(arrayOf("preview", "-platform", "offscreen"))
        try {
            val ctrl =
                AppController(AppSettings(tempDir.resolve("config")), NoopSecretStore, externalPluginsDirectory = null)
            val ctx = seedPreviewFixture(ctrl)
            val dataset = (ctrl.state.value as AppState.Ready).dataset
            renderStatementAndPluginDialogs(ctrl, dataset, ctx, outDir)
            val food = renderReceiptAndCurrencyDialogs(ctrl, ctx, outDir)
            renderReceiptDuplicatesPreview(ctrl, ctx, food, outDir)
            renderInboxDuplicatesPreview(ctrl, ctx, food, outDir)
            InboxDialog(null, ctrl).also {
                it.show()
                it.grab().save(File(outDir, "inbox-dialog.png").path) shouldBe true
                it.hide()
            }
            DuplicateSettingsDialog(ctrl, null).also {
                it.show()
                it.grab().save(File(outDir, "duplicate-settings.png").path) shouldBe true
            }
            renderPeriodDuplicateScanPreview(ctrl, ctx, food, outDir)
            ctrl.closeDatabase()
        } finally {
            QApplication.shutdown()
        }
    }

    private fun renderReceiptDuplicatesPreview(
        ctrl: AppController,
        ctx: PreviewContext,
        food: Long,
        outDir: File,
    ) {
        val receiptDate = LocalDate.of(2026, 11, 9)
        ctrl.addOperation(
            OperationDraft(receiptDate, BigDecimal("160.00"), ctx.rsd, food, ctx.expense, null, null, ctx.card, null),
        )
        ctrl.addOperation(
            OperationDraft(receiptDate, BigDecimal("90.00"), ctx.rsd, food, ctx.expense, "Хлеб", null, ctx.card, null),
        )
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val receiptModel =
            kalita.agent.api
                .ReceiptReviewModel(
                    ctrl.pendingReceipts().single(),
                    dataset,
                ).also { it.mergeByItem = false }
        val receiptCandidates = receiptModel.duplicateCandidates()
        val receiptSession =
            DuplicateSession(
                receiptCandidates,
                DuplicateControl.check(dataset, receiptCandidates, sumTotal = true),
                DuplicateSource.RECEIPT,
            )
        render(DuplicateConflictDialog(null, dataset, receiptSession), outDir, "duplicate-conflict-receipt.png")
    }

    private fun renderInboxDuplicatesPreview(
        ctrl: AppController,
        ctx: PreviewContext,
        food: Long,
        outDir: File,
    ) {
        ctrl.addOperation(
            OperationDraft(
                LocalDate.of(2026, 11, 12),
                BigDecimal("420.00"),
                ctx.rsd,
                food,
                ctx.expense,
                null,
                null,
                ctx.cash,
                null,
            ),
        )
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val drafts = seedInboxPreviewDrafts(ctx, food)
        val taxi = DuplicateCandidate(Strings.INBOX_DRAFT, ctrl.agentInboxDraft(drafts[0])!!)
        render(
            DuplicateConflictDialog(
                null,
                dataset,
                DuplicateSession(listOf(taxi), ctrl.agentInboxDuplicateReport(drafts[0])!!, DuplicateSource.INBOX),
            ),
            outDir,
            "duplicate-conflict-inbox.png",
        )
    }

    private fun seedInboxPreviewDrafts(
        ctx: PreviewContext,
        food: Long,
    ): List<String> =
        AgentSession.open(tempDir.resolve("Data.mdb").toFile()).use { agent ->
            AddOperationsTool(agent)
                .execute(
                    AddOperationsRequest(
                        drafts =
                            listOf(
                                OperationDraft(
                                    LocalDate.of(2026, 11, 12),
                                    BigDecimal("420.00"),
                                    ctx.rsd,
                                    food,
                                    ctx.expense,
                                    "Такси, Белград",
                                    null,
                                    ctx.card,
                                    null,
                                ),
                                OperationDraft(
                                    LocalDate.of(2026, 11, 12),
                                    BigDecimal("300.00"),
                                    ctx.rsd,
                                    food,
                                    ctx.expense,
                                    "Обед",
                                    null,
                                    ctx.card,
                                    null,
                                ),
                            ),
                        mode = WriteMode.Draft,
                        clientRequestId = UUID.randomUUID().toString(),
                        device = "agent:claude-desktop",
                    ),
                ).getValue("inbox")
                .jsonArray
                .map {
                    it.jsonObject
                        .getValue("id")
                        .jsonPrimitive.content
                }
        }

    private fun seedPreviewFixture(ctrl: AppController): PreviewContext {
        ctrl.openDatabase(createDemoFixture(tempDir.resolve("Data.mdb").toFile(), operationCount = 3))
        ctrl.addCurrency("Динар", null)
        ctrl.addBudgetItem(null, "Расход")
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val rsd = dataset.currencies.single { it.name == "Динар" }.id
        val card = dataset.accounts.single { it.name == "Карта" }.id
        val cash = dataset.accounts.single { it.name == "Кошелёк" }.id
        val expense = dataset.operationTypes.first { it.kind == kalita.core.OperationKind.Expense }.id
        val item = dataset.budgetItems.single { it.name == "Расход" }.id
        ctrl.addOperation(
            OperationDraft(
                LocalDate.of(2026, 11, 8),
                BigDecimal("1650.00"),
                rsd,
                item,
                expense,
                "чек",
                null,
                card,
                null,
            ),
        )
        ctrl.addOperation(
            OperationDraft(
                LocalDate.of(2026, 11, 3),
                BigDecimal("700.00"),
                rsd,
                item,
                expense,
                "ошибочно наличными",
                null,
                cash,
                null,
            ),
        )
        ctrl.addOperation(
            OperationDraft(
                LocalDate.of(2026, 11, 2),
                BigDecimal("55.00"),
                rsd,
                item,
                expense,
                "кофе",
                null,
                card,
                null,
            ),
        )
        return PreviewContext(rsd, card, cash, expense, item)
    }

    private fun renderStatementAndPluginDialogs(
        ctrl: AppController,
        dataset: kalita.core.Dataset,
        ctx: PreviewContext,
        outDir: File,
    ) {
        val transactions =
            ctrl
                .readStatement("import-apibank", File(javaClass.getResource("/statement-text.xls")!!.toURI()))
                .getOrThrow()
        val report = ctrl.reconcile(transactions, ctx.card, ctx.rsd)
        val importDialog = StatementImportDialog(null, dataset, report, ctx.card, "Карта · RSD")
        importDialog.show()
        importDialog.grab().save(File(outDir, "import-dialog.png").path) shouldBe true

        val plugins = PluginsDialog(null, ctrl.plugins) {}
        plugins.show()
        plugins.grab().save(File(outDir, "plugins-dialog.png").path) shouldBe true

        val backup = ctrl.plugins.entry("backup")!!
        val settingsDialog = PluginSettingsDialog(null, ctrl.plugins, backup)
        settingsDialog.show()
        settingsDialog.grab().save(File(outDir, "backup-settings.png").path) shouldBe true

        val mapping =
            BankMappingDialog(
                null,
                dataset,
                ctrl.bankMappings()!!,
                listOf("OLEG EXAMPLE"),
                listOf("RSD", "EUR"),
                requireAll = true,
            )
        mapping.show()
        mapping.grab().save(File(outDir, "bank-mapping.png").path) shouldBe true

        ctrl.categoryRules()!!.add(
            kalita.plugin.reconcile.CategoryRule(
                kalita.plugin.reconcile.CategoryRule.Field.MERCHANT,
                kalita.plugin.reconcile.CategoryRule.Match.CONTAINS,
                "maxi",
                ctx.item,
                null,
            ),
        )
        ctrl.categoryRules()!!.add(
            kalita.plugin.reconcile.CategoryRule(
                kalita.plugin.reconcile.CategoryRule.Field.MCC,
                kalita.plugin.reconcile.CategoryRule.Match.EQUALS,
                "4814",
                ctx.item,
                null,
            ),
        )
        val rulesDialog = CategoryRulesDialog(null, dataset, ctrl.categoryRules()!!)
        rulesDialog.show()
        rulesDialog.grab().save(File(outDir, "category-rules.png").path) shouldBe true
    }

    private fun renderReceiptAndCurrencyDialogs(
        ctrl: AppController,
        ctx: PreviewContext,
        outDir: File,
    ): Long {
        ctrl.addBudgetItem(ctx.item, "Продукты")
        ctrl.addBudgetItem(ctx.item, "Кафе")
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val food = dataset.budgetItems.single { it.name == "Продукты" }.id
        val receipt =
            kalita.agent.api
                .ReceiptProposalStore(kalita.storage.local.defaultDataDirectory(tempDir.resolve("Data.mdb").toFile()))
                .add(
                    kalita.agent.api.ReceiptProposal(
                        "preview",
                        java.time.Instant.now(),
                        "agent:preview",
                        "r",
                        "Maxi 123, Beograd",
                        LocalDate.of(2026, 11, 9),
                        ctx.rsd,
                        ctx.card,
                        BigDecimal("1650.00"),
                        "Распознано с фото; кофе не уверен",
                        null,
                        listOf(
                            kalita.agent.api.ReceiptLine("Молоко 3.2% 1л", BigDecimal("160.00"), food),
                            kalita.agent.api.ReceiptLine("Хлеб", BigDecimal("90.00"), food),
                            kalita.agent.api.ReceiptLine("Кофе капучино", BigDecimal("1300.00"), food),
                        ),
                        "pending",
                        null,
                    ),
                )
        ReceiptReviewDialog(null, ctrl, receipt).also {
            it.show()
            it.grab().save(File(outDir, "receipt-dialog.png").path) shouldBe true
        }
        RateLoadDialog(null, ctrl, LocalDate.of(2026, 11, 15)).also {
            it.show()
            it.grab().save(File(outDir, "rate-load-dialog.png").path) shouldBe true
        }
        CurrencyEditDialog(null, "Сербский динар", "") { _, _ ->
            kalita.plugin.host.RateLookup
                .Unavailable("")
        }.also {
            it.show()
            it.grab().save(File(outDir, "currency-add-dialog.png").path) shouldBe true
        }
        return food
    }

    private fun renderPeriodDuplicateScanPreview(
        ctrl: AppController,
        ctx: PreviewContext,
        food: Long,
        outDir: File,
    ) {
        val receiptDate = LocalDate.of(2026, 11, 9)
        ctrl.addOperation(
            OperationDraft(
                receiptDate,
                BigDecimal("1300.00"),
                ctx.rsd,
                food,
                ctx.expense,
                "Кофе капучино",
                null,
                ctx.card,
                null,
            ),
        )
        ctrl.addOperation(
            OperationDraft(
                LocalDate.of(2026, 11, 10),
                BigDecimal("1550.00"),
                ctx.rsd,
                food,
                ctx.expense,
                "MAXI 123, BEOGRAD",
                null,
                ctx.card,
                null,
            ),
        )
        ctrl.addOperation(
            OperationDraft(
                LocalDate.of(2026, 11, 2),
                BigDecimal("55.00"),
                ctx.rsd,
                food,
                ctx.expense,
                null,
                null,
                ctx.cash,
                null,
            ),
        )
        val scan = DuplicateScanDialog(ctrl, null)
        scan.show()
        scan.grab().save(File(outDir, "duplicate-scan.png").path) shouldBe true
    }
}
