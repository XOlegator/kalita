// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

@file:OptIn(ExperimentalMcpApi::class)

package kalita.app.cli

import io.kotest.matchers.shouldBe
import io.modelcontextprotocol.kotlin.sdk.ExperimentalMcpApi
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kalita.agent.api.AgentSession
import kalita.agent.api.ReceiptProposalStore
import kalita.agent.api.ReceiptReviewModel
import kalita.agent.api.WriteLimits
import kalita.agent.api.WriteMode
import kalita.core.Dataset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID

/**
 * Write-only, undo, validation, dictionary-item, and receipt-proposal MCP server tests.
 */
class McpWriteToolsTest {
    private fun defaultDraft(dataset: Dataset): Map<String, Any> =
        mapOf(
            "date" to "2026-01-05",
            "amount" to "350",
            "currencyId" to dataset.currencies.single { it.name == "RUB" }.id,
            "budgetItemId" to dataset.budgetItems.single { it.name == "Кафе" }.id,
            "typeId" to dataset.operationTypes.single { it.name == "Расход" }.id,
            "accountFrom" to dataset.accounts.single { it.name == "Карта" }.id,
        )

    private suspend fun totalOperations(client: Client): Int =
        client
            .callTool("list_operations", emptyMap())
            .jsonContent()
            .getValue("totalCount")
            .jsonPrimitive.int

    private suspend fun addDefaultOperation(
        client: Client,
        draft: Map<String, Any>,
    ) = client.callTool(
        "add_operations",
        mapOf(
            "drafts" to listOf(draft),
            "clientRequestId" to UUID.randomUUID().toString(),
        ),
    )

    @Test
    fun `update_operation, delete_operation and restore_operation round-trip through write mode`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = createMcpFixture(dir)
            AgentSession.open(file).use { session ->
                val draft = defaultDraft(session.dataset)
                val client = connectedMcpClient(buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"))
                addDefaultOperation(client, draft)
                val row =
                    client
                        .callTool("list_operations", emptyMap())
                        .jsonContent()
                        .getValue("rows")
                        .jsonArray
                        .single()
                        .jsonObject
                val id = row.getValue("id").jsonPrimitive.long

                client
                    .callTool(
                        "update_operation",
                        mapOf(
                            "id" to id,
                            "draft" to (draft + ("comment" to "changed")),
                            "clientRequestId" to UUID.randomUUID().toString(),
                        ),
                    ).isError shouldBe false
                client
                    .callTool("list_operations", emptyMap())
                    .jsonContent()
                    .getValue("rows")
                    .jsonArray
                    .single()
                    .jsonObject
                    .getValue("comment")
                    .jsonPrimitive.content shouldBe "changed"

                client
                    .callTool(
                        "delete_operation",
                        mapOf("id" to id, "clientRequestId" to UUID.randomUUID().toString()),
                    ).isError shouldBe false
                totalOperations(client) shouldBe 0

                client
                    .callTool(
                        "restore_operation",
                        mapOf("id" to id, "clientRequestId" to UUID.randomUUID().toString()),
                    ).isError shouldBe false
                totalOperations(client) shouldBe 1
            }
        }
    }

    @Test
    fun `add_dictionary_item adds a new account, by explicit call only`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = createMcpFixture(dir)
            AgentSession.open(file).use { session ->
                val client = connectedMcpClient(buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"))
                val result =
                    client.callTool(
                        "add_dictionary_item",
                        mapOf(
                            "kind" to "account",
                            "name" to "Вклад",
                            "clientRequestId" to UUID.randomUUID().toString(),
                        ),
                    )
                result.isError shouldBe false
                result
                    .jsonContent()
                    .getValue("kind")
                    .jsonPrimitive.content shouldBe "Account"
            }
        }
    }

    @Test
    fun `undo_changes reverses add_operations, scoped to the device that made it`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = createMcpFixture(dir)
            AgentSession.open(file).use { session ->
                val draft = defaultDraft(session.dataset)
                val client = connectedMcpClient(buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"))
                val changeSetId =
                    addDefaultOperation(
                        client,
                        draft,
                    ).jsonContent().getValue("changeSetId").jsonPrimitive.content
                totalOperations(client) shouldBe 1

                val undone =
                    client.callTool(
                        "undo_changes",
                        mapOf("changeSetId" to changeSetId, "clientRequestId" to UUID.randomUUID().toString()),
                    )
                undone.isError shouldBe false
                totalOperations(client) shouldBe 0

                val otherDeviceClient =
                    connectedMcpClient(buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:other"))
                val secondChangeSetId =
                    addDefaultOperation(client, draft)
                        .jsonContent()
                        .getValue("changeSetId")
                        .jsonPrimitive.content
                otherDeviceClient
                    .callTool(
                        "undo_changes",
                        mapOf("changeSetId" to secondChangeSetId, "clientRequestId" to UUID.randomUUID().toString()),
                    ).isError shouldBe true
            }
        }
    }

    @Test
    fun `add_operations with a draft missing required fields returns isError true`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = createMcpFixture(dir)
            AgentSession.open(file).use { session ->
                val client = connectedMcpClient(buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"))
                val result =
                    client.callTool(
                        "add_operations",
                        mapOf(
                            "drafts" to listOf(mapOf("amount" to "350")),
                            "clientRequestId" to UUID.randomUUID().toString(),
                        ),
                    )
                result.isError shouldBe true
            }
        }
    }

    @Test
    fun `propose_receipt stays out of journal until decided and get_receipt_proposal feeds hints`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = createMcpFixture(dir)
            AgentSession.open(file).use { session ->
                val dataset = session.dataset
                val food = dataset.budgetItems.single { it.name == "Еда" }.id
                val cafe = dataset.budgetItems.single { it.name == "Кафе" }.id
                val client = connectedMcpClient(buildMcpServer(session, WriteMode.Draft, WriteLimits(), "agent:test"))

                val proposed = proposeCoffeeReceipt(client, dataset, food)
                proposed.isError shouldBe false
                val id =
                    proposed
                        .jsonContent()
                        .getValue("proposalId")
                        .jsonPrimitive.content
                session.dataset.operations.size shouldBe 0
                client
                    .callTool("get_receipt_proposal", mapOf("proposalId" to id))
                    .jsonContent()
                    .getValue("status")
                    .jsonPrimitive.content shouldBe "pending"

                // What the program's window does on «Сохранить»: the person moved the line to «Кафе».
                val store = ReceiptProposalStore(session.dataDirectory)
                val proposal = requireNotNull(store.find(id))
                val model = ReceiptReviewModel(proposal, session.dataset)
                model.rows.single().budgetItemId = cafe
                store.complete(proposal, model.resolution("cs", 1), session.dataset)

                val decided =
                    client
                        .callTool("get_receipt_proposal", mapOf("proposalId" to id, "waitSeconds" to 1))
                        .jsonContent()
                decided.getValue("status").jsonPrimitive.content shouldBe "saved"
                decided
                    .getValue("lines")
                    .jsonArray
                    .single()
                    .jsonObject
                    .getValue("outcome")
                    .jsonPrimitive.content shouldBe "corrected"

                val hints =
                    client
                        .callTool(
                            "get_receipt_hints",
                            mapOf("texts" to listOf("Капучино 0,4"), "merchant" to "Кофейня"),
                        ).jsonContent()
                hints
                    .getValue("hints")
                    .jsonArray
                    .single()
                    .jsonObject
                    .getValue("budgetItemId")
                    .jsonPrimitive.long shouldBe cafe
            }
        }
    }

    @Test
    fun `add_operations in draft mode accepts receipt metadata and exposes group in list_inbox`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = createMcpFixture(dir)
            AgentSession.open(file).use { session ->
                val draft = defaultDraft(session.dataset)
                val client = connectedMcpClient(buildMcpServer(session, WriteMode.Draft, WriteLimits(), "agent:test"))
                val added =
                    client
                        .callTool(
                            "add_operations",
                            mapOf(
                                "drafts" to listOf(draft, draft),
                                "receipt" to mapOf("merchant" to "Магнит", "total" to "700.00"),
                                "clientRequestId" to "mcp-rec-1",
                            ),
                        ).jsonContent()
                added.getValue("mode").jsonPrimitive.content shouldBe "draft"
                val inbox = client.callTool("list_inbox", emptyMap()).jsonContent()
                val entries = inbox.getValue("entries").jsonArray
                entries.size shouldBe 2
                val first = entries.first().jsonObject
                val groupId = first.getValue("groupId").jsonPrimitive.content
                first
                    .getValue("receipt")
                    .jsonObject
                    .getValue("merchant")
                    .jsonPrimitive.content shouldBe "Магнит"
                entries
                    .last()
                    .jsonObject
                    .getValue("groupId")
                    .jsonPrimitive.content shouldBe groupId
            }
        }
    }

    private suspend fun proposeCoffeeReceipt(
        client: Client,
        dataset: Dataset,
        budgetItemId: Long,
    ) = client.callTool(
        "propose_receipt",
        mapOf(
            "merchant" to "Кофейня",
            "date" to "2026-01-05",
            "total" to "350.00",
            "currencyId" to dataset.currencies.single().id,
            "accountFromId" to dataset.accounts.single().id,
            "lines" to listOf(mapOf("text" to "Капучино 0,3", "amount" to "350.00", "budgetItemId" to budgetItemId)),
            "clientRequestId" to "r-1",
        ),
    )
}
