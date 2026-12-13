// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.agent.api.RECEIPT_STATUS_REJECTED
import kalita.agent.api.RECEIPT_STATUS_SAVED
import kalita.agent.api.ReceiptImage
import kalita.agent.api.ReceiptLine
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptProposalStore
import kalita.agent.api.ReceiptReviewModel
import kalita.agent.api.RecognizerConfig
import kalita.agent.api.VisionProvider
import kalita.agent.api.VisionTransport
import kalita.agent.api.exportJson
import kalita.core.DuplicateAction
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.i18n.I18n
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kalita.storage.local.defaultDataDirectory
import kalita.storage.mdb.createDemoFixture
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// The receipt review window's controller half (dev_plan.md §12.19) — plain JVM, like the rest.
class AndroidAppControllerReceiptTest {
    @BeforeEach
    fun forceEnglish() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun resetLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    private class MemorySecrets : kalita.platform.SecretStore {
        private val map = HashMap<String, String>()

        override fun get(key: String) = map[key]

        override fun put(
            key: String,
            value: String,
        ) {
            map[key] = value
        }

        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private fun open(tempDir: Path): AndroidAppController {
        val fixture = createDemoFixture(tempDir.resolve("picked.mdb").toFile(), operationCount = 1)
        val controller = AndroidAppController(tempDir.resolve("private").toFile().apply { mkdirs() }, MemorySecrets())
        fixture.inputStream().use { controller.importAndOpen(it) }
        controller.addCurrency("RUB", null)
        controller.addBudgetItem(null, "Еда")
        controller.addBudgetItem(null, "Дом")
        return controller
    }

    /** A proposal file as `kalita receipt propose` leaves it on the agent's machine. */
    private fun proposalFile(
        tempDir: Path,
        controller: AndroidAppController,
    ): File {
        val ds = (controller.state.value as AndroidAppState.Ready).dataset
        val items = ds.budgetItems.filter { !it.deleted }
        val agentDir = tempDir.resolve("agent").toFile()
        val store = ReceiptProposalStore(agentDir)
        val p =
            store.add(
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
        val exported = agentDir.apply { mkdirs() }.resolve("${p.id}.json")
        exported.writeText(store.exportJson(p))
        return exported
    }

    @Test
    fun `an imported receipt is pending, saving writes one change set and records the decision`(
        @TempDir tempDir: Path,
    ) {
        val controller = open(tempDir)
        val file = proposalFile(tempDir, controller)
        val before = (controller.state.value as AndroidAppState.Ready).dataset.operations.size

        val imported = file.inputStream().use { controller.importReceipt(it) }!!
        controller.pendingReceipts() shouldHaveSize 1

        val dataset = (controller.state.value as AndroidAppState.Ready).dataset
        val model = ReceiptReviewModel(imported, dataset).also { it.mergeByItem = false }
        controller.saveReceipt(model).shouldBeInstanceOf<SubmitResult.Applied>()

        (controller.state.value as AndroidAppState.Ready).dataset.operations.size shouldBe before + 2
        controller.pendingReceipts() shouldHaveSize 0
        val dir = defaultDataDirectory(File(tempDir.resolve("private").toFile(), "Data.mdb"))
        ReceiptProposalStore(dir).find(imported.id)!!.status shouldBe RECEIPT_STATUS_SAVED
    }

    @Test
    fun `re-importing a decided receipt does not reopen it, a foreign file is refused`(
        @TempDir tempDir: Path,
    ) {
        val controller = open(tempDir)
        val file = proposalFile(tempDir, controller)
        val imported = file.inputStream().use { controller.importReceipt(it) }!!
        controller.rejectReceipt(imported, " не мой ")

        val again = file.inputStream().use { controller.importReceipt(it) }!!
        again.status shouldBe RECEIPT_STATUS_REJECTED
        controller.pendingReceipts() shouldHaveSize 0
        "не чек".byteInputStream().use { controller.importReceipt(it) } shouldBe null
    }

    @Test
    fun `saving is refused while the receipt does not add up to valid operations`(
        @TempDir tempDir: Path,
    ) {
        val controller = open(tempDir)
        val imported = proposalFile(tempDir, controller).inputStream().use { controller.importReceipt(it) }!!
        val dataset = (controller.state.value as AndroidAppState.Ready).dataset
        val model = ReceiptReviewModel(imported, dataset).also { it.rows[0].budgetItemId = null }

        controller.saveReceipt(model).shouldBeInstanceOf<SubmitResult.Failed>()
        controller.pendingReceipts() shouldHaveSize 1
    }

    @Test
    fun `duplicate operations go through the universal resolution and deferral keeps the warning`(
        @TempDir tempDir: Path,
    ) {
        val controller = open(tempDir)
        val imported = proposalFile(tempDir, controller).inputStream().use { controller.importReceipt(it) }!!
        val initial = (controller.state.value as AndroidAppState.Ready).dataset
        val model =
            ReceiptReviewModel(imported, initial).also {
                it.mergeByItem = false
                it.merchant = "Исправлено"
            }
        val drafts = model.drafts()
        // An unrelated row matching only the receipt's first line (100) is ignored; a bank-style
        // single line matching the whole receipt (300) is detected as an expansion candidate.
        controller.addOperation(drafts[0]).shouldBeInstanceOf<SubmitResult.Applied>()
        controller
            .addOperation(
                drafts[0].copy(
                    amount = BigDecimal("300"),
                    accountFrom = null,
                    budgetItemId = null,
                    comment = "с карты",
                ),
            ).shouldBeInstanceOf<SubmitResult.Applied>()
        val before = (controller.state.value as AndroidAppState.Ready).dataset.operations.size

        val report = controller.receiptDuplicateReport(model)
        report.clean shouldBe false
        report.findings shouldHaveSize 1
        report.findings.single().candidates shouldBe listOf(0, 1)
        val session = DuplicateSession(model.duplicateCandidates(), report, DuplicateSource.RECEIPT)
        while (true) {
            val finding = session.next() ?: break
            session.decide(finding, DuplicateAction.REPLACE)
        }

        val plan = session.plan()
        plan.inserts shouldBe setOf(0, 1)
        plan.softDeletes shouldHaveSize 1
        controller.saveReceipt(model, plan).shouldBeInstanceOf<SubmitResult.Applied>()
        val after = (controller.state.value as AndroidAppState.Ready).dataset
        after.operations.size shouldBe before + 2
        after.operations.filter { it.id in plan.softDeletes }.all { it.deleted } shouldBe true
        controller.pendingReceipts() shouldHaveSize 0

        // Deferring keeps the person's edits and the rendered duplicates warning.
        val again = proposalFile(tempDir, controller).inputStream().use { controller.importReceipt(it) }!!
        val reopenedModel =
            ReceiptReviewModel(again, (controller.state.value as AndroidAppState.Ready).dataset).also {
                it.merchant =
                    "Исправлено"
            }
        controller.deferReceipt(reopenedModel).isSuccess shouldBe true
        val stored = controller.pendingReceipts().single()
        stored.reviewDraft!!.merchant shouldBe "Исправлено"
        stored.reviewDraft!!
            .duplicateWarning
            .orEmpty()
            .contains(Strings.DUPLICATES_RECEIPT_HEADER) shouldBe true
        controller.rejectReceipt(stored, "дубль")
        controller.closeDatabase()
    }

    @Test
    fun `group matches cover the receipt total, whole documents only`(
        @TempDir tempDir: Path,
    ) {
        val controller = open(tempDir)
        val imported = proposalFile(tempDir, controller).inputStream().use { controller.importReceipt(it) }!!
        val dataset = (controller.state.value as AndroidAppState.Ready).dataset
        val model = ReceiptReviewModel(imported, dataset).also { it.mergeByItem = false }
        val draft = model.drafts().first()

        fun row(
            id: Long,
            amount: String,
            source: String = "Магазин",
        ) = kalita.core.Operation(
            id,
            draft.date,
            BigDecimal(amount),
            draft.currencyId,
            draft.budgetItemId,
            draft.typeId,
            accountFrom = draft.accountFrom,
            comment = "$source: позиция $id",
        )
        val candidates = model.duplicateCandidates()
        // The same receipt entered earlier as four lines of one document: no line of it equals a
        // new line, together they are the receipt's total (300).
        val searchDataset =
            kalita.core.Dataset(
                operations = listOf(row(1, "20"), row(2, "40"), row(3, "40"), row(4, "200")),
            )
        val report =
            kalita.core.ReceiptDuplicateCheck.check(
                searchDataset,
                candidates,
            )
        report.findings.any { it.candidates == listOf(0, 1) && it.rows.size == 4 } shouldBe true
        report.truncated shouldBe false
        val text = kalita.presentation.ReceiptDuplicateTexts.report(searchDataset, report, model.rows.size)
        text.contains(Strings.DUPLICATES_REPEAT_LABEL) shouldBe true
        text.contains("receipt already entered by line items") shouldBe true
        // Parts of another receipt never add up to the total of the new one.
        val other =
            kalita.core.Dataset(
                operations =
                    listOf(
                        row(11, "20", "Другой магазин"),
                        row(12, "80", "Другой магазин"),
                        row(13, "250", "Другой магазин"),
                    ),
            )
        kalita.core.ReceiptDuplicateCheck
            .check(other, candidates)
            .clean shouldBe
            true
        kalita.core.ReceiptDuplicateCheck
            .check(
                kalita.core.Dataset(),
                candidates,
            ).clean shouldBe
            true
        controller.closeDatabase()
    }

    @Test
    fun `recognition needs a saved config, then photos become a pending receipt that saves into the journal`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        val ds = (controller.state.value as AndroidAppState.Ready).dataset
        val item = ds.budgetItems.first { !it.deleted }.id
        controller.recognizeReceipt(listOf(ReceiptImage(byteArrayOf(1)))).isFailure shouldBe true

        controller.saveRecognizerConfig(
            RecognizerConfig(VisionProvider.Anthropic, "https://api.anthropic.com", "m", "KEY"),
        )
        controller.recognizerConfig()!!.apiKey shouldBe "KEY"
        val text =
            """{"merchant":"Лавка","date":"2026-01-05","total":"150",""" +
                """"lines":[{"text":"Хлеб","amount":"150.00","budgetItemId":$item}]}"""
        controller.visionTransport =
            VisionTransport { _, _, _ ->
                """{"content":[{"type":"text","text":${kotlinx.serialization.json.JsonPrimitive(text)}}]}"""
            }

        val proposal =
            controller
                .recognizeReceipt(
                    listOf(ReceiptImage(byteArrayOf(1)), ReceiptImage(byteArrayOf(2))),
                ).getOrThrow()
        controller.pendingReceipts().map { it.id } shouldBe listOf(proposal.id)
        controller.receiptFrames(controller.pendingReceipts().single()).map { it.readBytes().toList() } shouldBe
            listOf(listOf<Byte>(1), listOf<Byte>(2))

        val before = ds.operations.size
        val model = ReceiptReviewModel(proposal, (controller.state.value as AndroidAppState.Ready).dataset)
        model.accountFromId = ds.accounts.first { !it.deleted }.id
        controller.saveReceipt(model).shouldBeInstanceOf<SubmitResult.Applied>()
        (controller.state.value as AndroidAppState.Ready).dataset.operations.size shouldBe before + 1
        controller.pendingReceipts() shouldHaveSize 0
        controller.receiptFrames(proposal) shouldBe emptyList()
    }

    @Test
    fun `decided receipt frames are cleaned and pending frames are preserved`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        val reply = """{"lines":[{"text":"Хлеб","amount":"1"}]}"""
        val rejected = controller.importRecognizedReply(reply, listOf(ReceiptImage(byteArrayOf(1)))).getOrThrow()
        val pending = controller.importRecognizedReply(reply, listOf(ReceiptImage(byteArrayOf(2)))).getOrThrow()
        controller.rejectReceipt(rejected, null)
        controller.receiptFrames(rejected) shouldBe emptyList()

        val directory = defaultDataDirectory(File(tempDir.resolve("private").toFile(), "Data.mdb"))
        ReceiptFrameStore(directory).save(rejected.id, listOf(ReceiptImage(byteArrayOf(3))))
        controller.pendingReceipts().map { it.id } shouldBe listOf(pending.id)
        controller.receiptFrames(rejected) shouldBe emptyList()
        controller
            .receiptFrames(pending)
            .single()
            .readBytes()
            .toList() shouldBe listOf<Byte>(2)
        controller.closeDatabase()
    }

    @Test
    fun `orphan frames are removed without deleting frames for unreadable proposals`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        val directory = defaultDataDirectory(File(tempDir.resolve("private").toFile(), "Data.mdb"))
        val frames = ReceiptFrameStore(directory)
        val orphan =
            java.util.UUID
                .randomUUID()
                .toString()
        val damaged =
            java.util.UUID
                .randomUUID()
                .toString()
        frames.save(orphan, listOf(ReceiptImage(byteArrayOf(1))))
        frames.save(damaged, listOf(ReceiptImage(byteArrayOf(2))))
        File(directory, "receipt-proposals").apply { mkdirs() }.resolve("$damaged.json").writeText("invalid")

        controller.pendingReceipts() shouldHaveSize 0
        frames.frames(orphan) shouldBe emptyList()
        frames
            .frames(damaged)
            .single()
            .readBytes()
            .toList() shouldBe listOf<Byte>(2)
        controller.pendingReceipts() shouldHaveSize 0
        controller.closeDatabase()
    }

    @Test
    fun `cleanup preserves frames while proposal is being published`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        val directory = defaultDataDirectory(File(tempDir.resolve("private").toFile(), "Data.mdb"))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        controller.beforeReceiptPublication = {
            entered.countDown()
            release.await()
        }
        val worker = Executors.newCachedThreadPool().asCoroutineDispatcher()
        val job =
            async(worker) {
                controller.importRecognizedReply(
                    """{"lines":[{"text":"Хлеб","amount":"1"}]}""",
                    listOf(ReceiptImage(byteArrayOf(1))),
                )
            }
        val proposal =
            try {
                withContext(worker) { entered.await(10, TimeUnit.SECONDS) } shouldBe true
                controller.pendingReceipts() shouldHaveSize 0
                File(directory, "android-receipt-frames").listFiles()!!.size shouldBe 1
                release.countDown()
                job.await().getOrThrow()
            } finally {
                release.countDown()
                worker.close()
            }
        controller
            .receiptFrames(proposal)
            .single()
            .readBytes()
            .toList() shouldBe listOf<Byte>(1)
        controller.closeDatabase()
    }

    @Test
    fun `a failing service surfaces as a readable error and leaves nothing pending`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        controller.saveRecognizerConfig(RecognizerConfig(VisionProvider.OpenAiCompatible, "https://x", "m", "K"))
        controller.visionTransport =
            VisionTransport { _, _, _ -> throw kalita.agent.api.RecognitionException("Нет связи") }
        val e = controller.recognizeReceipt(listOf(ReceiptImage(byteArrayOf(1)))).exceptionOrNull()!!
        e.message shouldBe "Нет связи"
        controller.pendingReceipts() shouldHaveSize 0
    }

    @Test
    fun `cancelling recognition before the transport returns does not queue a receipt`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        controller.saveRecognizerConfig(RecognizerConfig(VisionProvider.OpenAiCompatible, "https://x", "m", "K"))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        controller.visionTransport =
            VisionTransport { _, _, _ ->
                started.countDown()
                while (true) {
                    try {
                        release.await()
                        break
                    } catch (_: InterruptedException) {
                        // Model a blocking transport that does not respond to interruption.
                    }
                }
                """{"choices":[{"message":{"content":"{\"lines\":[{\"text\":\"Хлеб\",\"amount\":\"1\"}]}"}}]}"""
            }
        val worker = Executors.newCachedThreadPool().asCoroutineDispatcher()
        val job = launch { controller.recognizeReceipt(listOf(ReceiptImage(byteArrayOf(1)))) }
        try {
            withContext(worker) { started.await(10, TimeUnit.SECONDS) } shouldBe true
            job.cancel()
        } finally {
            release.countDown()
            worker.close()
        }
        job.join()
        controller.pendingReceipts() shouldHaveSize 0
    }

    @Test
    fun `a pasted chat answer works without any key, with fences and prose around it`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        val ds = (controller.state.value as AndroidAppState.Ready).dataset
        val item = ds.budgetItems.first { !it.deleted }.id
        val prompt = controller.manualReceiptPrompt(2)!!
        (prompt.contains("budgetItemId") && prompt.contains("these 2 images")) shouldBe true
        controller.recognizerConfig() shouldBe null

        val reply =
            """
            Вот результат:
            ```json
            {"merchant":"Лавка","date":"2026-01-05","lines":[{"text":"Хлеб","amount":"150,00","budgetItemId":$item}]}
            ```
            """.trimIndent()
        val proposal =
            controller
                .importRecognizedReply(
                    reply,
                    listOf(ReceiptImage(byteArrayOf(3)), ReceiptImage(byteArrayOf(4))),
                ).getOrThrow()
        proposal.lines
            .single()
            .amount
            .compareTo(BigDecimal("150")) shouldBe 0
        controller.pendingReceipts().map { it.id } shouldBe listOf(proposal.id)
        controller.receiptFrames(controller.pendingReceipts().single()).map { it.readBytes().toList() } shouldBe
            listOf(listOf<Byte>(3), listOf<Byte>(4))

        controller.closeDatabase()
        val reopened = AndroidAppController(tempDir.resolve("private").toFile(), MemorySecrets())
        reopened.openIfExists()
        reopened.receiptFrames(reopened.pendingReceipts().single()).map { it.readBytes().toList() } shouldBe
            listOf(listOf<Byte>(3), listOf<Byte>(4))

        reopened
            .importRecognizedReply(
                "не JSON",
            ).exceptionOrNull()!!
            .shouldBeInstanceOf<kalita.agent.api.RecognitionException>()
        reopened.pendingReceipts() shouldHaveSize 1
        reopened.closeDatabase()
    }

    @Test
    fun `foreign paths and unsafe identifiers are never used as frame paths`(
        @TempDir tempDir: Path,
    ) {
        val controller = open(tempDir)
        val file = proposalFile(tempDir, controller)
        val imported = file.inputStream().use { controller.importReceipt(it) }!!
        val secret = tempDir.resolve("secret.jpg").toFile().apply { writeText("secret") }
        controller.receiptFrames(imported.copy(imagePath = secret.absolutePath)) shouldBe emptyList()
        controller.receiptFrames(imported.copy(id = "../secret", imagePath = secret.absolutePath)) shouldBe emptyList()
        controller.deleteReceiptFrames(imported.copy(id = "../secret")).isFailure shouldBe true
        secret.readText() shouldBe "secret"
    }

    @Test
    fun `deleting frames preserves the proposal and other receipts`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        val reply = """{"lines":[{"text":"Хлеб","amount":"1"}]}"""
        val first = controller.importRecognizedReply(reply, listOf(ReceiptImage(byteArrayOf(1)))).getOrThrow()
        val second = controller.importRecognizedReply(reply, listOf(ReceiptImage(byteArrayOf(2)))).getOrThrow()

        controller.deleteReceiptFrames(first).isSuccess shouldBe true
        controller.receiptFrames(first) shouldBe emptyList()
        controller
            .receiptFrames(second)
            .single()
            .readBytes()
            .toList() shouldBe listOf<Byte>(2)
        controller.pendingReceipts().map { it.id }.toSet() shouldBe setOf(first.id, second.id)
        controller.deleteReceiptFrames(first).isSuccess shouldBe true
        controller.closeDatabase()
    }

    @Test
    fun `frame storage failure leaves no proposal`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        val directory = defaultDataDirectory(File(tempDir.resolve("private").toFile(), "Data.mdb"))
        File(directory, "android-receipt-frames").apply {
            directory.mkdirs()
            writeText("blocked")
        }
        val reply = """{"lines":[{"text":"Хлеб","amount":"1"}]}"""
        val result = controller.importRecognizedReply(reply, listOf(ReceiptImage(byteArrayOf(1))))
        result.isFailure shouldBe true
        controller.saveRecognizerConfig(RecognizerConfig(VisionProvider.OpenAiCompatible, "https://x", "m", "K"))
        controller.visionTransport =
            VisionTransport { _, _, _ ->
                """{"choices":[{"message":{"content":${kotlinx.serialization.json.JsonPrimitive(reply)}}}]}"""
            }
        controller.recognizeReceipt(listOf(ReceiptImage(byteArrayOf(1)))).isFailure shouldBe true
        controller.pendingReceipts() shouldHaveSize 0
    }

    @Test
    fun `failure publishing either kind of proposal cleans frames`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        val directory = defaultDataDirectory(File(tempDir.resolve("private").toFile(), "Data.mdb"))
        File(directory, "inbox.jsonl").mkdirs()
        val reply = """{"lines":[{"text":"Хлеб","amount":"1"}]}"""
        val images = listOf(ReceiptImage(byteArrayOf(1)))
        controller.saveRecognizerConfig(RecognizerConfig(VisionProvider.OpenAiCompatible, "https://x", "m", "K"))
        controller.visionTransport =
            VisionTransport { _, _, _ ->
                """{"choices":[{"message":{"content":${kotlinx.serialization.json.JsonPrimitive(reply)}}}]}"""
            }
        controller.importRecognizedReply(reply, images).isFailure shouldBe true
        controller.recognizeReceipt(images).isFailure shouldBe true
        File(directory, "android-receipt-frames").listFiles()!!.toList() shouldBe emptyList()
        File(directory, "inbox.jsonl").isDirectory shouldBe true
    }

    @Test
    fun `cancellation after frames before publication cleans them`(
        @TempDir tempDir: Path,
    ) = runBlocking<Unit> {
        val controller = open(tempDir)
        val directory = defaultDataDirectory(File(tempDir.resolve("private").toFile(), "Data.mdb"))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        controller.beforeReceiptPublication = {
            entered.countDown()
            release.await()
        }
        val job =
            launch {
                controller.importRecognizedReply(
                    """{"lines":[{"text":"Хлеб","amount":"1"}]}""",
                    listOf(ReceiptImage(byteArrayOf(1))),
                )
            }
        val worker = Executors.newCachedThreadPool().asCoroutineDispatcher()
        try {
            withContext(worker) { entered.await(10, TimeUnit.SECONDS) } shouldBe true
            job.cancel()
        } finally {
            release.countDown()
            worker.close()
        }
        job.join()
        job.isCancelled shouldBe true
        controller.pendingReceipts() shouldHaveSize 0
        File(directory, "android-receipt-frames").listFiles()!!.toList() shouldBe emptyList()
    }

    @Test
    fun `frame id collision never overwrites existing frames`(
        @TempDir tempDir: Path,
    ) {
        val store = ReceiptFrameStore(tempDir.toFile())
        val id =
            java.util.UUID
                .randomUUID()
                .toString()
        store.save(id, listOf(ReceiptImage(byteArrayOf(1))))
        runCatching { store.save(id, listOf(ReceiptImage(byteArrayOf(2)))) }.isFailure shouldBe true
        store
            .frames(id)
            .single()
            .readBytes()
            .toList() shouldBe listOf<Byte>(1)
    }
}
