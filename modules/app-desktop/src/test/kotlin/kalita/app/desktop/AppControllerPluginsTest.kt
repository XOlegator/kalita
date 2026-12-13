// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.core.OperationDraft
import kalita.platform.NoopSecretStore
import kalita.plugin.reconcile.CategoryRule
import kalita.plugin.reconcile.Decision
import kalita.plugin.reconcile.LinkKind
import kalita.plugin.reconcile.Proposal
import kalita.plugin.reconcile.ReconcileConfig
import kalita.plugin.reconcile.key
import kalita.presentation.AppStrings
import kalita.presentation.ImportUiStrings
import kalita.presentation.PluginMessages
import kalita.storage.api.SubmitResult
import kalita.storage.mdb.createDemoFixture
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.nio.file.Path
import java.time.LocalDate

/**
 * The desktop shell's plugin wiring (dev_plan.md §9.11, §11): built-in discovery, the close hook,
 * and the statement import pipeline without any Qt.
 */
class AppControllerPluginsTest {
    @TempDir
    lateinit var tempDir: Path

    private fun controller(): Pair<AppController, AppSettings> {
        val settings = AppSettings(tempDir.resolve("config"))
        return AppController(settings, NoopSecretStore, externalPluginsDirectory = null) to settings
    }

    private fun fixture(): File = createDemoFixture(tempDir.resolve("Data.mdb").toFile(), operationCount = 3)

    @Test
    fun `configured exchange tolerance controls controller proposals without writing to the database`() {
        val (ctrl, _) = controller()
        ctrl.openDatabase(fixture()).shouldBeInstanceOf<OpenResult.Success>()
        ctrl.addCurrency("RSD", null).shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl.addCurrency("EUR", null).shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl.addBudgetItem(null, "Расход").shouldBeInstanceOf<SubmitResult.Applied>()
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val rsd = dataset.currencies.single { it.name == "RSD" }.id
        val eur = dataset.currencies.single { it.name == "EUR" }.id
        val card = dataset.accounts.single { it.name == "Карта" }.id
        val expense = dataset.operationTypes.first { it.kind == kalita.core.OperationKind.Expense }.id
        val item = dataset.budgetItems.single { it.name == "Расход" }.id
        val date = LocalDate.of(2026, 11, 8)
        ctrl
            .applyRateLoad(
                kalita.plugin.host.RateLoadResult.Plan(
                    listOf(kalita.plugin.api.RateQuote(eur, date, BigDecimal("117.2"))),
                    emptyList(),
                    0,
                    emptyList(),
                ),
            ).shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl
            .addOperation(
                OperationDraft(date, BigDecimal("14"), eur, item, expense, "foreign", null, card, null),
            ).shouldBeInstanceOf<SubmitResult.Applied>()
        val tx =
            ctrl
                .readStatement(
                    "import-apibank",
                    File(javaClass.getResource("/statement-text.xls")!!.toURI()),
                ).getOrThrow()
                .first { it.amount.compareTo(BigDecimal("-1650")) == 0 }
        val before = (ctrl.state.value as AppState.Ready).dataset
        verifyToleranceReconciliation(ctrl, tx, card, rsd)
        (ctrl.state.value as AppState.Ready).dataset shouldBe before
        ctrl.closeDatabase()
    }

    private fun verifyToleranceReconciliation(
        ctrl: AppController,
        tx: kalita.plugin.api.BankTransaction,
        card: Long,
        rsd: Long,
    ) {
        ctrl
            .reconcile(listOf(tx), card, rsd)
            .proposals
            .single()
            .shouldBeInstanceOf<Proposal.Exact>()
        ctrl
            .reconcile(listOf(tx), card, rsd, ReconcileConfig(rateTolerance = 0.005))
            .proposals
            .single()
            .shouldBeInstanceOf<Proposal.New>()
        ctrl
            .reconcile(listOf(tx), card, rsd, ReconcileConfig(rateTolerance = 0.02))
            .proposals
            .single()
            .shouldBeInstanceOf<Proposal.Exact>()
        ctrl
            .reconcile(listOf(tx), card, rsd, ReconcileConfig(rateTolerance = -1.0))
            .proposals
            .single()
            .shouldBeInstanceOf<Proposal.New>()
    }

    @Test
    fun `built-in plugins are discovered, active and reachable through the registry`() {
        val (ctrl, _) = controller()

        ctrl.plugins.entries
            .filter { it.active }
            .map { it.descriptor.id } shouldContainAll
            listOf("backup", "import-apibank", "import-statement", "rates-cbr")
        ctrl.statementImporters().map { it.first.id }.sorted() shouldBe listOf("import-apibank", "import-statement")
        ctrl.plugins.actions().map { it.second.id } shouldBe listOf("backup-now")
        ctrl.databaseContext() shouldBe null
    }

    @Test
    fun `the rate source is offered and a load is refused without a source or a database`() {
        val (ctrl, _) = controller()
        val day = LocalDate.of(2026, 11, 15)

        ctrl.rateSources().map { it.first.id } shouldBe listOf("rates-cbr")
        ctrl
            .planRateLoad(
                "rates-cbr",
                day,
                day,
            ).shouldBeInstanceOf<kalita.plugin.host.RateLoadResult.Refused>()
            .reason shouldBe
            AppStrings.NO_DATABASE_OPEN
        ctrl.planRateLoad("no-such-source", day, day).shouldBeInstanceOf<kalita.plugin.host.RateLoadResult.Refused>()

        // An applied plan lands in `Course` as one change.
        ctrl.openDatabase(fixture()).shouldBeInstanceOf<OpenResult.Success>()
        ctrl.addCurrency("RSD", null).shouldBeInstanceOf<SubmitResult.Applied>()
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val currency = dataset.currencies.single { it.name == "RSD" }.id
        val before = dataset.rates.size
        val plan =
            kalita.plugin.host.RateLoadResult.Plan(
                listOf(kalita.plugin.api.RateQuote(currency, day, BigDecimal("0.772483"))),
                emptyList(),
                0,
                emptyList(),
            )
        ctrl.applyRateLoad(plan).shouldBeInstanceOf<SubmitResult.Applied>()
        val after = (ctrl.state.value as AppState.Ready).dataset.rates
        after shouldHaveSize before + 1
        after.single { it.date == day && it.currencyId == currency }.value shouldBe 0.772483
        ctrl.closeDatabase()
    }

    @Test
    fun `closing the database runs the backup hook when enabled and reports its failure as a warning`() {
        val (ctrl, _) = controller()
        val target = tempDir.resolve("copies").toFile()
        ctrl.plugins
            .updateSettings(
                "backup",
                mapOf("backupOnClose" to true, "directory" to target.path, "keep" to 2.0),
            ).shouldBeEmpty()
        val db = fixture()

        ctrl.openDatabase(db).shouldBeInstanceOf<OpenResult.Success>()
        ctrl.databaseContext()!!.file shouldBe db
        ctrl.closeDatabase()

        val copies = target.list()!!.filter { it.startsWith("Data-") && it.endsWith(".mdb") }
        copies shouldHaveSize 1
        File(target, copies[0]).length() shouldBe db.length()
        ctrl.consumeWarnings().shouldBeEmpty()

        // A folder that cannot be created turns into a warning, never an exception out of close.
        val blocker = tempDir.resolve("blocker").toFile().apply { writeText("x") }
        ctrl.plugins
            .updateSettings(
                "backup",
                mapOf("backupOnClose" to true, "directory" to blocker.path, "keep" to 2.0),
            ).shouldBeEmpty()
        ctrl.openDatabase(db)
        ctrl.closeDatabase()
        ctrl.consumeWarnings().single().startsWith("${PluginMessages.BACKUP_NAME}:") shouldBe true
        ctrl.consumeWarnings().shouldBeEmpty()
    }

    @Test
    fun `disabled backup plugin leaves close alone`() {
        val (ctrl, _) = controller()
        ctrl.plugins.setEnabled("backup", false)
        val db = fixture()
        ctrl.openDatabase(db)
        ctrl.closeDatabase()
        db.parentFile.list()!!.none { it.startsWith("Data-") } shouldBe true
    }

    @Test
    fun `statement import end to end - read, map, reconcile, apply, and a second run is idempotent`() {
        val (ctrl, _) = controller()
        ctrl.openDatabase(fixture()).shouldBeInstanceOf<OpenResult.Success>()
        // The demo fixture has accounts and types but no currency or budget items — add what the import needs.
        ctrl.addCurrency("Динар", null).shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl.addBudgetItem(null, "Расход").shouldBeInstanceOf<SubmitResult.Applied>()
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val rsd = dataset.currencies.single { it.name == "Динар" }.id
        val card = dataset.accounts.single { it.name == "Карта" }.id
        val item = dataset.budgetItems.single { it.name == "Расход" }.id
        seedStatementImportOperations(ctrl, dataset)

        val statement = File(javaClass.getResource("/statement-text.xls")!!.toURI())
        val transactions = ctrl.readStatement("import-apibank", statement).getOrThrow()
        transactions shouldHaveSize 6
        transactions.map { it.bankAccount }.toSet() shouldBe setOf("IVAN TESTOV")

        val mappings = ctrl.bankMappings()!!
        mappings.setAccount("IVAN TESTOV", card)
        mappings.setCurrency("RSD", rsd)

        val report = ctrl.reconcile(transactions, card, rsd)
        verifyReconciliationProposals(report, card)
        applyFirstStatementDecisions(ctrl, report, card, item)

        val after = (ctrl.state.value as AppState.Ready).dataset
        val created = after.operations.single { it.comment == "MAXI 123, BEOGRAD" && !it.deleted }
        created.accountFrom shouldBe card
        created.amount!!.compareTo(BigDecimal("1650")) shouldBe 0
        after.operations.single { it.comment == "ошибочно наличными" }.accountFrom shouldBe card
        ctrl
            .readHistory()
            .last()
            .changeSet.description shouldBe
            ImportUiStrings.importSummary(insertCount = 1, updateCount = 1, replacedCount = 0, supplementedCount = 0)

        val second = ctrl.reconcile(transactions, card, rsd)
        second.skippedAlreadyLinked shouldBe 4
        second.proposals
            .single()
            .shouldBeInstanceOf<Proposal.New>()
            .transaction.description shouldBe
            "ACME LTD, Mildenhall"
        second.notInBank.shouldBeEmpty()
        ctrl
            .reconLinks()!!
            .current()
            .values
            .map { it.kind }
            .toSet() shouldBe
            setOf(LinkKind.EXACT, LinkKind.CREATED, LinkKind.MANUAL, LinkKind.IGNORED)
    }

    private fun seedStatementImportOperations(
        ctrl: AppController,
        dataset: kalita.core.Dataset,
    ) {
        val rsd = dataset.currencies.single { it.name == "Динар" }.id
        val card = dataset.accounts.single { it.name == "Карта" }.id
        val cash = dataset.accounts.single { it.name == "Кошелёк" }.id
        val expense = dataset.operationTypes.first { it.kind == kalita.core.OperationKind.Expense }.id
        val item = dataset.budgetItems.single { it.name == "Расход" }.id
        ctrl
            .addOperation(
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
            ).shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl
            .addOperation(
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
            ).shouldBeInstanceOf<SubmitResult.Applied>()
    }

    private fun verifyReconciliationProposals(
        report: kalita.plugin.reconcile.ReconciliationReport,
        card: Long,
    ) {
        report.skippedPending shouldBe 1
        report.exact shouldHaveSize 1
        report.exact
            .single()
            .operation.comment shouldBe "чек"
        report.new shouldHaveSize 4
        report.new
            .single { it.transaction.description.startsWith("Yettel") }
            .similarElsewhere
            .single()
            .comment shouldBe
            "ошибочно наличными"
        val income = report.new.single { it.transaction.amount.signum() > 0 }
        income.draft.accountTo shouldBe card
        income.draft.accountFrom shouldBe null
    }

    private fun applyFirstStatementDecisions(
        ctrl: AppController,
        report: kalita.plugin.reconcile.ReconciliationReport,
        card: Long,
        item: Long,
    ) {
        val maxi2 = report.new.single { it.transaction.description.startsWith("MAXI") }
        val yettel = report.new.single { it.transaction.description.startsWith("Yettel") }
        ctrl.applyImport(listOf(Decision.Create(maxi2, maxi2.draft)), card).shouldBeInstanceOf<SubmitResult.Failed>()
        val decisions =
            listOf(
                Decision.Link(report.exact.single(), listOf(report.exact.single().operation), LinkKind.EXACT),
                Decision.Create(maxi2, maxi2.draft.copy(budgetItemId = item)),
                Decision.MoveToAccount(yettel, yettel.similarElsewhere.single()),
                Decision.Ignore(report.new.single { it.transaction.description.startsWith("Konverzijska") }),
            )
        ctrl.applyImport(decisions, card).shouldBeInstanceOf<SubmitResult.Applied>()
    }

    @Test
    fun `a user rule next to the database categorizes new bank lines ahead of history`() {
        val (ctrl, _) = controller()
        ctrl.openDatabase(fixture()).shouldBeInstanceOf<OpenResult.Success>()
        ctrl.categoryRules().shouldNotBeNull()
        ctrl.addCurrency("Динар", null).shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl.addBudgetItem(null, "Расход").shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl.addCounterparty("Связь").shouldBeInstanceOf<SubmitResult.Applied>()
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val rsd = dataset.currencies.single { it.name == "Динар" }.id
        val card = dataset.accounts.single { it.name == "Карта" }.id
        val item = dataset.budgetItems.single { it.name == "Расход" }.id
        val who = dataset.counterparties.single { it.name == "Связь" }.id
        ctrl.categoryRules()!!.add(
            CategoryRule(CategoryRule.Field.MERCHANT, CategoryRule.Match.STARTS_WITH, "yettel", item, who),
        )

        val transactions =
            ctrl
                .readStatement(
                    "import-apibank",
                    File(javaClass.getResource("/statement-text.xls")!!.toURI()),
                ).getOrThrow()
        val report = ctrl.reconcile(transactions, card, rsd)

        val yettel = report.new.single { it.transaction.description.startsWith("Yettel") }
        yettel.draft.budgetItemId shouldBe item
        yettel.draft.counterpartyId shouldBe who
        val maxi = report.new.filter { it.transaction.description.startsWith("MAXI") }
        maxi shouldHaveSize 2
        maxi.forEach { it.draft.counterpartyId shouldBe null }
    }

    @Test
    fun `import on a read-only or closed database fails cleanly`() {
        val (ctrl, _) = controller()
        ctrl.applyImport(emptyList(), 1).shouldBeInstanceOf<SubmitResult.Failed>()
        ctrl.readStatement("nope", File("x.xls")).isFailure shouldBe true
        ctrl.reconcile(emptyList(), 1, 1).proposals.shouldBeEmpty()
    }

    @Test
    fun `inbox survives reopening and removes only successfully linked decisions`() {
        val (ctrl, _) = controller()
        val db = fixture()
        ctrl.openDatabase(db).shouldBeInstanceOf<OpenResult.Success>()
        ctrl.addCurrency("RSD", null).shouldBeInstanceOf<SubmitResult.Applied>()
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val account = dataset.accounts.single { it.name == "Карта" }.id
        val currency = dataset.currencies.single { it.name == "RSD" }.id
        val transactions =
            ctrl
                .readStatement(
                    "import-apibank",
                    File(javaClass.getResource("/statement-text.xls")!!.toURI()),
                ).getOrThrow()
        ctrl.enqueueStatement(transactions)
        ctrl.enqueueStatement(transactions)
        ctrl.pendingStatements() shouldHaveSize 5
        ctrl.closeDatabase()
        ctrl.openDatabase(db).shouldBeInstanceOf<OpenResult.Success>()
        val pending = ctrl.pendingStatements()
        pending shouldHaveSize 5
        val report = ctrl.reconcile(pending, account, currency)
        val first = report.new.first()
        ctrl.applyImport(listOf(Decision.Create(first, first.draft)), account).shouldBeInstanceOf<SubmitResult.Failed>()
        ctrl.pendingStatements() shouldBe pending
        val guard = kalita.plugin.reconcile.ImportGuard(ctrl.databaseContext()!!.dataDirectory)
        guard.begin() shouldBe true
        ctrl.applyImport(listOf(Decision.Ignore(first)), account).shouldBeInstanceOf<SubmitResult.Failed>()
        ctrl.pendingStatements() shouldBe pending
        guard.finish()
        ctrl.applyImport(listOf(Decision.Ignore(first)), account).shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl.applyImport(listOf(Decision.Ignore(first)), account).shouldBeInstanceOf<SubmitResult.Failed>()
        ctrl.pendingStatements() shouldHaveSize 4
        ctrl.enqueueStatement(transactions)
        ctrl.pendingStatements() shouldHaveSize 4
        ctrl.closeDatabase()
    }

    @Test
    fun `interrupted link-only import is recovered before retry`() {
        val (ctrl, _) = controller()
        ctrl.openDatabase(fixture()).shouldBeInstanceOf<OpenResult.Success>()
        ctrl.addCurrency("RSD", null).shouldBeInstanceOf<SubmitResult.Applied>()
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val account = dataset.accounts.single { it.name == "Карта" }.id
        val currency = dataset.currencies.single { it.name == "RSD" }.id
        val txs =
            ctrl
                .readStatement(
                    "import-apibank",
                    File(javaClass.getResource("/statement-text.xls")!!.toURI()),
                ).getOrThrow()
        ctrl.enqueueStatement(txs)
        val decision = Decision.Ignore(ctrl.reconcile(txs, account, currency).proposals.first())
        val builder =
            kalita.storage.api.ChangeSetBuilder(
                kalita.storage.api.DbSnapshot.EMPTY,
                kalita.core.AuditStamp(1, java.time.LocalDateTime.now()),
                "desktop",
            )
        val prepared =
            kalita.plugin.reconcile.ReconcileWriter
                .prepare(builder, listOf(decision), account)
        val guard = kalita.plugin.reconcile.ImportGuard(ctrl.databaseContext()!!.dataDirectory)
        guard.begin(prepared, null, java.time.Instant.EPOCH, "desktop") shouldBe true
        guard.close()

        ctrl.applyImport(listOf(decision), account).shouldBeInstanceOf<SubmitResult.Failed>()
        ctrl.reconLinks()!!.linkedBankTransactions().contains(decision.proposal.transaction.key) shouldBe true
        ctrl.pendingStatements().size shouldBe 4
        ctrl.closeDatabase()
    }

    @Test
    fun `invalid inbox is reported and never overwritten`() {
        val (ctrl, _) = controller()
        ctrl.openDatabase(fixture()).shouldBeInstanceOf<OpenResult.Success>()
        val file = File(ctrl.databaseContext()!!.dataDirectory, "bank-inbox.json")
        file.parentFile.mkdirs()
        file.writeText("invalid")
        shouldThrowAny { ctrl.pendingStatements() }
        shouldThrowAny { ctrl.enqueueStatement(emptyList()) }
        file.readText() shouldBe "invalid"
        ctrl.closeDatabase()
    }
}
