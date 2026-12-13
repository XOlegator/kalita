// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kalita.core.DuplicateAction
import kalita.core.OperationDraft
import kalita.plugin.api.BankTransaction
import kalita.plugin.reconcile.BankMappingStore
import kalita.plugin.reconcile.BankTransactionInbox
import kalita.plugin.reconcile.LinkKind
import kalita.plugin.reconcile.ReconLink
import kalita.plugin.reconcile.ReconLinkStore
import kalita.plugin.reconcile.key
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate

class UnifiedInboxTest {
    @Test
    fun `migrates legacy receipt proposals and unlinked bank inbox rows idempotently`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            val dataDir = session.dataDirectory
            val proposalDir = seedLegacyProposal(dataDir, ids)
            seedLegacyBankInbox(dataDir, ids)

            val store = InboxStore(dataDir)
            val entries = store.readAll()
            entries shouldHaveSize 3
            entries.count { it.groupId == "rec-1" } shouldBe 2
            val bankEntry = entries.single { it.bankTx != null }
            bankEntry.bankTx!!.externalId shouldBe "tx-open"
            bankEntry.draft.accountFrom shouldBe ids.accountCard
            bankEntry.draft.currencyId shouldBe ids.currencyRub

            File(proposalDir, "rec-1.json").exists() shouldBe false
            File(proposalDir, "rec-1.json.migrated").exists() shouldBe true
            File(dataDir, "bank-inbox.json").exists() shouldBe false
            File(dataDir, "bank-inbox.json.migrated").exists() shouldBe true

            store.readAll() shouldHaveSize 3
            ReceiptProposalStore(dataDir).pending().map { it.id } shouldBe listOf("rec-1")
        }
    }

    @Test
    fun `propose_receipt and add_operations with receipt metadata write to unified inbox`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        AgentSession.open(file).use { session ->
            val groupId = proposeIdeaReceipt(session, ids)
            val addedGroupId = addReceiptGroupViaOperations(session, ids)

            val listed =
                ListInboxTool(session)
                    .execute()
                    .getValue("entries")
                    .jsonArray
                    .map { it.jsonObject }
            listed shouldHaveSize 3
            listed.count { it["groupId"]?.jsonPrimitive?.content == groupId } shouldBe 2
            listed
                .single { it["groupId"]?.jsonPrimitive?.content == addedGroupId }
                .getValue("receipt")
                .jsonObject
                .getValue("merchant")
                .jsonPrimitive.content shouldBe "Yandex Go"

            val groupEntries = InboxStore(session.dataDirectory).readAll().filter { it.groupId == groupId }
            ApproveInboxTool(session)
                .executeBatch(groupEntries.map { it.id })
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true

            val outcome = GetReceiptProposalTool(session).execute(groupId)
            outcome.getValue("status").jsonPrimitive.content shouldBe RECEIPT_STATUS_SAVED
            outcome.getValue("savedOperations").jsonPrimitive.content shouldBe "2"
            val hints = categorizationHints(listOf("Bread"), "Idea", session.dataset, session.dataDirectory)
            hints.single().budgetItemId shouldBe ids.budgetFood
        }
    }

    @Test
    fun `approving merging and rejecting bank drafts updates ReconLinkStore`(
        @TempDir dir: Path,
    ) {
        withInboxSession(dir, "bank-links") { session, ids ->
            val (twin, _) = session.twinAndDraft(ids)
            val createdEntry = seedBankEntries(InboxStore(session.dataDirectory), ids)

            ListInboxTool(session).execute().getValue("entries").jsonArray shouldHaveSize 4
            ApproveInboxTool(session)
                .execute(createdEntry[2].id)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe false
            ApproveInboxTool(session)
                .execute(createdEntry[0].id)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true

            val mergePlan = answeredPlan(session, createdEntry[1], DuplicateAction.KEEP_OLD)
            ApproveInboxTool(session)
                .executeBatch(listOf(createdEntry[1].id), mergePlan, mapOf(0 to listOf(twin.id)))
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true

            RejectInboxTool(session)
                .execute(createdEntry[2].id, reason = "duplicate", ignoreBankTransactions = true)
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true

            val links = ReconLinkStore(session.dataDirectory).current()
            links.getValue("raif|tx-create").kind shouldBe LinkKind.CREATED
            links.getValue("raif|tx-create").rows shouldHaveSize 1
            links.getValue("raif|tx-merge").kind shouldBe LinkKind.MANUAL
            links.getValue("raif|tx-merge").rows shouldBe listOf(twin.id)
            links.getValue("raif|tx-ignore").kind shouldBe LinkKind.IGNORED
        }
    }

    private fun seedLegacyProposal(
        dataDir: File,
        ids: DemoIds,
    ): File {
        val proposalDir = File(dataDir, "receipt-proposals").apply { mkdirs() }
        val legacyPending =
            ReceiptProposal(
                id = "rec-1",
                createdAt = Instant.parse("2026-01-05T10:00:00Z"),
                device = "agent:legacy",
                clientRequestId = "req-rec-1",
                merchant = "Maxi",
                date = LocalDate.of(2026, 1, 5),
                currencyId = ids.currencyRub,
                accountFromId = ids.accountCard,
                total = BigDecimal("350.00"),
                note = null,
                imagePath = null,
                lines =
                    listOf(
                        ReceiptLine("Milk", BigDecimal("150.00"), ids.budgetFood),
                        ReceiptLine("Coffee", BigDecimal("200.00"), ids.budgetCafe),
                    ),
                status = RECEIPT_STATUS_PENDING,
                resolution = null,
            )
        File(proposalDir, "rec-1.json").writeText(ReceiptProposalCodec.encodeProposal(legacyPending).toString())
        return proposalDir
    }

    private fun seedLegacyBankInbox(
        dataDir: File,
        ids: DemoIds,
    ) {
        val linkedTx =
            BankTransaction(
                source = "apibank",
                externalId = "tx-linked",
                bankAccount = "CARD-1",
                postedAt = LocalDate.of(2026, 1, 4),
                operationAt = null,
                amount = BigDecimal("-100.00"),
                currency = "RUB",
                description = "Already linked",
                status = BankTransaction.Status.Posted,
            )
        val pendingTx = linkedTx.copy(externalId = "tx-open", description = "Open bank spend", merchant = "Shop")
        BankMappingStore(dataDir).setAccount("CARD-1", ids.accountCard)
        BankMappingStore(dataDir).setCurrency("RUB", ids.currencyRub)
        ReconLinkStore(dataDir).append(
            listOf(ReconLink(linkedTx.key, listOf(1L), LinkKind.EXACT, Instant.now(), "desktop")),
        )
        BankTransactionInbox(dataDir).add(listOf(linkedTx, pendingTx))
    }

    private fun proposeIdeaReceipt(
        session: AgentSession,
        ids: DemoIds,
    ): String =
        ProposeReceiptTool(session)
            .execute(
                ReceiptProposalInput(
                    merchant = "Idea",
                    date = LocalDate.of(2026, 1, 6),
                    currencyId = ids.currencyRub,
                    accountFromId = ids.accountCard,
                    total = BigDecimal("300.00"),
                    note = null,
                    imagePath = null,
                    lines =
                        listOf(
                            ReceiptLine("Bread", BigDecimal("100.00"), ids.budgetFood),
                            ReceiptLine("Latte", BigDecimal("200.00"), ids.budgetCafe),
                        ),
                ),
                WriteMode.Draft,
                "req-prop",
                "agent:test",
            ).getValue("groupId")
            .jsonPrimitive.content

    private fun addReceiptGroupViaOperations(
        session: AgentSession,
        ids: DemoIds,
    ): String =
        AddOperationsTool(session)
            .execute(
                AddOperationsRequest(
                    drafts =
                        listOf(
                            OperationDraft(
                                date = LocalDate.of(2026, 1, 7),
                                amount = BigDecimal("500.00"),
                                currencyId = ids.currencyRub,
                                budgetItemId = ids.budgetTransport,
                                typeId = ids.typeExpense,
                                comment = "Taxi",
                                accountFrom = ids.accountCard,
                            ),
                        ),
                    mode = WriteMode.Draft,
                    clientRequestId = "req-add-group",
                    device = "agent:test",
                    receipt = ReceiptGroupInput(merchant = "Yandex Go", total = BigDecimal("500.00")),
                ),
            ).getValue("groupId")
            .jsonPrimitive.content

    private fun seedBankEntries(
        store: InboxStore,
        ids: DemoIds,
    ): List<InboxEntry> =
        store.locked {
            addBatch(
                listOf(
                    NewInboxEntry(
                        draft = inboxDraft(ids).copy(amount = BigDecimal("120.00"), comment = "New spend"),
                        device = "import:raif",
                        clientRequestId = "bank:raif:1",
                        bankTx = bankTxMeta("tx-create", LocalDate.of(2026, 1, 6), "-120.00", "New spend"),
                    ),
                    NewInboxEntry(
                        draft = inboxDraft(ids).copy(amount = BigDecimal("350.00"), comment = "coffee"),
                        device = "import:raif",
                        clientRequestId = "bank:raif:2",
                        bankTx = bankTxMeta("tx-merge", LocalDate.of(2026, 1, 5), "-350.00", "coffee"),
                    ),
                    NewInboxEntry(
                        draft = OperationDraft(date = LocalDate.of(2026, 1, 8), amount = BigDecimal("99.00")),
                        device = "import:raif",
                        clientRequestId = "bank:raif:3",
                        bankTx = bankTxMeta("tx-ignore", LocalDate.of(2026, 1, 8), "-99.00", "Incomplete spend"),
                    ),
                ),
            )
        }

    private fun bankTxMeta(
        id: String,
        date: LocalDate,
        amount: String,
        description: String,
    ) = BankTxMeta(
        source = "raif",
        externalId = id,
        bankAccount = "RAIF-1",
        postedAt = date,
        amount = BigDecimal(amount),
        currency = "RUB",
        description = description,
    )
}
