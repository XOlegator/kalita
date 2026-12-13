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
import kalita.i18n.I18n
import kalita.presentation.Strings
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Path
import java.util.UUID

class InboxDuplicateApprovalTest {
    @BeforeEach
    fun setUpLocale() {
        I18n.setLanguage("en")
    }

    @AfterEach
    fun tearDownLocale() {
        I18n.setLanguage("system")
    }

    @Test
    fun `approve replaces the rows the person gave way to the draft, in one change set`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "replace") { session, ids ->
            val (twin, entry) = session.twinAndDraft(ids)
            ApproveInboxTool(session).pendingDraft(entry.id) shouldBe inboxDraft(ids)
            val report = ApproveInboxTool(session).duplicateReport(entry.id)!!
            report.clean shouldBe false
            report.findings
                .single()
                .rows
                .single()
                .operation.id shouldBe twin.id
            val duplicates =
                DuplicateSession(
                    listOf(DuplicateCandidate(Strings.INBOX_DRAFT, inboxDraft(ids))),
                    report,
                    DuplicateSource.INBOX,
                )
            duplicates.actions(report.findings.single()) shouldBe
                listOf(
                    DuplicateAction.REPLACE,
                    DuplicateAction.KEEP_OLD,
                    DuplicateAction.KEEP_BOTH,
                    DuplicateAction.LATER,
                    DuplicateAction.DISCARD,
                )

            val result =
                ApproveInboxTool(
                    session,
                ).execute(entry.id, answeredPlan(session, entry, DuplicateAction.REPLACE))
            result.getValue("ok").jsonPrimitive.boolean shouldBe true
            result.getValue("written").jsonPrimitive.boolean shouldBe true
            result
                .getValue("replacedRows")
                .jsonArray
                .single()
                .jsonPrimitive.long shouldBe twin.id
            result.getValue("enrichedRows").jsonArray.shouldBeEmpty()
            val change = session.historyEntries().last().changeSet
            result.getValue("changeSetId").jsonPrimitive.content shouldBe change.id.toString()
            change.ops.size shouldBe 2
            change.description shouldBe "Agent (agent:test): confirmed operation from Inbox; replaced 1 entry"
            session.dataset.operations
                .single { it.id == twin.id }
                .deleted shouldBe true
            session.liveCount() shouldBe 1
            session.dataset.operations
                .single { !it.deleted }
                .comment shouldBe "coffee"
            ApproveInboxTool(session).pendingDraft(entry.id) shouldBe null
            ListInboxTool(session)
                .execute()
                .getValue("entries")
                .jsonArray
                .shouldBeEmpty()
        }
    }

    @Test
    fun `approve keeps the journal row and fills it in instead of writing the draft`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "enrich") { session, ids ->
            val (twin, entry) = session.twinAndDraft(ids)
            val result =
                ApproveInboxTool(session).execute(entry.id, answeredPlan(session, entry, DuplicateAction.KEEP_OLD))
            result.getValue("ok").jsonPrimitive.boolean shouldBe true
            result.getValue("written").jsonPrimitive.boolean shouldBe false
            result
                .getValue("enrichedRows")
                .jsonArray
                .single()
                .jsonPrimitive.long shouldBe twin.id
            result.getValue("replacedRows").jsonArray.shouldBeEmpty()
            session.historyEntries().last().changeSet.let { change ->
                change.ops.size shouldBe 1
                result.getValue("changeSetId").jsonPrimitive.content shouldBe change.id.toString()
            }
            session.dataset.operations
                .single()
                .comment shouldBe "coffee"
            session.dataset.operations
                .single()
                .accountFrom shouldBe ids.accountCard
            session.liveCount() shouldBe 1
            ApproveInboxTool(session).pendingDraft(entry.id) shouldBe null
        }
    }

    @Test
    fun `approve with nothing to add resolves the draft without any change set`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "nothing") { session, ids ->
            val (_, entry) = session.twinAndDraft(ids, twinComment = "coffee")
            val history = session.historyEntries().size // only the twin's own insertion
            val result =
                ApproveInboxTool(session).execute(entry.id, answeredPlan(session, entry, DuplicateAction.KEEP_OLD))
            result.getValue("ok").jsonPrimitive.boolean shouldBe true
            result.getValue("written").jsonPrimitive.boolean shouldBe false
            result.containsKey("changeSetId") shouldBe false
            session.historyEntries().size shouldBe history
            session.dataset.operations
                .single()
                .deleted shouldBe false
            ApproveInboxTool(session).pendingDraft(entry.id) shouldBe null
        }
    }

    @Test
    fun `approve writes the draft and leaves the journal alone when it is another purchase`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "another") { session, ids ->
            val (twin, entry) = session.twinAndDraft(ids)
            val result =
                ApproveInboxTool(
                    session,
                ).execute(entry.id, answeredPlan(session, entry, DuplicateAction.KEEP_BOTH))
            result.getValue("written").jsonPrimitive.boolean shouldBe true
            result.getValue("replacedRows").jsonArray.shouldBeEmpty()
            result.getValue("enrichedRows").jsonArray.shouldBeEmpty()
            session.dataset.operations
                .single { it.id == twin.id }
                .deleted shouldBe false
            session.liveCount() shouldBe 2
        }
    }

    @Test
    fun `approve refuses an answer naming rows that are gone and leaves the draft pending`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "stale") { session, ids ->
            val entry = InboxStore(session.dataDirectory).add(inboxDraft(ids), "agent:test", "request")
            val stale =
                ApproveInboxTool(
                    session,
                ).execute(entry.id, DuplicatePlan(inserts = setOf(0), softDeletes = setOf(999_999L)))
            stale.getValue("ok").jsonPrimitive.boolean shouldBe false
            ApproveInboxTool(session).pendingDraft(entry.id) shouldBe inboxDraft(ids)
            session.dataset.operations.shouldBeEmpty()
            session.historyEntries().shouldBeEmpty()
            ApproveInboxTool(session).duplicateReport("no-such-id") shouldBe null
        }
    }

    @Test
    fun `reject marks the entry rejected without touching the mdb`(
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

            val rejected = RejectInboxTool(session).execute(inboxId)
            rejected.getValue("ok").jsonPrimitive.boolean shouldBe true

            ListInboxTool(session)
                .execute()
                .getValue("entries")
                .jsonArray
                .shouldBeEmpty()
            session.dataset.operations.size shouldBe 0
            // A second reject of the same (no longer pending) entry is an error, not a crash.
            RejectInboxTool(session)
                .execute(inboxId)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
        }
    }

    @Test
    fun `approving an unknown id is a clean error`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            ApproveInboxTool(session)
                .execute("no-such-id")
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
        }
    }

    @Test
    fun `batch approve commits all selected drafts in one change set and checks whole receipt`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "batch-approve") { session, ids ->
            val journalRow = session.journalRow(ids, "300.00", comment = null)
            val store = InboxStore(session.dataDirectory)
            val e1 =
                store.add(inboxDraft(ids).copy(amount = BigDecimal("100.00"), comment = "a"), "agent:test", "receipt-1")
            val e2 =
                store.add(inboxDraft(ids).copy(amount = BigDecimal("200.00"), comment = "b"), "agent:test", "receipt-1")
            val e3 =
                store.add(inboxDraft(ids).copy(amount = BigDecimal("50.00"), comment = "c"), "agent:other", "other-req")

            val report = ApproveInboxTool(session).duplicateReport(listOf(e1.id, e2.id, e3.id))!!
            report.clean shouldBe false
            report.findings.single().candidates shouldBe listOf(0, 1)
            report.findings
                .single()
                .rows
                .single()
                .operation.id shouldBe journalRow.id

            val dupSession =
                DuplicateSession(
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
            session.liveCount() shouldBe 4
            session
                .historyEntries()
                .last()
                .changeSet.ops.size shouldBe 3
            ListInboxTool(session)
                .execute()
                .getValue("entries")
                .jsonArray
                .shouldBeEmpty()
        }
    }

    @Test
    fun `batch approve and reject leave everything unchanged if any id is missing or stale`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "batch-atomic") { session, ids ->
            val store = InboxStore(session.dataDirectory)
            val e1 = store.add(inboxDraft(ids).copy(amount = BigDecimal("100.00")), "agent:test", "r1")
            val e2 = store.add(inboxDraft(ids).copy(amount = BigDecimal("200.00")), "agent:test", "r2")

            ApproveInboxTool(
                session,
            ).executeBatch(listOf(e1.id, "missing")).getValue("ok").jsonPrimitive.boolean shouldBe
                false
            RejectInboxTool(
                session,
            ).executeBatch(listOf(e1.id, "missing")).getValue("ok").jsonPrimitive.boolean shouldBe
                false
            ListInboxTool(session)
                .execute()
                .getValue("entries")
                .jsonArray.size shouldBe 2

            val rejected = RejectInboxTool(session).executeBatch(listOf(e1.id, e2.id))
            rejected.getValue("ok").jsonPrimitive.boolean shouldBe true
            rejected.getValue("count").jsonPrimitive.int shouldBe 2
            ListInboxTool(session)
                .execute()
                .getValue("entries")
                .jsonArray
                .shouldBeEmpty()
            session.liveCount() shouldBe 0
        }
    }
}
