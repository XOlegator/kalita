// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.agent.api.InboxDisplayNode
import kalita.agent.api.inboxDuplicatesHint
import kalita.core.DuplicateAction
import kalita.core.DuplicateCandidate
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.OperationDraft
import kalita.i18n.I18n
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kalita.storage.local.defaultDataDirectory
import kalita.storage.mdb.createDemoFixture
import kotlinx.serialization.json.boolean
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
import java.time.LocalDate

class AgentInboxTest {
    @BeforeEach
    fun pinSourceLanguage() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun restoreLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @Test
    fun `approval rejection and recovery use the open session`(
        @TempDir dir: Path,
    ) {
        val privateDir = dir.resolve("private").toFile().apply { mkdirs() }
        val fixture = createDemoFixture(dir.resolve("picked.mdb").toFile(), operationCount = 1)
        val controller = AndroidAppController(privateDir)
        fixture.inputStream().use { controller.importAndOpen(it) }
        controller.addCurrency("Рубль", null)
        controller.addBudgetItem(null, "Статья")
        val inbox = defaultDataDirectory(privateDir.resolve("Data.mdb")).resolve("inbox.jsonl")
        inbox.parentFile!!.mkdirs()
        val dataset = (controller.state.value as AndroidAppState.Ready).dataset

        fun entry(
            id: String,
            status: String,
        ) =
            """{"id":"$id","createdAt":"2026-01-01T00:00:00Z","device":"agent:test","clientRequestId":"r","status":"$status","draft":{"date":"2026-11-07","amount":"150","typeId":2,"currencyId":${dataset.currencies.first().id},"budgetItemId":${dataset.budgetItems.first().id},"accountFrom":1}}"""
        inbox.writeText(listOf(entry("a", "pending"), entry("b", "pending"), entry("c", "applying")).joinToString("\n"))
        controller
            .agentInbox()
            .first
            .getValue("entries")
            .jsonArray.size shouldBe 2
        controller
            .agentInbox()
            .second
            .getValue("entries")
            .jsonArray.size shouldBe 1
        val before = (controller.state.value as AndroidAppState.Ready).dataset.operations.size
        val approval = controller.processAgentInbox("a", "approve")
        check(approval.getValue("ok").jsonPrimitive.boolean) { approval.toString() }
        (controller.state.value as AndroidAppState.Ready).dataset.operations.size shouldBe before + 1
        controller
            .processAgentInbox("a", "approve")
            .getValue("ok")
            .jsonPrimitive.boolean shouldBe false
        controller
            .processAgentInbox("b", "reject")
            .getValue("ok")
            .jsonPrimitive.boolean shouldBe true
        controller
            .processAgentInbox("c", "notCommitted")
            .getValue("ok")
            .jsonPrimitive.boolean shouldBe true
        controller
            .agentInbox()
            .first
            .getValue("entries")
            .jsonArray.size shouldBe 1
        controller
            .processAgentInbox("c", "reject")
            .getValue("ok")
            .jsonPrimitive.boolean shouldBe true
        controller.closeDatabase()
    }

    /**
     * An open database, the agent draft «из чека» (150, 07.11) pending as `a`, and its twin in
     * the journal (09.11, no comment).
     */
    private data class DraftWithTwin(
        val controller: AndroidAppController,
        val draft: OperationDraft,
        val twinId: Long,
    )

    private fun draftWithTwin(dir: Path): DraftWithTwin {
        val privateDir = dir.resolve("private").toFile().apply { mkdirs() }
        val fixture = createDemoFixture(dir.resolve("picked.mdb").toFile(), operationCount = 0)
        val controller = AndroidAppController(privateDir)
        fixture.inputStream().use { controller.importAndOpen(it) }
        controller.addCurrency("Рубль", null)
        controller.addBudgetItem(null, "Статья")
        val dataset = (controller.state.value as AndroidAppState.Ready).dataset
        val draft =
            OperationDraft(
                date = LocalDate.of(2026, 11, 7),
                amount = BigDecimal("150"),
                typeId = 2,
                currencyId = dataset.currencies.first().id,
                budgetItemId = dataset.budgetItems.first().id,
                accountFrom = 1,
                comment = "из чека",
            )
        controller
            .addOperation(
                draft.copy(date = LocalDate.of(2026, 11, 9), comment = null),
            ).shouldBeInstanceOf<SubmitResult.Applied>()
        val twinId =
            (controller.state.value as AndroidAppState.Ready)
                .dataset.operations
                .single()
                .id
        val inbox = defaultDataDirectory(privateDir.resolve("Data.mdb")).resolve("inbox.jsonl")
        inbox.parentFile!!.mkdirs()
        inbox.writeText(
            """{"id":"a","createdAt":"2026-01-01T00:00:00Z","device":"agent:test",""" +
                """"clientRequestId":"r","status":"pending","draft":{"date":"2026-11-07",""" +
                """"amount":"150","typeId":2,"currencyId":${draft.currencyId},""" +
                """"budgetItemId":${draft.budgetItemId},"accountFrom":1,"comment":"из чека"}}""",
        )
        return DraftWithTwin(controller, draft, twinId)
    }

    @Test
    fun `the inbox flags a pending draft that looks like a journal row`(
        @TempDir dir: Path,
    ) {
        val (controller, draft, twinId) = draftWithTwin(dir)
        try {
            val entry =
                controller
                    .agentInbox()
                    .first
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
            inboxDuplicatesHint(entry) shouldBe "#$twinId 09.11.2026 · 150.00"
            controller.agentInboxDraft("a") shouldBe draft
            controller.agentInboxDraft("missing") shouldBe null
            val report = controller.agentInboxDuplicateReport("a")!!
            report.findings
                .single()
                .rows
                .single()
                .operation.id shouldBe twinId
            controller.agentInboxDuplicateReport("missing") shouldBe null
        } finally {
            controller.closeDatabase()
        }
    }

    @Test
    fun `confirming with keep-and-enrich fills the journal row instead of writing the draft`(
        @TempDir dir: Path,
    ) {
        val (controller, draft, twinId) = draftWithTwin(dir)
        try {
            val session =
                DuplicateSession(
                    listOf(DuplicateCandidate(Strings.INBOX_DRAFT, draft)),
                    controller.agentInboxDuplicateReport("a")!!,
                    DuplicateSource.INBOX,
                )
            session.decide(session.next()!!, DuplicateAction.KEEP_OLD)
            val result = controller.processAgentInbox("a", "approve", session.plan())
            check(result.getValue("ok").jsonPrimitive.boolean) { result.toString() }
            result.getValue("written").jsonPrimitive.boolean shouldBe false
            val after = (controller.state.value as AndroidAppState.Ready).dataset
            after.operations.single().id shouldBe twinId
            after.operations.single().comment shouldBe "из чека"
            controller
                .agentInbox()
                .first
                .getValue("entries")
                .jsonArray.size shouldBe 0
        } finally {
            controller.closeDatabase()
        }
    }

    @Test
    fun `confirming with replace deletes the old row and writes the draft`(
        @TempDir dir: Path,
    ) {
        val (controller, _, twinId) = draftWithTwin(dir)
        try {
            val result =
                controller.processAgentInbox(
                    "a",
                    "approve",
                    DuplicatePlan(inserts = setOf(0), softDeletes = setOf(twinId)),
                )
            check(result.getValue("ok").jsonPrimitive.boolean) { result.toString() }
            result.getValue("written").jsonPrimitive.boolean shouldBe true
            val after = (controller.state.value as AndroidAppState.Ready).dataset
            after.operations.size shouldBe 2
            after.operations.single { it.id == twinId }.deleted shouldBe true
            after.operations.single { it.id != twinId }.comment shouldBe "из чека"
        } finally {
            controller.closeDatabase()
        }
    }

    @Test
    fun `an answer naming a row that is gone leaves the draft pending`(
        @TempDir dir: Path,
    ) {
        val (controller, _, _) = draftWithTwin(dir)
        try {
            val result =
                controller.processAgentInbox(
                    "a",
                    "approve",
                    DuplicatePlan(inserts = setOf(0), softDeletes = setOf(Long.MAX_VALUE)),
                )
            result.getValue("ok").jsonPrimitive.boolean shouldBe false
            controller
                .agentInbox()
                .first
                .getValue("entries")
                .jsonArray.size shouldBe 1
            (controller.state.value as AndroidAppState.Ready).dataset.operations.count { !it.deleted } shouldBe 1
        } finally {
            controller.closeDatabase()
        }
    }

    @Test
    fun `unifiedInbox updateAgentInboxDraft and batch group approval work together`(
        @TempDir dir: Path,
    ) {
        val (controller, draft, _) = draftWithTwin(dir)
        try {
            val dataDir = defaultDataDirectory(dir.resolve("private/Data.mdb").toFile())
            val inboxFile = dataDir.resolve("inbox.jsonl")
            val updated = draft.copy(comment = "обновлённый")
            controller
                .updateAgentInboxDraft("a", updated)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            controller.agentInboxDraft("a")?.comment shouldBe "обновлённый"
            controller.pendingInboxCount() shouldBe 1
            controller
                .inboxEntryProposal("a")
                ?.lines
                ?.single()
                ?.text shouldBe "обновлённый"
            controller.inboxHasBankTx("a") shouldBe false

            val line2 =
                """{"id":"g1","createdAt":"2026-01-02T00:00:00Z","device":"import:raif","clientRequestId":"g",""" +
                    """"status":"pending","draft":{"date":"2026-11-08","amount":"75",""" +
                    """"typeId":2,"currencyId":${draft.currencyId},"budgetItemId":${draft.budgetItemId},""" +
                    """"accountFrom":1},"bankTx":{"source":"import:raif","externalId":"tx-1","bankAccount":"card",""" +
                    """"postedAt":"2026-11-08","amount":"-75","currency":"RUB","description":"Кофе"}}"""
            inboxFile.appendText("\n$line2\n")
            controller.pendingInboxCount() shouldBe 2
            val snap = controller.unifiedInbox()!!
            snap.hasBankStatements shouldBe true
            snap.nodes.any { it is InboxDisplayNode.SingleEntry && it.id == "g1" } shouldBe true
            controller.inboxHasBankTx("g1") shouldBe true

            controller
                .processAgentInbox(listOf("a", "g1"), "approve", DuplicatePlan(inserts = setOf(0, 1)))
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            controller.pendingInboxCount() shouldBe 0
        } finally {
            controller.closeDatabase()
        }
    }
}
