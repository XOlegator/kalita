// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.reconcile

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kalita.core.AuditStamp
import kalita.core.OperationDraft
import kalita.storage.api.ChangeSetBuilder
import kalita.storage.api.DbSnapshot
import kalita.storage.api.Op
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

class StoresAndWriterTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `bank mappings round-trip and can be cleared`() {
        val store = BankMappingStore(dir.toFile())
        store.accountFor("IVAN") shouldBe null

        store.setAccount("IVAN", CARD)
        store.setCurrency("rsd", RSD)
        store.setCurrency("EUR", EUR)

        BankMappingStore(dir.toFile()).accountFor("IVAN") shouldBe CARD
        store.currencyFor("RSD") shouldBe RSD
        store.read().currencies shouldBe mapOf("RSD" to RSD, "EUR" to EUR)
        store.setCurrency("EUR", null)
        store.read().currencies shouldBe mapOf("RSD" to RSD)
    }

    @Test
    fun `links are appended and the last line per bank transaction wins`() {
        val store = ReconLinkStore(dir.toFile())
        val at = Instant.parse("2026-11-11T10:00:00Z")
        store.append(
            listOf(
                ReconLink("apibank|a", listOf(1, 2), LinkKind.SUM, at, "desktop"),
                ReconLink("apibank|b", emptyList(), LinkKind.IGNORED, at, "desktop"),
            ),
        )
        store.append(listOf(ReconLink("apibank|a", listOf(3), LinkKind.MANUAL, at.plusSeconds(1), "desktop")))

        store.readAll() shouldHaveSize 3
        store.linkedBankTransactions() shouldBe setOf("apibank|a", "apibank|b")
        store.linkedRows() shouldBe setOf(3L)
        store.current().getValue("apibank|a").kind shouldBe LinkKind.MANUAL
    }

    @Test
    fun `invalid row identifiers fail closed`() {
        val file = dir.resolve("bank-links.jsonl").toFile()
        file.writeText(
            """{"bankTx":"bank|a","rows":[1,"bad"],"kind":"EXACT","at":"1970-01-01T00:00:00Z","device":"test"}""",
        )
        assertThrows<IllegalArgumentException> { ReconLinkStore(dir.toFile()).readAll() }
    }

    @Test
    fun `corrupt history cannot be extended`() {
        val file = dir.resolve("bank-links.jsonl").toFile()
        val original = """{"bankTx":"bank|unfinished"""
        file.writeText(original)
        val store = ReconLinkStore(dir.toFile())
        assertThrows<Exception> {
            store.append(listOf(ReconLink("bank|new", listOf(1), LinkKind.EXACT, Instant.EPOCH, "test")))
        }
        file.readText() shouldBe original
    }

    @Test
    fun `directory in place of link history is not treated as empty`() {
        dir.resolve("bank-links.jsonl").toFile().mkdir()
        assertThrows<Exception> { ReconLinkStore(dir.toFile()).readAll() }
    }

    @Test
    fun `append separates existing final line without newline`() {
        val store = ReconLinkStore(dir.toFile())
        val first = ReconLink("bank|a", listOf(1), LinkKind.EXACT, Instant.EPOCH, "test")
        val second = ReconLink("bank|b", listOf(2), LinkKind.EXACT, Instant.EPOCH, "test")
        store.append(listOf(first))
        val file = dir.resolve("bank-links.jsonl").toFile()
        file.writeText(file.readText().trimEnd('\n'))
        store.append(listOf(second))
        store.readAll() shouldBe listOf(first, second)
    }

    @Test
    fun `appending a batch replaces the file without changing an open snapshot`() {
        val store = ReconLinkStore(dir.toFile())
        val first = ReconLink("bank|a", listOf(1), LinkKind.EXACT, Instant.EPOCH, "test")
        val second = ReconLink("bank|b", listOf(2), LinkKind.EXACT, Instant.EPOCH, "test")
        store.append(listOf(first))
        val file = dir.resolve("bank-links.jsonl").toFile()
        val original = file.readText()

        file.inputStream().use { snapshot ->
            store.append(listOf(second))
            snapshot.readBytes().toString(Charsets.UTF_8) shouldBe original
        }
        store.readAll() shouldBe listOf(first, second)
    }

    @Test
    fun `failed batch leaves existing file intact and removes temporary file`() {
        val store = ReconLinkStore(dir.toFile())
        val first = ReconLink("bank|a", listOf(1), LinkKind.EXACT, Instant.EPOCH, "test")
        store.append(listOf(first))
        val file = dir.resolve("bank-links.jsonl").toFile()
        val original = file.readBytes().toList()
        val failing =
            object : AbstractList<ReconLink>() {
                override val size = 2

                override fun get(index: Int): ReconLink = if (index == 0) first else error("batch failure")
            }

        assertThrows<IllegalStateException> { store.append(failing) }
        file.readBytes().toList() shouldBe original
        store.readAll() shouldBe listOf(first)
        dir.toFile().listFiles()!!.map { it.name } shouldBe listOf("bank-links.jsonl")
    }

    @Test
    fun `the writer turns decisions into inserts, account moves and links`() =
        runTest {
            val ds = dataset(op(1, "2026-11-08", "1650", OpMeta(from = CASH)), op(2, "2026-11-09", "700"))
            val snapshot =
                DbSnapshot(
                    mapOf(
                        Table.Operations to
                            listOf(
                                mapOf("id" to 1L, "AccountFrom" to CASH, "AccountTo" to null, "del" to false),
                                mapOf("id" to 2L, "AccountFrom" to CARD, "AccountTo" to null, "del" to false),
                            ),
                    ),
                )
            val report =
                Reconciler(ds).reconcile(
                    listOf(
                        tx("a", "2026-11-09", "-1650.00"),
                        tx("b", "2026-11-09", "-700.00"),
                        tx("c", "2026-11-09", "-5.00"),
                        tx("d", "2026-11-09", "-6.00"),
                    ),
                    CARD,
                    RSD,
                    emptySet(),
                    emptySet(),
                )
            val new = report.new.first { it.transaction.externalId == "a" }
            val create = report.new.first { it.transaction.externalId == "c" }
            val draft = create.draft.copy(budgetItemId = 44, comment = "edited")
            val decisions =
                listOf(
                    Decision.MoveToAccount(new, new.similarElsewhere.single()),
                    Decision.Link(report.exact.single(), listOf(report.exact.single().operation), LinkKind.EXACT),
                    Decision.Create(create, draft),
                    Decision.Ignore(report.new.first { it.transaction.externalId == "d" }),
                )
            val builder = ChangeSetBuilder(snapshot, AuditStamp(1, LocalDateTime.of(2026, 11, 11, 12, 0)), "test")

            val prepared = ReconcileWriter.prepare(builder, decisions, CARD)
            val changeSet = builder.build("import")

            verifyPreparedOutcome(prepared, changeSet)
        }

    private fun verifyPreparedOutcome(
        prepared: ReconcileWriter.Prepared,
        changeSet: kalita.storage.api.ChangeSet,
    ) {
        prepared.insertCount shouldBe 1
        prepared.updateCount shouldBe 1
        prepared.isEmpty shouldBe false
        val insert = changeSet.ops.filterIsInstance<Op.Insert>().single()
        insert.values["Summa"] shouldBe BigDecimal("5.00")
        insert.values["Comment"] shouldBe "edited"
        insert.values["GroupBudget_ID"] shouldBe 44L
        insert.values["Date"] shouldBe LocalDate.parse("2026-11-09").atStartOfDay()
        val update = changeSet.ops.filterIsInstance<Op.Update>().single()
        update.fields.getValue("AccountFrom").new shouldBe CARD

        val links = prepared.links(mapOf(insert.tempKey to 99L), Instant.parse("2026-11-11T10:00:00Z"), "desktop")
        links.map { it.bankTx to it.kind } shouldBe
            listOf(
                "apibank|a" to LinkKind.MANUAL,
                "apibank|b" to LinkKind.EXACT,
                "apibank|d" to LinkKind.IGNORED,
                "apibank|c" to LinkKind.CREATED,
            )
        links.last().rows shouldBe listOf(99L)
        links.all { it.device == "desktop" } shouldBe true
        assertThrows<IllegalStateException> { prepared.links(mapOf(TempKey("nope") to 1L), Instant.EPOCH, "d") }
    }

    @Test
    fun `only links and ignores make an empty change set`() {
        val ds = dataset(op(2, "2026-11-09", "700"))
        val builder = ChangeSetBuilder(DbSnapshot.EMPTY, AuditStamp(1, LocalDateTime.of(2026, 11, 11, 12, 0)), "test")
        val proposal = Proposal.Exact(tx("b", "2026-11-09", "-700.00"), ds.operations[0], emptyList())
        val prepared =
            ReconcileWriter.prepare(
                builder,
                listOf(Decision.Link(proposal, listOf(ds.operations[0]), LinkKind.EXACT)),
                CARD,
            )
        prepared.isEmpty shouldBe true
        OperationDraft().date shouldBe null
    }

    @Test
    fun `all created operations must resolve before links are returned`() =
        runTest {
            val report =
                Reconciler(dataset()).reconcile(
                    listOf(tx("a", "2026-11-09", "-5.00"), tx("b", "2026-11-09", "-6.00")),
                    CARD,
                    RSD,
                    emptySet(),
                    emptySet(),
                )
            val builder =
                ChangeSetBuilder(DbSnapshot.EMPTY, AuditStamp(1, LocalDateTime.of(2026, 11, 11, 12, 0)), "test")
            val prepared = ReconcileWriter.prepare(builder, report.new.map { Decision.Create(it, it.draft) }, CARD)
            val keys =
                builder
                    .build("import")
                    .ops
                    .filterIsInstance<Op.Insert>()
                    .map { it.tempKey }

            assertThrows<IllegalStateException> { prepared.links(mapOf(keys[0] to 10L), Instant.EPOCH, "test") }
            prepared.links(mapOf(keys[0] to 10L, keys[1] to 11L), Instant.EPOCH, "test").map { it.rows } shouldBe
                listOf(listOf(10L), listOf(11L))
        }
}
