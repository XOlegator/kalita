// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kalita.core.OperationDraft
import kalita.i18n.I18n
import kalita.storage.api.DbLocation
import kalita.storage.local.LocalStorageProvider
import kalita.storage.local.defaultDataDirectory
import kalita.storage.local.toDataset
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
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
    @BeforeEach
    fun setUpLocale() {
        I18n.setLanguage("en")
    }

    @AfterEach
    fun tearDownLocale() {
        I18n.setLanguage("system")
    }

    @Test
    fun `borrowed session commits through existing storage without closing it`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        val dataDir = defaultDataDirectory(file)
        LocalStorageProvider.open(DbLocation.Local(file, dataDir)).use { storage ->
            val entry = InboxStore(dataDir).add(inboxDraft(ids), "agent:test", "request")
            AgentSession.borrow(storage, dataDir).use { agent ->
                ApproveInboxTool(agent)
                    .execute(entry.id)
                    .getValue("ok")
                    .jsonPrimitive.boolean shouldBe true
            }
            storage.snapshot
                .toDataset(dataDir)
                .operations.size shouldBe 1
            storage.refresh()
        }
    }

    @Test
    fun `concurrent store instances preserve every entry`(
        @TempDir dir: Path,
    ) {
        val ids = buildDemoFixture(dir.resolve("a.mdb").toFile())
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks =
                (0 until 80).map { index ->
                    pool.submit { InboxStore(dir.toFile()).add(inboxDraft(ids), "agent:test", index.toString()) }
                }
            tasks.forEach { it.get(30, TimeUnit.SECONDS) }
            InboxStore(dir.toFile()).readAll().size shouldBe 80
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `store waits for another process holding the inbox lock`(
        @TempDir dir: Path,
    ) {
        val ids = buildDemoFixture(dir.resolve("a.mdb").toFile())
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val classes =
            Path
                .of(
                    InboxLockProcess::class.java.protectionDomain.codeSource.location
                        .toURI(),
                ).toString()
        val process =
            ProcessBuilder(
                java,
                "-cp",
                classes,
                InboxLockProcess::class.java.name,
                dir.resolve("inbox.lock").toString(),
            ).start()
        val pool = Executors.newSingleThreadExecutor()
        try {
            process.inputStream.bufferedReader().readLine() shouldBe "locked"
            val task = pool.submit { InboxStore(dir.toFile()).add(inboxDraft(ids), "agent:test", "request") }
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
    fun `uncertain approval blocks retries and requires explicit recovery`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            val store = InboxStore(session.dataDirectory)
            val entry = store.add(inboxDraft(ids), "agent:test", "request")
            store.locked { updateStatus(entry.id, INBOX_STATUS_APPLYING) }
            val recovery = InboxRecovery(session)
            recovery
                .list()
                .getValue("entries")
                .jsonArray.size shouldBe 1
            ApproveInboxTool(session)
                .execute(entry.id)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
            RejectInboxTool(session)
                .execute(entry.id)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
            session.dataset.operations.size shouldBe 0
            recovery
                .resolve(entry.id, false)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            ApproveInboxTool(session)
                .execute(entry.id)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            recovery
                .resolve(entry.id, false)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
            session.dataset.operations.size shouldBe 1

            val other = store.add(inboxDraft(ids), "agent:test", "other")
            store.locked { updateStatus(other.id, INBOX_STATUS_APPLYING) }
            recovery
                .resolve(other.id, true)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            ApproveInboxTool(session)
                .execute(other.id)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
            recovery
                .list()
                .getValue("entries")
                .jsonArray
                .shouldBeEmpty()
        }
    }

    @Test
    fun `simultaneous approvals submit only once`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            val entry = InboxStore(session.dataDirectory).add(inboxDraft(ids), "agent:test", "request")
            val pool = Executors.newFixedThreadPool(2)
            try {
                val results =
                    (0 until 2)
                        .map {
                            pool.submit<Boolean> {
                                ApproveInboxTool(
                                    session,
                                ).execute(entry.id).getValue("ok").jsonPrimitive.boolean
                            }
                        }.map { it.get(30, TimeUnit.SECONDS) }
                results.count { it } shouldBe 1
                session.dataset.operations.size shouldBe 1
            } finally {
                pool.shutdownNow()
            }
        }
    }

    @Test
    fun `failure after commit stays blocked across sessions`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        val id =
            AgentSession.open(file).use { session ->
                val entry = InboxStore(session.dataDirectory).add(inboxDraft(ids), "agent:test", "request")
                assertThrows<IllegalStateException> {
                    ApproveInboxTool(session).executeWithHook(entry.id) { error("simulated crash") }
                }
                session.dataset.operations.size shouldBe 1
                entry.id
            }
        AgentSession.open(file).use { session ->
            ApproveInboxTool(session)
                .execute(id)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
            session.dataset.operations.size shouldBe 1
            InboxRecovery(session)
                .resolve(id, true)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            ApproveInboxTool(session)
                .execute(id)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
        }
    }

    @Test
    fun `approve commits the inbox entry and removes it from the pending list`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            val added =
                AddOperationsTool(session).execute(
                    AddOperationsRequest(
                        drafts = listOf(inboxDraft(ids)),
                        mode = WriteMode.Draft,
                        clientRequestId = UUID.randomUUID().toString(),
                        device = "agent:test",
                    ),
                )
            val inboxId =
                added
                    .getValue("inbox")
                    .jsonArray[0]
                    .jsonObject
                    .getValue("id")
                    .jsonPrimitive.content

            val approved = ApproveInboxTool(session).execute(inboxId)
            approved.getValue("ok").jsonPrimitive.boolean shouldBe true
            approved.getValue("written").jsonPrimitive.boolean shouldBe true
            approved.getValue("replacedRows").jsonArray.shouldBeEmpty()

            ListInboxTool(session)
                .execute()
                .getValue("entries")
                .jsonArray
                .shouldBeEmpty()
            session.dataset.operations.size shouldBe 1
        }
    }

    // The duplicate control over «Входящие» (dev_plan.md «Контроль дублей», §12.14).

    @Test
    fun `list_inbox flags a draft that looks like a purchase already in the journal`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "list") { session, ids ->
            val twin = session.journalRow(ids, "350.00", "already here")
            // The day's rows were entered from cash — the draft says card.
            session.journalRow(ids, "150.00", null, LocalDate.of(2026, 1, 6), account = ids.accountCash)
            session.journalRow(ids, "160.00", null, LocalDate.of(2026, 1, 6), account = ids.accountCash)
            val store = InboxStore(session.dataDirectory)
            val alike = store.add(inboxDraft(ids), "agent:test", "alike")
            val split =
                store.add(
                    inboxDraft(ids).copy(date = LocalDate.of(2026, 1, 6), amount = BigDecimal("310.00")),
                    "agent:test",
                    "split",
                )
            val other = store.add(inboxDraft(ids).copy(amount = BigDecimal("420.00")), "agent:test", "other")

            val entries =
                ListInboxTool(session)
                    .execute()
                    .getValue("entries")
                    .jsonArray
                    .map { it.jsonObject }
            entries.map { it.getValue("id").jsonPrimitive.content } shouldBe listOf(alike.id, split.id, other.id)
            val flagged =
                entries[0]
                    .getValue(POSSIBLE_DUPLICATES)
                    .jsonArray
                    .single()
                    .jsonObject
            flagged.getValue("id").jsonPrimitive.long shouldBe twin.id
            flagged.getValue("date").jsonPrimitive.content shouldBe "2026-01-05"
            flagged.getValue("amount").jsonPrimitive.content shouldBe "350.00"
            flagged.getValue("comment").jsonPrimitive.content shouldBe "already here"
            flagged.getValue("accountsDiffer").jsonPrimitive.boolean shouldBe false
            inboxDuplicatesHint(entries[0]) shouldBe "#${twin.id} 05.01.2026 · 350.00"
            // A day's rows adding up to the draft are named together, with their total — and the
            // person learns at a glance that they sit on another account.
            val group = entries[1].getValue(POSSIBLE_DUPLICATES).jsonArray.map { it.jsonObject }
            group.map { it.getValue("id").jsonPrimitive.long }.sorted().let { rowIds ->
                inboxDuplicatesHint(entries[1]) shouldBe
                    "${rowIds.joinToString(" + ") { "#$it" }} 06.01.2026 · 310.00 (accounts differ)"
            }
            group.forEach { it.getValue("accountsDiffer").jsonPrimitive.boolean shouldBe true }
            entries[2].containsKey(POSSIBLE_DUPLICATES) shouldBe false
            inboxDuplicatesHint(entries[2]) shouldBe ""
            inboxDuplicatesHint(buildJsonObject {}) shouldBe ""
        }
    }

    @Test
    fun `list_inbox flags the drafts of a receipt that is already in the journal as a whole`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "whole") { session, ids ->
            // The receipt as it was entered before, in other lines: 60 + 240 is the agent's 100 + 200.
            val first = session.journalRow(ids, "60.00", "Магазин: а")
            val second = session.journalRow(ids, "240.00", "Магазин: б")
            val store = InboxStore(session.dataDirectory)
            val lines =
                listOf(
                    store.add(
                        inboxDraft(ids).copy(amount = BigDecimal("100.00"), comment = "Maxi: а"),
                        "agent:test",
                        "receipt",
                    ),
                    store.add(
                        inboxDraft(ids).copy(amount = BigDecimal("200.00"), comment = "Maxi: б"),
                        "agent:test",
                        "receipt",
                    ),
                )
            // A line of another receipt: no line of the journal equals it, and it is not a receipt of its own.
            val stray =
                store.add(
                    inboxDraft(ids).copy(amount = BigDecimal("150.00"), comment = "Idea: а"),
                    "agent:test",
                    "another",
                )

            val entries =
                ListInboxTool(session)
                    .execute()
                    .getValue("entries")
                    .jsonArray
                    .map { it.jsonObject }
            entries.map { it.getValue("id").jsonPrimitive.content } shouldBe lines.map { it.id } + stray.id
            entries.take(2).forEach { entry ->
                entry.getValue(WHOLE_RECEIPT).jsonPrimitive.boolean shouldBe true
                entry
                    .getValue(
                        POSSIBLE_DUPLICATES,
                    ).jsonArray
                    .map {
                        it.jsonObject
                            .getValue("id")
                            .jsonPrimitive.long
                    } shouldBe
                    listOf(first.id, second.id)
                inboxDuplicatesHint(entry) shouldBe "Whole receipt: #${first.id} + #${second.id} 05.01.2026 · 300.00"
            }
            val alone = entries.last()
            alone.getValue("id").jsonPrimitive.content shouldBe stray.id
            alone.containsKey(POSSIBLE_DUPLICATES) shouldBe false
            alone.containsKey(WHOLE_RECEIPT) shouldBe false
        }
    }

    @Test
    fun `a line's own match is not repeated as the receipt's`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "own") { session, ids ->
            // The receipt as it was entered before, line for line: each draft meets its own row.
            session.journalRow(ids, "100.00", "Магазин: а")
            val second = session.journalRow(ids, "200.00", "Магазин: б")
            val store = InboxStore(session.dataDirectory)
            store.add(inboxDraft(ids).copy(amount = BigDecimal("100.00"), comment = "Maxi: а"), "agent:test", "receipt")
            store.add(inboxDraft(ids).copy(amount = BigDecimal("200.00"), comment = "Maxi: б"), "agent:test", "receipt")

            val entries =
                ListInboxTool(session)
                    .execute()
                    .getValue("entries")
                    .jsonArray
                    .map { it.jsonObject }
            entries.forEach { entry ->
                entry.getValue(POSSIBLE_DUPLICATES).jsonArray.size shouldBe 1
                entry.containsKey(WHOLE_RECEIPT) shouldBe false
            }
            inboxDuplicatesHint(entries[1]) shouldBe "#${second.id} 05.01.2026 · 200.00"
        }
    }

    @Test
    fun `update_inbox edits a pending draft in inbox without writing to the database`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "update") { session, ids ->
            val store = InboxStore(session.dataDirectory)
            val entry = store.add(inboxDraft(ids), "agent:test", "req-edit")
            val updated =
                OperationDraft(
                    date = LocalDate.of(2026, 2, 10),
                    amount = BigDecimal("499.50"),
                    currencyId = ids.currencyRub,
                    budgetItemId = ids.budgetTransport,
                    typeId = ids.typeTransfer,
                    comment = "transfer updated",
                    counterpartyId = ids.counterpartyIvan,
                    accountFrom = ids.accountCard,
                    accountTo = ids.accountCash,
                )

            val ok = UpdateInboxTool(session).execute(entry.id, updated)
            ok.getValue("ok").jsonPrimitive.boolean shouldBe true
            ok.getValue("id").jsonPrimitive.content shouldBe entry.id
            session.liveCount() shouldBe 0

            val stored = store.readAll().single()
            stored.id shouldBe entry.id
            stored.createdAt shouldBe entry.createdAt
            stored.device shouldBe "agent:test"
            stored.clientRequestId shouldBe "req-edit"
            stored.status shouldBe INBOX_STATUS_PENDING
            stored.draft shouldBe updated

            // Invalid draft (missing amount) or missing/non-pending entry is rejected cleanly.
            val invalid = UpdateInboxTool(session).execute(entry.id, updated.copy(amount = null))
            invalid.getValue("ok").jsonPrimitive.boolean shouldBe false
            invalid.getValue("error").jsonPrimitive.content shouldBe "validation_failed"

            val missing = UpdateInboxTool(session).execute("missing", updated)
            missing.getValue("ok").jsonPrimitive.boolean shouldBe false

            RejectInboxTool(session)
                .execute(entry.id)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            UpdateInboxTool(session)
                .execute(entry.id, updated)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
        }
    }
}
