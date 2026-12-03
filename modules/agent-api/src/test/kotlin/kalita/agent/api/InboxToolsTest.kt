// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kalita.core.DuplicateAction
import kalita.core.DuplicateCandidate
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.EnrichField
import kalita.core.Operation
import kalita.presentation.Strings
import kalita.core.OperationDraft
import kalita.storage.api.DbLocation
import kalita.storage.api.Table
import kalita.storage.local.ChangeHistory
import kalita.storage.local.LocalStorageProvider
import kalita.storage.local.defaultDataDirectory
import kalita.storage.local.toDataset
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Path
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class InboxToolsTest {
    private fun draft(ids: DemoIds) = OperationDraft(
        date = LocalDate.of(2026, 1, 5),
        amount = BigDecimal("350.00"),
        currencyId = ids.currencyRub,
        budgetItemId = ids.budgetCafe,
        typeId = ids.typeExpense,
        accountFrom = ids.accountCard,
        comment = "coffee",
    )

    /** A journal row written straight away — what the duplicate control compares a draft with. */
    private fun AgentSession.journalRow(
        ids: DemoIds, amount: String, comment: String?, day: LocalDate = LocalDate.of(2026, 1, 5), account: Long = ids.accountCard,
    ): Operation {
        val before = dataset.operations.mapTo(HashSet()) { it.id }
        val row = OperationDraft(date = day, amount = BigDecimal(amount), currencyId = ids.currencyRub, budgetItemId = ids.budgetCafe,
            typeId = ids.typeExpense, comment = comment, accountFrom = account)
        submit("journal row", "test") { it.insert(Table.Operations, it.nextTempKey(), draftToColumns(row)) }
        return dataset.operations.single { it.id !in before }
    }

    /** The twin of a draft already in the journal (without its comment) and the draft itself, pending. */
    private fun AgentSession.twinAndDraft(ids: DemoIds, twinComment: String? = null): Pair<Operation, InboxEntry> =
        journalRow(ids, "350.00", twinComment) to InboxStore(dataDirectory).add(draft(ids), "agent:test", "request")

    private fun AgentSession.live() = dataset.operations.count { !it.deleted }

    private fun AgentSession.history() = ChangeHistory(java.io.File(dataDirectory, "history.jsonl")).read()

    @Test
    fun `borrowed session commits through existing storage without closing it`(@TempDir dir: Path) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        val dataDir = defaultDataDirectory(file)
        LocalStorageProvider.open(DbLocation.Local(file, dataDir)).use { storage ->
            val entry = InboxStore(dataDir).add(draft(ids), "agent:test", "request")
            AgentSession.borrow(storage, dataDir).use { agent ->
                ApproveInboxTool(agent).execute(entry.id).getValue("ok").jsonPrimitive.boolean shouldBe true
            }
            storage.snapshot.toDataset(dataDir).operations.size shouldBe 1
            storage.refresh()
        }
    }

    @Test
    fun `concurrent store instances preserve every entry`(@TempDir dir: Path) {
        val ids = buildDemoFixture(dir.resolve("a.mdb").toFile())
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (0 until 80).map { index ->
                pool.submit { InboxStore(dir.toFile()).add(draft(ids), "agent:test", index.toString()) }
            }
            tasks.forEach { it.get(30, TimeUnit.SECONDS) }
            InboxStore(dir.toFile()).readAll().size shouldBe 80
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `store waits for another process holding the inbox lock`(@TempDir dir: Path) {
        val ids = buildDemoFixture(dir.resolve("a.mdb").toFile())
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val classes = Path.of(InboxLockProcess::class.java.protectionDomain.codeSource.location.toURI()).toString()
        val process = ProcessBuilder(java, "-cp", classes, InboxLockProcess::class.java.name, dir.resolve("inbox.lock").toString()).start()
        val pool = Executors.newSingleThreadExecutor()
        try {
            process.inputStream.bufferedReader().readLine() shouldBe "locked"
            val task = pool.submit { InboxStore(dir.toFile()).add(draft(ids), "agent:test", "request") }
            assertThrows<TimeoutException> { task.get(300, TimeUnit.MILLISECONDS) }
            process.outputStream.write(1)
            process.outputStream.flush()
            task.get(30, TimeUnit.SECONDS)
            process.waitFor(30, TimeUnit.SECONDS) shouldBe true
            process.exitValue() shouldBe 0
            InboxStore(dir.toFile()).readAll().size shouldBe 1
        } finally {
            process.destroyForcibly()
            pool.shutdownNow()
        }
    }

    @Test
    fun `uncertain approval blocks retries and requires explicit recovery`(@TempDir dir: Path) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            val store = InboxStore(session.dataDirectory)
            val entry = store.add(draft(ids), "agent:test", "request")
            store.locked { updateStatus(entry.id, INBOX_STATUS_APPLYING) }
            val recovery = InboxRecovery(session)
            recovery.list().getValue("entries").jsonArray.size shouldBe 1
            ApproveInboxTool(session).execute(entry.id).getValue("ok").jsonPrimitive.boolean shouldBe false
            RejectInboxTool(session).execute(entry.id).getValue("ok").jsonPrimitive.boolean shouldBe false
            session.dataset.operations.size shouldBe 0
            recovery.resolve(entry.id, false).getValue("ok").jsonPrimitive.boolean shouldBe true
            ApproveInboxTool(session).execute(entry.id).getValue("ok").jsonPrimitive.boolean shouldBe true
            recovery.resolve(entry.id, false).getValue("ok").jsonPrimitive.boolean shouldBe false
            session.dataset.operations.size shouldBe 1

            val other = store.add(draft(ids), "agent:test", "other")
            store.locked { updateStatus(other.id, INBOX_STATUS_APPLYING) }
            recovery.resolve(other.id, true).getValue("ok").jsonPrimitive.boolean shouldBe true
            ApproveInboxTool(session).execute(other.id).getValue("ok").jsonPrimitive.boolean shouldBe false
            recovery.list().getValue("entries").jsonArray.shouldBeEmpty()
        }
    }

    @Test
    fun `simultaneous approvals submit only once`(@TempDir dir: Path) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            val entry = InboxStore(session.dataDirectory).add(draft(ids), "agent:test", "request")
            val pool = Executors.newFixedThreadPool(2)
            try {
                val results = (0 until 2).map {
                    pool.submit<Boolean> { ApproveInboxTool(session).execute(entry.id).getValue("ok").jsonPrimitive.boolean }
                }.map { it.get(30, TimeUnit.SECONDS) }
                results.count { it } shouldBe 1
                session.dataset.operations.size shouldBe 1
            } finally {
                pool.shutdownNow()
            }
        }
    }

    @Test
    fun `failure after commit stays blocked across sessions`(@TempDir dir: Path) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        val id = AgentSession.open(file).use { session ->
            val entry = InboxStore(session.dataDirectory).add(draft(ids), "agent:test", "request")
            assertThrows<IllegalStateException> {
                ApproveInboxTool(session).executeWithHook(entry.id) { error("simulated crash") }
            }
            session.dataset.operations.size shouldBe 1
            entry.id
        }
        AgentSession.open(file).use { session ->
            ApproveInboxTool(session).execute(id).getValue("ok").jsonPrimitive.boolean shouldBe false
            session.dataset.operations.size shouldBe 1
            InboxRecovery(session).resolve(id, true).getValue("ok").jsonPrimitive.boolean shouldBe true
            ApproveInboxTool(session).execute(id).getValue("ok").jsonPrimitive.boolean shouldBe false
        }
    }

    @Test
    fun `approve commits the inbox entry and removes it from the pending list`(@TempDir dir: Path) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            val added = AddOperationsTool(session).execute(
                drafts = listOf(draft(ids)),
                mode = WriteMode.Draft,
                clientRequestId = UUID.randomUUID().toString(),
                device = "agent:test",
            )
            val inboxId = added.getValue("inbox").jsonArray[0].jsonObject.getValue("id").jsonPrimitive.content

            val approved = ApproveInboxTool(session).execute(inboxId)
            approved.getValue("ok").jsonPrimitive.boolean shouldBe true
            approved.getValue("written").jsonPrimitive.boolean shouldBe true
            approved.getValue("replacedRows").jsonArray.shouldBeEmpty()

            ListInboxTool(session).execute().getValue("entries").jsonArray.shouldBeEmpty()
            session.dataset.operations.size shouldBe 1
        }
    }

    // The duplicate control over «Входящие» (dev_plan.md «Контроль дублей», §12.14).

    /** A database of its own per scenario: every one starts with an empty journal. */
    private fun withSession(dir: Path, name: String, block: (AgentSession, DemoIds) -> Unit) {
        val file = dir.resolve("$name.mdb").toFile()
        val ids = buildDemoFixture(file)
        AgentSession.open(file).use { block(it, ids) }
    }

    /** The person's pass over [entry]'s report, answered with [action] throughout. */
    private fun answered(session: AgentSession, entry: InboxEntry, action: DuplicateAction): DuplicatePlan {
        val tool = ApproveInboxTool(session)
        val duplicates = DuplicateSession(listOf(DuplicateCandidate(Strings.INBOX_DRAFT, tool.pendingDraft(entry.id)!!)), tool.duplicateReport(entry.id)!!, DuplicateSource.INBOX)
        var finding = duplicates.next()
        while (finding != null) {
            duplicates.decide(finding, action)
            finding = duplicates.next()
        }
        return duplicates.plan()
    }

    @Test
    fun `list_inbox flags a draft that looks like a purchase already in the journal`(@TempDir dir: Path) {
        withSession(dir, "list") { session, ids ->
            val twin = session.journalRow(ids, "350.00", "already here")
            // The day's rows were entered from cash — the draft says card.
            session.journalRow(ids, "150.00", null, LocalDate.of(2026, 1, 6), account = ids.accountCash)
            session.journalRow(ids, "160.00", null, LocalDate.of(2026, 1, 6), account = ids.accountCash)
            val store = InboxStore(session.dataDirectory)
            val alike = store.add(draft(ids), "agent:test", "alike")
            val split = store.add(draft(ids).copy(date = LocalDate.of(2026, 1, 6), amount = BigDecimal("310.00")), "agent:test", "split")
            val other = store.add(draft(ids).copy(amount = BigDecimal("420.00")), "agent:test", "other")

            val entries = ListInboxTool(session).execute().getValue("entries").jsonArray.map { it.jsonObject }
            entries.map { it.getValue("id").jsonPrimitive.content } shouldBe listOf(alike.id, split.id, other.id)
            val flagged = entries[0].getValue(POSSIBLE_DUPLICATES).jsonArray.single().jsonObject
            flagged.getValue("id").jsonPrimitive.long shouldBe twin.id
            flagged.getValue("date").jsonPrimitive.content shouldBe "2026-01-05"
            flagged.getValue("amount").jsonPrimitive.content shouldBe "350.00"
            flagged.getValue("comment").jsonPrimitive.content shouldBe "already here"
            flagged.getValue("accountsDiffer").jsonPrimitive.boolean shouldBe false
            inboxDuplicatesHint(entries[0]) shouldBe "#${twin.id} 05.01.2026 · 350,00"
            // A day's rows adding up to the draft are named together, with their total — and the
            // person learns at a glance that they sit on another account.
            val group = entries[1].getValue(POSSIBLE_DUPLICATES).jsonArray.map { it.jsonObject }
            group.map { it.getValue("id").jsonPrimitive.long }.sorted().let { ids ->
                inboxDuplicatesHint(entries[1]) shouldBe "${ids.joinToString(" + ") { "#$it" }} 06.01.2026 · 310,00 (счета отличаются)"
            }
            group.forEach { it.getValue("accountsDiffer").jsonPrimitive.boolean shouldBe true }
            entries[2].containsKey(POSSIBLE_DUPLICATES) shouldBe false
            inboxDuplicatesHint(entries[2]) shouldBe ""
            inboxDuplicatesHint(buildJsonObject {}) shouldBe ""
        }
    }

    @Test
    fun `list_inbox flags the drafts of a receipt that is already in the journal as a whole`(@TempDir dir: Path) {
        withSession(dir, "whole") { session, ids ->
            // The receipt as it was entered before, in other lines: 60 + 240 is the agent's 100 + 200.
            val first = session.journalRow(ids, "60.00", "Магазин: а")
            val second = session.journalRow(ids, "240.00", "Магазин: б")
            val store = InboxStore(session.dataDirectory)
            val lines = listOf(
                store.add(draft(ids).copy(amount = BigDecimal("100.00"), comment = "Maxi: а"), "agent:test", "receipt"),
                store.add(draft(ids).copy(amount = BigDecimal("200.00"), comment = "Maxi: б"), "agent:test", "receipt"),
            )
            // A line of another receipt: no line of the journal equals it, and it is not a receipt of its own.
            val stray = store.add(draft(ids).copy(amount = BigDecimal("150.00"), comment = "Idea: а"), "agent:test", "another")

            val entries = ListInboxTool(session).execute().getValue("entries").jsonArray.map { it.jsonObject }
            entries.map { it.getValue("id").jsonPrimitive.content } shouldBe lines.map { it.id } + stray.id
            entries.take(2).forEach { entry ->
                entry.getValue(WHOLE_RECEIPT).jsonPrimitive.boolean shouldBe true
                entry.getValue(POSSIBLE_DUPLICATES).jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.long } shouldBe listOf(first.id, second.id)
                inboxDuplicatesHint(entry) shouldBe "Чек целиком: #${first.id} + #${second.id} 05.01.2026 · 300,00"
            }
            val alone = entries.last()
            alone.getValue("id").jsonPrimitive.content shouldBe stray.id
            alone.containsKey(POSSIBLE_DUPLICATES) shouldBe false
            alone.containsKey(WHOLE_RECEIPT) shouldBe false
        }
    }

    @Test
    fun `a line's own match is not repeated as the receipt's`(@TempDir dir: Path) {
        withSession(dir, "own") { session, ids ->
            // The receipt as it was entered before, line for line: each draft meets its own row.
            session.journalRow(ids, "100.00", "Магазин: а")
            val second = session.journalRow(ids, "200.00", "Магазин: б")
            val store = InboxStore(session.dataDirectory)
            store.add(draft(ids).copy(amount = BigDecimal("100.00"), comment = "Maxi: а"), "agent:test", "receipt")
            store.add(draft(ids).copy(amount = BigDecimal("200.00"), comment = "Maxi: б"), "agent:test", "receipt")

            val entries = ListInboxTool(session).execute().getValue("entries").jsonArray.map { it.jsonObject }
            entries.forEach { entry ->
                entry.getValue(POSSIBLE_DUPLICATES).jsonArray.size shouldBe 1
                entry.containsKey(WHOLE_RECEIPT) shouldBe false
            }
            inboxDuplicatesHint(entries[1]) shouldBe "#${second.id} 05.01.2026 · 200,00"
        }
    }

    @Test
    fun `approve replaces the rows the person gave way to the draft, in one change set`(@TempDir dir: Path) {
        withSession(dir, "replace") { session, ids ->
            val (twin, entry) = session.twinAndDraft(ids)
            ApproveInboxTool(session).pendingDraft(entry.id) shouldBe draft(ids)
            val report = ApproveInboxTool(session).duplicateReport(entry.id)!!
            report.clean shouldBe false
            report.findings.single().rows.single().operation.id shouldBe twin.id
            val duplicates = DuplicateSession(listOf(DuplicateCandidate(Strings.INBOX_DRAFT, draft(ids))), report, DuplicateSource.INBOX)
            duplicates.actions(report.findings.single()) shouldBe listOf(
                DuplicateAction.REPLACE, DuplicateAction.KEEP_OLD, DuplicateAction.KEEP_BOTH, DuplicateAction.LATER, DuplicateAction.DISCARD,
            )

            val result = ApproveInboxTool(session).execute(entry.id, answered(session, entry, DuplicateAction.REPLACE))
            result.getValue("ok").jsonPrimitive.boolean shouldBe true
            result.getValue("written").jsonPrimitive.boolean shouldBe true
            result.getValue("replacedRows").jsonArray.single().jsonPrimitive.long shouldBe twin.id
            result.getValue("enrichedRows").jsonArray.shouldBeEmpty()
            val change = session.history().last().changeSet
            result.getValue("changeSetId").jsonPrimitive.content shouldBe change.id.toString()
            change.ops.size shouldBe 2
            change.description shouldBe "Агент (agent:test): подтверждена операция из «Входящих»; заменено записей 1"
            session.dataset.operations.single { it.id == twin.id }.deleted shouldBe true
            session.live() shouldBe 1
            session.dataset.operations.single { !it.deleted }.comment shouldBe "coffee"
            ApproveInboxTool(session).pendingDraft(entry.id) shouldBe null
            ListInboxTool(session).execute().getValue("entries").jsonArray.shouldBeEmpty()
        }
    }

    @Test
    fun `approve keeps the journal row and fills it in instead of writing the draft`(@TempDir dir: Path) {
        withSession(dir, "enrich") { session, ids ->
            val (twin, entry) = session.twinAndDraft(ids)
            val result = ApproveInboxTool(session).execute(entry.id, answered(session, entry, DuplicateAction.KEEP_OLD))
            result.getValue("ok").jsonPrimitive.boolean shouldBe true
            result.getValue("written").jsonPrimitive.boolean shouldBe false
            result.getValue("enrichedRows").jsonArray.single().jsonPrimitive.long shouldBe twin.id
            result.getValue("replacedRows").jsonArray.shouldBeEmpty()
            session.history().last().changeSet.let { change ->
                change.ops.size shouldBe 1
                result.getValue("changeSetId").jsonPrimitive.content shouldBe change.id.toString()
            }
            session.dataset.operations.single().comment shouldBe "coffee"
            session.dataset.operations.single().accountFrom shouldBe ids.accountCard
            session.live() shouldBe 1
            ApproveInboxTool(session).pendingDraft(entry.id) shouldBe null
        }
    }

    @Test
    fun `approve with nothing to add resolves the draft without any change set`(@TempDir dir: Path) {
        withSession(dir, "nothing") { session, ids ->
            val (_, entry) = session.twinAndDraft(ids, twinComment = "coffee")
            val history = session.history().size // only the twin's own insertion
            val result = ApproveInboxTool(session).execute(entry.id, answered(session, entry, DuplicateAction.KEEP_OLD))
            result.getValue("ok").jsonPrimitive.boolean shouldBe true
            result.getValue("written").jsonPrimitive.boolean shouldBe false
            result.containsKey("changeSetId") shouldBe false
            session.history().size shouldBe history
            session.dataset.operations.single().deleted shouldBe false
            ApproveInboxTool(session).pendingDraft(entry.id) shouldBe null
        }
    }

    @Test
    fun `approve writes the draft and leaves the journal alone when it is another purchase`(@TempDir dir: Path) {
        withSession(dir, "another") { session, ids ->
            val (twin, entry) = session.twinAndDraft(ids)
            val result = ApproveInboxTool(session).execute(entry.id, answered(session, entry, DuplicateAction.KEEP_BOTH))
            result.getValue("written").jsonPrimitive.boolean shouldBe true
            result.getValue("replacedRows").jsonArray.shouldBeEmpty()
            result.getValue("enrichedRows").jsonArray.shouldBeEmpty()
            session.dataset.operations.single { it.id == twin.id }.deleted shouldBe false
            session.live() shouldBe 2
        }
    }

    @Test
    fun `approve refuses an answer naming rows that are gone and leaves the draft pending`(@TempDir dir: Path) {
        withSession(dir, "stale") { session, ids ->
            val entry = InboxStore(session.dataDirectory).add(draft(ids), "agent:test", "request")
            val stale = ApproveInboxTool(session).execute(entry.id, DuplicatePlan(inserts = setOf(0), softDeletes = setOf(999_999L)))
            stale.getValue("ok").jsonPrimitive.boolean shouldBe false
            ApproveInboxTool(session).pendingDraft(entry.id) shouldBe draft(ids)
            session.dataset.operations.shouldBeEmpty()
            session.history().shouldBeEmpty()
            ApproveInboxTool(session).duplicateReport("no-such-id") shouldBe null
        }
    }

    @Test
    fun `reject marks the entry rejected without touching the mdb`(@TempDir dir: Path) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            val added = AddOperationsTool(session).execute(
                drafts = listOf(draft(ids)),
                mode = WriteMode.Draft,
                clientRequestId = UUID.randomUUID().toString(),
                device = "agent:test",
            )
            val inboxId = added.getValue("inbox").jsonArray[0].jsonObject.getValue("id").jsonPrimitive.content

            val rejected = RejectInboxTool(session).execute(inboxId)
            rejected.getValue("ok").jsonPrimitive.boolean shouldBe true

            ListInboxTool(session).execute().getValue("entries").jsonArray.shouldBeEmpty()
            session.dataset.operations.size shouldBe 0

            // A second reject of the same (no longer pending) entry is an error, not a crash.
            RejectInboxTool(session).execute(inboxId).getValue("ok").jsonPrimitive.boolean shouldBe false
        }
    }

    @Test
    fun `approving an unknown id is a clean error`(@TempDir dir: Path) {
        val file = dir.resolve("a.mdb").toFile()
        buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            ApproveInboxTool(session).execute("no-such-id").getValue("ok").jsonPrimitive.boolean shouldBe false
        }
    }

    @Test
    fun `batch approve commits all selected drafts in one change set and checks whole receipt`(@TempDir dir: Path) {
        withSession(dir, "batch-approve") { session, ids ->
            val journalRow = session.journalRow(ids, "300.00", comment = null)
            val store = InboxStore(session.dataDirectory)
            val e1 = store.add(draft(ids).copy(amount = BigDecimal("100.00"), comment = "a"), "agent:test", "receipt-1")
            val e2 = store.add(draft(ids).copy(amount = BigDecimal("200.00"), comment = "b"), "agent:test", "receipt-1")
            val e3 = store.add(draft(ids).copy(amount = BigDecimal("50.00"), comment = "c"), "agent:other", "other-req")

            val report = ApproveInboxTool(session).duplicateReport(listOf(e1.id, e2.id, e3.id))!!
            report.clean shouldBe false
            report.findings.single().candidates shouldBe listOf(0, 1)
            report.findings.single().rows.single().operation.id shouldBe journalRow.id

            val dupSession = DuplicateSession(
                listOf(e1, e2, e3).map { DuplicateCandidate(Strings.INBOX_DRAFT, it.draft) },
                report,
                DuplicateSource.INBOX,
            )
            val finding = dupSession.next()!!
            dupSession.decide(finding, DuplicateAction.KEEP_BOTH)

            val result = ApproveInboxTool(session).executeBatch(listOf(e1.id, e2.id, e3.id), dupSession.plan())
            result.getValue("ok").jsonPrimitive.boolean shouldBe true
            result.getValue("count").jsonPrimitive.int shouldBe 3
            result.getValue("writtenCount").jsonPrimitive.int shouldBe 3
            session.live() shouldBe 4
            session.history().last().changeSet.ops.size shouldBe 3
            ListInboxTool(session).execute().getValue("entries").jsonArray.shouldBeEmpty()
        }
    }

    @Test
    fun `batch approve and reject leave everything unchanged if any id is missing or stale`(@TempDir dir: Path) {
        withSession(dir, "batch-atomic") { session, ids ->
            val store = InboxStore(session.dataDirectory)
            val e1 = store.add(draft(ids).copy(amount = BigDecimal("100.00")), "agent:test", "r1")
            val e2 = store.add(draft(ids).copy(amount = BigDecimal("200.00")), "agent:test", "r2")

            ApproveInboxTool(session).executeBatch(listOf(e1.id, "missing")).getValue("ok").jsonPrimitive.boolean shouldBe false
            RejectInboxTool(session).executeBatch(listOf(e1.id, "missing")).getValue("ok").jsonPrimitive.boolean shouldBe false
            ListInboxTool(session).execute().getValue("entries").jsonArray.size shouldBe 2

            val rejected = RejectInboxTool(session).executeBatch(listOf(e1.id, e2.id))
            rejected.getValue("ok").jsonPrimitive.boolean shouldBe true
            rejected.getValue("count").jsonPrimitive.int shouldBe 2
            ListInboxTool(session).execute().getValue("entries").jsonArray.shouldBeEmpty()
            session.live() shouldBe 0
        }
    }
}
