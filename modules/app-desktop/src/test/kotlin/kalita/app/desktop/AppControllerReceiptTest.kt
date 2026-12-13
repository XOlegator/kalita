// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.agent.api.RECEIPT_STATUS_REJECTED
import kalita.agent.api.RECEIPT_STATUS_SAVED
import kalita.agent.api.ReceiptLearningStore
import kalita.agent.api.ReceiptLine
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptProposalStore
import kalita.agent.api.ReceiptReviewModel
import kalita.core.Dataset
import kalita.core.DuplicateAction
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.EnrichField
import kalita.core.ReceiptDuplicateCheck
import kalita.i18n.I18n
import kalita.presentation.ReceiptDuplicateTexts
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kalita.storage.local.defaultDataDirectory
import kalita.storage.mdb.createDemoFixture
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate

class AppControllerReceiptTest {
    @BeforeEach
    fun forceEnglish() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun resetLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @TempDir
    lateinit var tempDir: Path

    private fun open(): Pair<AppController, ReceiptProposalStore> {
        val dbFile = createDemoFixture(tempDir.resolve("Data.mdb").toFile())
        val ctrl = AppController(AppSettings(tempDir.resolve("config")))
        ctrl.openDatabase(dbFile)
        ctrl.addCurrency("RUB", null)
        ctrl.addBudgetItem(null, "Еда")
        ctrl.addBudgetItem(null, "Дом")
        return ctrl to ReceiptProposalStore(defaultDataDirectory(dbFile))
    }

    private fun proposal(
        ctrl: AppController,
        store: ReceiptProposalStore,
    ): ReceiptProposal {
        val ds = ctrl.currentDatabase()!!
        val items = ds.budgetItems.filter { !it.deleted }
        return store.add(
            ReceiptProposal(
                id = store.newId(),
                createdAt = Instant.now(),
                device = "agent:test",
                clientRequestId = "r",
                merchant = "Магазин",
                date = LocalDate.of(2026, 1, 5),
                currencyId = ds.currencies.first { !it.deleted }.id,
                accountFromId = ds.accounts.first { !it.deleted }.id,
                total = BigDecimal("300.00"),
                note = null,
                imagePath = null,
                lines =
                    listOf(
                        ReceiptLine("Хлеб", BigDecimal("100.00"), items[0].id),
                        ReceiptLine("Сыр", BigDecimal("200.00"), items[1].id),
                    ),
                status = "pending",
                resolution = null,
            ),
        )
    }

    @Test
    fun `saveReceipt writes the lines as operations in one change set and records the decision`() {
        val (ctrl, store) = open()
        val before = ctrl.currentDatabase()!!.operations.size
        val p = proposal(ctrl, store)
        ctrl.pendingReceipts() shouldHaveSize 1

        val model = ReceiptReviewModel(p, ctrl.currentDatabase()!!)
        model.mergeByItem = false
        model.rows[1].budgetItemId = model.rows[0].budgetItemId // the person moved «Сыр» to the same item as «Хлеб»

        ctrl.saveReceipt(model).shouldBeInstanceOf<SubmitResult.Applied>()

        ctrl.currentDatabase()!!.operations.size shouldBe before + 2
        ctrl.pendingReceipts() shouldHaveSize 0
        val saved = store.find(p.id)!!
        saved.status shouldBe RECEIPT_STATUS_SAVED
        saved.resolution!!.savedOperations shouldBe 2
        ReceiptLearningStore(defaultDataDirectory(tempDir.resolve("Data.mdb").toFile()))
            .hints(listOf("Сыр"), "Магазин", ctrl.currentDatabase()!!)
            .single()
            .budgetItemId shouldBe
            model.rows[0].budgetItemId
    }

    @Test
    fun `an incomplete receipt is not written, a rejected one writes nothing`() {
        val (ctrl, store) = open()
        val before = ctrl.currentDatabase()!!.operations.size
        val p = proposal(ctrl, store)
        val model = ReceiptReviewModel(p, ctrl.currentDatabase()!!)
        model.accountFromId = null

        ctrl.saveReceipt(model).shouldBeInstanceOf<SubmitResult.Failed>()
        ctrl.currentDatabase()!!.operations.size shouldBe before

        ctrl.rejectReceipt(p, "не мой чек")
        ctrl.currentDatabase()!!.operations.size shouldBe before
        store.find(p.id)!!.status shouldBe RECEIPT_STATUS_REJECTED
        store.find(p.id)!!.resolution!!.reason shouldBe "не мой чек"
    }

    @Test
    fun `draft survives postponement and the check covers the whole receipt only`() {
        val (ctrl, store) = open()
        val p = proposal(ctrl, store)
        val dataset = ctrl.currentDatabase()!!
        val model = ReceiptReviewModel(p, dataset)
        model.mergeByItem = false
        model.rows[0].text = "Исправлено"
        ctrl.saveReceiptReviewDraft(model)
        val restored = ReceiptReviewModel(store.find(p.id)!!, dataset)
        restored.reviewDraft() shouldBe model.reviewDraft()

        // A bank-style single line on another account matching the receipt total (300), and an
        // unrelated row matching only the first line (100) — only the whole receipt counts.
        val draft = restored.drafts().first()
        ctrl
            .addOperation(
                draft.copy(amount = BigDecimal("300"), accountFrom = 999, budgetItemId = null, comment = "с карты"),
            ).shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl
            .addOperation(
                draft.copy(amount = BigDecimal("100"), accountFrom = 999),
            ).shouldBeInstanceOf<SubmitResult.Applied>()
        val live = ctrl.currentDatabase()!!
        val before = live.operations.size

        val candidates = restored.duplicateCandidates()
        val report = ReceiptDuplicateCheck.check(live, candidates)
        report.clean shouldBe false
        report.findings shouldHaveSize 1
        report.findings.single().candidates shouldBe listOf(0, 1)
        val text = ReceiptDuplicateTexts.report(live, report, restored.rows.size)
        text.contains(Strings.DUPLICATES_EXPAND_LABEL) shouldBe true
        text.contains("will be expanded into individual lines of this receipt.") shouldBe true
        ReceiptDuplicateCheck.check(Dataset.EMPTY, candidates).clean shouldBe true
        ctrl.currentDatabase()!!.operations.size shouldBe before
    }

    @Test
    fun `keeping an already itemized receipt enriches it and skips writing the new receipt`() {
        val (ctrl, store) = open()
        val p = proposal(ctrl, store)
        val model = ReceiptReviewModel(p, ctrl.currentDatabase()!!).also { it.mergeByItem = false }
        val drafts = model.drafts()
        // Same itemized receipt already saved earlier without comments.
        for (d in drafts) {
            ctrl
                .addOperation(d.copy(comment = null, counterpartyId = null))
                .shouldBeInstanceOf<SubmitResult.Applied>()
        }
        val report = ReceiptDuplicateCheck.check(ctrl.currentDatabase()!!, model.duplicateCandidates())
        val session = DuplicateSession(model.duplicateCandidates(), report, DuplicateSource.RECEIPT)
        val finding = session.next()!!
        finding.rows shouldHaveSize 2

        session.decide(finding, DuplicateAction.KEEP_OLD)
        val plan = session.plan()
        plan.inserts shouldBe emptySet()
        plan.updates.values.any { EnrichField.COMMENT in it || EnrichField.COUNTERPARTY in it } shouldBe true
        val before = ctrl.currentDatabase()!!.operations.size
        ctrl.saveReceipt(model, plan).shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl.currentDatabase()!!.operations.size shouldBe before
        ctrl.pendingReceipts() shouldHaveSize 0
    }

    @Test
    fun `replace deletes the single summary row it expands and writes the receipt lines`() {
        val (ctrl, store) = open()
        val p = proposal(ctrl, store)
        val model = ReceiptReviewModel(p, ctrl.currentDatabase()!!).also { it.mergeByItem = false }
        val draft = model.drafts().first()
        ctrl
            .addOperation(draft.copy(amount = BigDecimal("300"), budgetItemId = null, comment = null))
            .shouldBeInstanceOf<SubmitResult.Applied>()
        val summaryId =
            ctrl
                .currentDatabase()!!
                .operations
                .first {
                    it.comment == null &&
                        it.amount?.compareTo(BigDecimal("300")) == 0
                }.id

        val report = ReceiptDuplicateCheck.check(ctrl.currentDatabase()!!, model.duplicateCandidates())
        val session = DuplicateSession(model.duplicateCandidates(), report, DuplicateSource.RECEIPT)
        while (true) {
            val finding = session.next() ?: break
            session.decide(finding, DuplicateAction.REPLACE)
        }
        val plan = session.plan()
        plan.inserts shouldBe setOf(0, 1)
        plan.softDeletes shouldBe setOf(summaryId)

        val size = ctrl.currentDatabase()!!.operations.size
        ctrl.saveReceipt(model, plan).shouldBeInstanceOf<SubmitResult.Applied>()
        val after = ctrl.currentDatabase()!!
        after.operations.size shouldBe size + 2
        after.operations.first { it.id == summaryId }.deleted shouldBe true
        ctrl.pendingReceipts() shouldHaveSize 0
    }
}
