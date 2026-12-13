// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.plugin.api.BankTransaction
import kalita.plugin.reconcile.BankMappingStore
import kalita.plugin.reconcile.CategoryRule
import kalita.plugin.reconcile.Decision
import kalita.plugin.reconcile.LinkKind
import kalita.plugin.reconcile.Proposal
import kalita.plugin.reconcile.key
import kalita.plugin.statement.CsvColumns
import kalita.plugin.statement.StatementFilePlugin
import kalita.storage.api.SubmitResult
import kalita.storage.local.defaultDataDirectory
import kalita.storage.mdb.createDemoFixture
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class StatementImportTest {
    @Test
    fun `rate tolerance accepts percentages and rejects invalid input`() {
        rateTolerancePercent("1") shouldBe 0.01
        rateTolerancePercent("0,5") shouldBe 0.005
        rateTolerancePercent("0") shouldBe 0.0
        rateTolerancePercent("100") shouldBe 1.0
        listOf("", "-1", "101", "NaN", "Infinity", "text").forEach { rateTolerancePercent(it) shouldBe null }
    }

    @Test
    fun `interrupted link-only import is recovered before retry`(
        @TempDir dir: Path,
    ) = runBlocking {
        val fixture = createDemoFixture(dir.resolve("picked.mdb").toFile(), operationCount = 1)
        val privateDir = dir.resolve("private").toFile().apply { mkdirs() }
        val controller = AndroidAppController(privateDir)
        fixture.inputStream().use { controller.importAndOpen(it) }
        val txs =
            StatementFilePlugin().importCsv(
                "x;y\n2026-02-01;-45".toByteArray(),
                "test.csv",
                1,
                CsvColumns(date = 0, amount = 1),
            )
        controller.queueStatement(txs)
        val decision = Decision.Ignore(controller.reconcile(txs, 1, 1).proposals.single())
        val builder =
            kalita.storage.api.ChangeSetBuilder(
                kalita.storage.api.DbSnapshot.EMPTY,
                kalita.core.AuditStamp(1, java.time.LocalDateTime.now()),
                "android",
            )
        val prepared =
            kalita.plugin.reconcile.ReconcileWriter
                .prepare(builder, listOf(decision), 1)
        val guard = kalita.plugin.reconcile.ImportGuard(defaultDataDirectory(privateDir.resolve("Data.mdb")))
        guard.begin(prepared, null, java.time.Instant.EPOCH, "android") shouldBe true
        guard.close()

        controller.applyImport(listOf(decision), 1).shouldBeInstanceOf<SubmitResult.Failed>()
        controller.pendingStatements() shouldBe emptyList()
        controller.reconcile(txs, 1, 1).skippedAlreadyLinked shouldBe 1
        controller.closeDatabase()
    }

    @Test
    fun `queued statements survive restart and only decided rows are removed`(
        @TempDir dir: Path,
    ) = runBlocking {
        val fixture = createDemoFixture(dir.resolve("picked.mdb").toFile(), operationCount = 1)
        val privateDir = dir.resolve("private").toFile().apply { mkdirs() }
        val first = AndroidAppController(privateDir)
        fixture.inputStream().use { first.importAndOpen(it) }
        val txs =
            StatementFilePlugin().importCsv(
                "x;y\n2026-02-01;-45\n2026-02-02;-46".toByteArray(),
                "test.csv",
                1,
                CsvColumns(date = 0, amount = 1),
            )
        first.queueStatement(
            txs + txs.first().copy(externalId = "pending", status = BankTransaction.Status.Pending),
        ) shouldBe
            txs
        first.closeDatabase()
        val second = AndroidAppController(privateDir)
        second.openIfExists()
        second.pendingStatements() shouldBe txs
        val report = second.reconcile(second.pendingStatements(), 1, 1)
        val guard = kalita.plugin.reconcile.ImportGuard(defaultDataDirectory(privateDir.resolve("Data.mdb")))
        guard.begin() shouldBe true
        second
            .applyImport(
                listOf(Decision.Ignore(report.proposals.first())),
                1,
            ).shouldBeInstanceOf<SubmitResult.Failed>()
        second.pendingStatements() shouldBe txs
        guard.finish()
        second
            .applyImport(
                listOf(Decision.Ignore(report.proposals.first())),
                1,
            ).shouldBeInstanceOf<SubmitResult.Applied>()
        second
            .applyImport(
                listOf(Decision.Ignore(report.proposals.first())),
                1,
            ).shouldBeInstanceOf<SubmitResult.Failed>()
        second.pendingStatements() shouldBe listOf(txs[1])
        second.queueStatement(txs) shouldBe listOf(txs[1])
        second.closeDatabase()
    }

    @Test
    fun `corrupt inbox is reported and never overwritten`(
        @TempDir dir: Path,
    ) {
        val fixture = createDemoFixture(dir.resolve("picked.mdb").toFile(), operationCount = 1)
        val privateDir = dir.resolve("private").toFile().apply { mkdirs() }
        val controller = AndroidAppController(privateDir)
        fixture.inputStream().use { controller.importAndOpen(it) }
        val inbox = defaultDataDirectory(privateDir.resolve("Data.mdb")).resolve("bank-inbox.json")
        inbox.parentFile!!.mkdirs()
        inbox.writeText("invalid")
        shouldThrowAny { controller.pendingStatements() }
        shouldThrowAny { controller.queueStatement(emptyList()) }
        inbox.readText() shouldBe "invalid"
        controller.closeDatabase()
    }

    @Test
    fun `mapping edits persist changes and removals without touching other keys`(
        @TempDir dir: Path,
    ) {
        val store = BankMappingStore(dir.toFile())
        store.setAccount("bank1", 1)
        store.setAccount("bank2", 99)
        store.setCurrency("EUR", 2)
        store.setCurrency("USD", 3)
        val original = store.read()
        val accounts = mapOf("bank1" to 4L, "bank2" to 99L)
        val currencies = mapOf("EUR" to null, "USD" to 5L)
        store.read() shouldBe original
        saveBankMappings(store, original, accounts, currencies)
        BankMappingStore(dir.toFile()).read() shouldBe
            BankMappingStore.Mappings(
                mapOf("bank1" to 4L, "bank2" to 99L),
                mapOf("USD" to 5L),
            )
    }

    @Test
    fun `manual CSV mapping and ignored transactions survive reimport`(
        @TempDir dir: Path,
    ) = runBlocking {
        val fixture = createDemoFixture(dir.resolve("picked.mdb").toFile(), operationCount = 1)
        val controller = AndroidAppController(dir.resolve("private").toFile().apply { mkdirs() })
        fixture.inputStream().use { controller.importAndOpen(it) }
        val plugin = StatementFilePlugin()
        val bytes = "when;value;note\n2026-02-01;-45;Shop\n".toByteArray()
        val preview = plugin.previewCsv(bytes)
        preview.suggestedColumns shouldBe null
        val transactions = plugin.importCsv(bytes, "test.csv", 1, CsvColumns(date = 0, amount = 1, description = 2))
        val rule = CategoryRule(CategoryRule.Field.MERCHANT, CategoryRule.Match.CONTAINS, "Shop", 1, null)
        controller.categoryRules()!!.write(listOf(rule))
        controller.categoryRules()!!.read() shouldBe listOf(rule)
        val report = controller.reconcile(transactions, 1, 1)
        report.proposals.size shouldBe 1
        controller
            .applyImport(
                listOf(Decision.Ignore(report.proposals.single())),
                1,
            ).shouldBeInstanceOf<SubmitResult.Applied>()
        val repeated = controller.reconcile(transactions, 1, 1)
        repeated.proposals.size shouldBe 0
        repeated.skippedAlreadyLinked shouldBe 1
        controller.closeDatabase()
    }

    @Test
    fun `import without an open database fails`(
        @TempDir dir: Path,
    ) {
        AndroidAppController(dir.toFile()).applyImport(emptyList(), 1).shouldBeInstanceOf<SubmitResult.Failed>()
    }

    @Test
    fun `same operation cannot be linked twice`(
        @TempDir dir: Path,
    ) {
        val fixture = createDemoFixture(dir.resolve("picked.mdb").toFile(), operationCount = 1)
        val controller = AndroidAppController(dir.resolve("private").toFile().apply { mkdirs() })
        fixture.inputStream().use { controller.importAndOpen(it) }
        val operation = (controller.state.value as AndroidAppState.Ready).dataset.operations.first()
        val plugin = StatementFilePlugin()
        val txs =
            plugin.importCsv(
                "x;y\n2026-02-01;-45\n2026-02-02;-45".toByteArray(),
                "test.csv",
                1,
                CsvColumns(date = 0, amount = 1),
            )
        val decisions =
            txs.map { tx ->
                Decision.Link(Proposal.Exact(tx, operation, emptyList()), listOf(operation), LinkKind.MANUAL)
            }
        controller.applyImport(decisions, 1).shouldBeInstanceOf<SubmitResult.Failed>()
        controller.closeDatabase()
    }

    @Test
    fun `queueStatement writes unified inbox drafts with mappings and rules and approval records link`(
        @TempDir dir: Path,
    ) {
        val fixture = createDemoFixture(dir.resolve("picked.mdb").toFile(), operationCount = 1)
        val privateDir = dir.resolve("private").toFile().apply { mkdirs() }
        val controller = AndroidAppController(privateDir)
        fixture.inputStream().use { controller.importAndOpen(it) }
        controller.addCurrency("RUB", null)
        controller.addBudgetItem(null, "Еда")
        val dataset = (controller.state.value as AndroidAppState.Ready).dataset
        val account = dataset.accounts.first { !it.deleted }
        val currency = dataset.currencies.first { !it.deleted }
        val budgetItem = dataset.budgetItems.first { !it.deleted }
        controller.bankMappings()!!.setAccount("ACC", account.id)
        controller.bankMappings()!!.setCurrency(currency.name.orEmpty(), currency.id)
        controller.categoryRules()!!.write(
            listOf(
                CategoryRule(CategoryRule.Field.DESCRIPTION, CategoryRule.Match.CONTAINS, "Lidl", budgetItem.id, null),
            ),
        )
        val tx =
            BankTransaction(
                source = "csv",
                externalId = "u2-1",
                bankAccount = "ACC",
                postedAt = java.time.LocalDate.of(2026, 2, 10),
                operationAt = null,
                amount = java.math.BigDecimal("-75.00"),
                currency = currency.name.orEmpty(),
                description = "Lidl market",
                status = BankTransaction.Status.Posted,
            )
        controller.queueStatement(listOf(tx)) shouldBe listOf(tx)
        val inbox =
            controller.agentInbox().first["entries"]!!.let {
                (it as kotlinx.serialization.json.JsonArray)
            }
        inbox.size shouldBe 1
        val id =
            (inbox.single() as kotlinx.serialization.json.JsonObject)["id"]!!.let {
                (it as kotlinx.serialization.json.JsonPrimitive).content
            }
        controller.agentInboxDraft(id)!!.budgetItemId shouldBe budgetItem.id
        controller.agentInboxDraft(id)!!.accountFrom shouldBe account.id
        controller.processAgentInbox(id, "approve")["ok"].toString() shouldBe "true"
        controller.pendingStatements() shouldBe emptyList()
        controller
            .reconLinks()!!
            .current()
            .getValue(tx.key)
            .kind shouldBe LinkKind.CREATED
        controller.closeDatabase()
    }
}
