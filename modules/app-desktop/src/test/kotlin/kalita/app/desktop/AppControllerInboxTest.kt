// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.agent.api.AddOperationsRequest
import kalita.agent.api.AddOperationsTool
import kalita.agent.api.AgentSession
import kalita.agent.api.WriteMode
import kalita.core.DuplicateAction
import kalita.core.DuplicateCandidate
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.EnrichField
import kalita.core.JournalFilter
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.platform.NoopSecretStore
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kalita.storage.local.defaultDataDirectory
import kalita.storage.mdb.createDemoFixture
import kalita.sync.NextcloudCredentials
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.nio.file.Path
import java.time.LocalDate

class AppControllerInboxTest {
    /**
     * An open database with one pending agent draft («test», 05.01) and its twin in the journal
     * (06.01, no comment).
     */
    private data class DraftWithTwin(
        val ctrl: AppController,
        val draftId: String,
        val twinId: Long,
    ) : AutoCloseable {
        override fun close() = ctrl.closeDatabase()
    }

    private fun draftWithTwin(dir: Path): DraftWithTwin {
        val file = createDemoFixture(dir.resolve("Data.mdb").toFile(), operationCount = 0)
        val ctrl = AppController(AppSettings(dir.resolve("config")))
        ctrl.openDatabase(file)
        ctrl.addCurrency("RUB", "RUB")
        ctrl.addBudgetItem(null, "Расход")
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val draft =
            OperationDraft(
                LocalDate.of(2026, 1, 5),
                BigDecimal("10.00"),
                dataset.currencies.first().id,
                dataset.budgetItems.first().id,
                dataset.operationTypes.first { it.kind == OperationKind.Expense }.id,
                "test",
                null,
                dataset.accounts.first().id,
                null,
            )
        ctrl
            .addOperation(
                draft.copy(date = LocalDate.of(2026, 1, 6), comment = null),
            ).shouldBeInstanceOf<SubmitResult.Applied>()
        val twinId =
            (ctrl.state.value as AppState.Ready)
                .dataset.operations
                .single()
                .id
        val draftId =
            AgentSession.open(file).use { agent ->
                AddOperationsTool(agent)
                    .execute(
                        AddOperationsRequest(
                            listOf(draft),
                            WriteMode.Draft,
                            clientRequestId = "twin",
                            device = "agent:test",
                        ),
                    ).getValue("inbox")
                    .jsonArray
                    .single()
                    .jsonObject
                    .getValue("id")
                    .jsonPrimitive.content
            }
        return DraftWithTwin(ctrl, draftId, twinId)
    }

    private fun openRubDraftFixture(
        dir: Path,
        comment: String = "test",
        useNoopSecret: Boolean = false,
    ): Triple<java.io.File, AppController, OperationDraft> {
        val file = createDemoFixture(dir.resolve("Data.mdb").toFile(), operationCount = 0)
        val settings = AppSettings(dir.resolve("config"))
        val ctrl = if (useNoopSecret) AppController(settings, NoopSecretStore) else AppController(settings)
        ctrl.openDatabase(file)
        ctrl.addCurrency("RUB", "RUB")
        ctrl.addBudgetItem(null, "Расход")
        val dataset = (ctrl.state.value as AppState.Ready).dataset
        val draft =
            OperationDraft(
                LocalDate.of(2026, 1, 5),
                BigDecimal("10.00"),
                dataset.currencies.first().id,
                dataset.budgetItems.first().id,
                dataset.operationTypes.first { it.kind == OperationKind.Expense }.id,
                comment,
                null,
                dataset.accounts.first().id,
                null,
            )
        return Triple(file, ctrl, draft)
    }

    private fun submitInboxDrafts(
        file: java.io.File,
        drafts: List<OperationDraft>,
        clientRequestId: String,
    ): List<String> =
        AgentSession.open(file).use { agent ->
            AddOperationsTool(agent)
                .execute(
                    AddOperationsRequest(
                        drafts = drafts,
                        mode = WriteMode.Draft,
                        clientRequestId = clientRequestId,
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

    @Test
    fun `recover interrupted approvals without writing operations`(
        @TempDir dir: Path,
    ) {
        val (file, ctrl, draft) = openRubDraftFixture(dir)
        try {
            val ids = (1..2).map { n -> submitInboxDrafts(file, listOf(draft), "recovery$n").single() }
            val inbox = defaultDataDirectory(file).resolve("inbox.jsonl")
            inbox.writeText(
                inbox.readText().replace(
                    """"status":"pending"""",
                    """"status":"applying"""",
                ),
            )
            ctrl
                .agentInboxRecovery()
                .getValue("entries")
                .jsonArray.size shouldBe 2
            ctrl
                .resolveAgentInbox(ids[0], true)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            ctrl
                .resolveAgentInbox(ids[1], false)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            ctrl
                .agentInboxRecovery()
                .getValue("entries")
                .jsonArray.size shouldBe 0
            ctrl
                .agentInbox()
                .getValue(
                    "entries",
                ).jsonArray
                .single()
                .jsonObject
                .getValue("id")
                .jsonPrimitive.content shouldBe
                ids[1]
            ctrl
                .resolveAgentInbox(ids[0], false)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
            (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 0
        } finally {
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `nextcloud inbox uses cache and submits through open session`(
        @TempDir dir: Path,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            // Drain the body before responding; the bytes themselves are irrelevant.
            exchange.requestBody.readBytes().let { }
            exchange.responseHeaders.add("ETag", "\"1\"")
            exchange.sendResponseHeaders(201, -1)
            exchange.close()
        }
        server.start()
        val (file, ctrl, draft) = openRubDraftFixture(dir, comment = "cloud", useNoopSecret = true)
        try {
            val id = submitInboxDrafts(file, listOf(draft), "req").single()
            ctrl.moveToNextcloud(
                NextcloudCredentials("http://127.0.0.1:${server.address.port}", "user", "password"),
                "/Data.mdb",
            ) shouldBe OpenResult.Success(false)
            defaultDataDirectory(file)
                .resolve("inbox.jsonl")
                .copyTo(checkNotNull(ctrl.databaseContext()).dataDirectory.resolve("inbox.jsonl"))
            ctrl
                .agentInbox()
                .getValue("entries")
                .jsonArray.size shouldBe 1
            ctrl
                .approveAgentInbox(id)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 1
            ctrl
                .agentInbox()
                .getValue("entries")
                .jsonArray.size shouldBe 0
        } finally {
            ctrl.closeDatabase()
            server.stop(0)
        }
    }

    @Test
    fun `approve and reject use current session and update the journal`(
        @TempDir dir: Path,
    ) {
        val (file, ctrl, draft) = openRubDraftFixture(dir)
        try {
            val ids = (1..2).map { n -> submitInboxDrafts(file, listOf(draft), "req$n").single() }
            ctrl
                .agentInbox()
                .getValue("entries")
                .jsonArray.size shouldBe 2
            ctrl
                .approveAgentInbox(ids[0])
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 1
            ctrl
                .approveAgentInbox(ids[0])
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
            ctrl
                .rejectAgentInbox(ids[1])
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            ctrl
                .agentInbox()
                .getValue("entries")
                .jsonArray.size shouldBe 0
            (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 1
        } finally {
            ctrl.closeDatabase()
        }
    }

    // The duplicate control over agent drafts (dev_plan.md «Контроль дублей»).

    @Test
    fun `the inbox list flags a draft that looks like a journal row and the report names it for the window`(
        @TempDir dir: Path,
    ) {
        draftWithTwin(dir).use { (ctrl, draftId, twinId) ->
            val entry =
                ctrl
                    .agentInbox()
                    .getValue("entries")
                    .jsonArray
                    .single()
                    .jsonObject
            entry
                .getValue(
                    "possibleDuplicates",
                ).jsonArray
                .single()
                .jsonObject
                .getValue("id")
                .jsonPrimitive.long shouldBe
                twinId
            // Interrupted approvals are listed without the flag — they are not to be confirmed again blindly.
            ctrl
                .agentInboxRecovery()
                .getValue("entries")
                .jsonArray.size shouldBe 0
            ctrl.agentInboxDraft(draftId)!!.comment shouldBe "test"
            ctrl.agentInboxDraft("no-such-id") shouldBe null
            val report = ctrl.agentInboxDuplicateReport(draftId)!!
            report.findings
                .single()
                .rows
                .single()
                .operation.id shouldBe twinId
            ctrl.agentInboxDuplicateReport("no-such-id") shouldBe null
        }
    }

    @Test
    fun `confirming with keep-and-enrich fills the journal row and writes no new operation`(
        @TempDir dir: Path,
    ) {
        draftWithTwin(dir).use { (ctrl, draftId, twinId) ->
            val session =
                DuplicateSession(
                    listOf(DuplicateCandidate(Strings.INBOX_DRAFT, ctrl.agentInboxDraft(draftId)!!)),
                    ctrl.agentInboxDuplicateReport(draftId)!!,
                    DuplicateSource.INBOX,
                )
            val finding = session.next()!!
            session.changes(finding).map { it.field } shouldBe listOf(EnrichField.COMMENT)
            session.decide(finding, DuplicateAction.KEEP_OLD)

            val result = ctrl.approveAgentInbox(draftId, session.plan())
            result.getValue("ok").jsonPrimitive.boolean shouldBe true
            result.getValue("written").jsonPrimitive.boolean shouldBe false
            val dataset = (ctrl.state.value as AppState.Ready).dataset
            dataset.operations.size shouldBe 1
            dataset.operations.single().comment shouldBe "test"
            // The journal the window shows follows the enrichment.
            ctrl.journal.applyFilter(JournalFilter.NONE)
            ctrl.journal.state.value.rows
                .single()
                .operation.comment shouldBe "test"
            ctrl
                .agentInbox()
                .getValue("entries")
                .jsonArray.size shouldBe 0
            twinId shouldBe dataset.operations.single().id
        }
    }

    @Test
    fun `confirming with replace deletes the old row and writes the draft in one change`(
        @TempDir dir: Path,
    ) {
        draftWithTwin(dir).use { (ctrl, draftId, twinId) ->
            val result = ctrl.approveAgentInbox(draftId, DuplicatePlan(inserts = setOf(0), softDeletes = setOf(twinId)))
            result.getValue("ok").jsonPrimitive.boolean shouldBe true
            result.getValue("written").jsonPrimitive.boolean shouldBe true
            result
                .getValue("replacedRows")
                .jsonArray
                .single()
                .jsonPrimitive.long shouldBe twinId
            val dataset = (ctrl.state.value as AppState.Ready).dataset
            dataset.operations.size shouldBe 2
            dataset.operations.single { it.id == twinId }.deleted shouldBe true
            dataset.operations.single { it.id != twinId }.date shouldBe LocalDate.of(2026, 1, 5)
            ctrl
                .readHistory()
                .single {
                    it.changeSet.id.toString() ==
                        result.getValue("changeSetId").jsonPrimitive.content
                }.changeSet.ops.size shouldBe
                2
        }
    }

    @Test
    fun `an answer naming a row that is gone changes nothing and leaves the draft pending`(
        @TempDir dir: Path,
    ) {
        draftWithTwin(dir).use { (ctrl, draftId, _) ->
            val result =
                ctrl.approveAgentInbox(
                    draftId,
                    DuplicatePlan(inserts = setOf(0), softDeletes = setOf(Long.MAX_VALUE)),
                )
            result.getValue("ok").jsonPrimitive.boolean shouldBe false
            ctrl
                .agentInbox()
                .getValue("entries")
                .jsonArray.size shouldBe 1
            ctrl.agentInboxDraft(draftId)!!.comment shouldBe "test"
            (ctrl.state.value as AppState.Ready).dataset.operations.count { !it.deleted } shouldBe 1
        }
    }

    @Test
    fun `batch approve and reject handle multiple selected drafts together`(
        @TempDir dir: Path,
    ) {
        val (file, ctrl, base) = openRubDraftFixture(dir)
        try {
            val ids =
                submitInboxDrafts(
                    file,
                    listOf(base.copy(comment = "a"), base.copy(comment = "b"), base.copy(comment = "c")),
                    "batch",
                )
            val approved = ctrl.approveAgentInbox(ids.take(2))
            approved.getValue("ok").jsonPrimitive.boolean shouldBe true
            approved.getValue("count").jsonPrimitive.int shouldBe 2
            (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 2
            ctrl
                .agentInbox()
                .getValue("entries")
                .jsonArray.size shouldBe 1

            val rejected = ctrl.rejectAgentInbox(listOf(ids[2]))
            rejected.getValue("ok").jsonPrimitive.boolean shouldBe true
            ctrl
                .agentInbox()
                .getValue("entries")
                .jsonArray.size shouldBe 0
            (ctrl.state.value as AppState.Ready).dataset.operations.size shouldBe 2
        } finally {
            ctrl.closeDatabase()
        }
    }

    @Test
    fun `updateAgentInboxDraft updates inbox draft and duplicate hints without modifying the database`(
        @TempDir dir: Path,
    ) {
        draftWithTwin(dir).use { (ctrl, draftId, twinId) ->
            val initial = ctrl.agentInboxDraft(draftId)!!
            val edited = initial.copy(amount = BigDecimal("999.00"), comment = "edited-draft")

            val result = ctrl.updateAgentInboxDraft(draftId, edited)
            result.getValue("ok").jsonPrimitive.boolean shouldBe true
            ctrl.agentInboxDraft(draftId) shouldBe edited
            // Main DB still only has the pre-existing twin row.
            (ctrl.state.value as AppState.Ready).dataset.operations.map { it.id } shouldBe listOf(twinId)

            val entry =
                ctrl
                    .agentInbox()
                    .getValue("entries")
                    .jsonArray
                    .single()
                    .jsonObject
            entry.containsKey("possibleDuplicates") shouldBe false
            entry
                .getValue("preview")
                .jsonObject
                .getValue("comment")
                .jsonPrimitive.content shouldBe "edited-draft"
        }
    }
}
