// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

@file:OptIn(ExperimentalMcpApi::class)

package kalita.app.cli

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.modelcontextprotocol.kotlin.sdk.ExperimentalMcpApi
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ElicitRequest
import io.modelcontextprotocol.kotlin.sdk.types.ElicitResult
import io.modelcontextprotocol.kotlin.sdk.types.GetPromptRequest
import io.modelcontextprotocol.kotlin.sdk.types.GetPromptRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.ListResourceTemplatesRequest
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kalita.agent.api.AgentSession
import kalita.agent.api.WriteLimits
import kalita.agent.api.WriteMode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.UUID

/**
 * Drives [buildMcpServer]'s real [Server] in-process through the MCP SDK's own [Client], connected
 * via [io.modelcontextprotocol.kotlin.sdk.testing.ChannelTransport.createLinkedPair] — no stdio,
 * no subprocess, matching [CliTest]'s black-box-via-public-API testing.
 */
class McpServerTest {
    private fun fixture(dir: Path): File = createMcpFixture(dir)

    private suspend fun connectedClient(server: Server): Client = connectedMcpClient(server)

    private suspend fun connectedClientWithElicitation(
        server: Server,
        onElicit: (ElicitRequest) -> ElicitResult,
    ): Client = connectedMcpClientWithElicitation(server, onElicit)

    private fun CallToolResult.text(): String = textContent()

    private fun CallToolResult.json(): JsonObject = jsonContent()

    private suspend fun readResourceText(
        client: Client,
        uri: String,
    ): String = readMcpResourceText(client, uri)

    private suspend fun readResourceJson(
        client: Client,
        uri: String,
    ): JsonObject = readMcpResourceJson(client, uri)

    @Test
    fun `tools list is gated by write mode`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val readOnlyClient =
                    connectedClient(buildMcpServer(session, WriteMode.ReadOnly, WriteLimits(), "agent:test"))
                readOnlyClient
                    .listTools()
                    .tools
                    .map { it.name }
                    .toSet() shouldBe
                    setOf(
                        "get_context",
                        "resolve",
                        "list_operations",
                        "get_balances",
                        "get_spending_summary",
                        "list_inbox",
                        "get_receipt_hints",
                        "get_receipt_proposal",
                        "list_cloud_receipts",
                        "fetch_cloud_receipt",
                    )

                val writeClient = connectedClient(buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"))
                writeClient
                    .listTools()
                    .tools
                    .map { it.name }
                    .toSet() shouldBe
                    setOf(
                        "get_context",
                        "resolve",
                        "list_operations",
                        "get_balances",
                        "get_spending_summary",
                        "list_inbox",
                        "add_operations",
                        "approve_inbox",
                        "reject_inbox",
                        "get_receipt_hints",
                        "get_receipt_proposal",
                        "propose_receipt",
                        "list_cloud_receipts",
                        "fetch_cloud_receipt",
                        "mark_cloud_receipt_processed",
                        "cleanup_cloud_receipts",
                        "update_operation",
                        "delete_operation",
                        "restore_operation",
                        "add_dictionary_item",
                        "undo_changes",
                    )
            }
        }
    }

    @Test
    fun `get_spending_summary groups by budget item over an explicit date range`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val dataset = session.dataset
                val draft =
                    mapOf(
                        "date" to "2026-01-05",
                        "amount" to "350",
                        "currencyId" to dataset.currencies.single { it.name == "RUB" }.id,
                        "budgetItemId" to dataset.budgetItems.single { it.name == "Кафе" }.id,
                        "typeId" to dataset.operationTypes.single { it.name == "Расход" }.id,
                        "accountFrom" to dataset.accounts.single { it.name == "Карта" }.id,
                    )
                val writeClient = connectedClient(buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"))
                writeClient.callTool(
                    "add_operations",
                    mapOf(
                        "drafts" to listOf(draft),
                        "clientRequestId" to UUID.randomUUID().toString(),
                    ),
                )

                val readClient =
                    connectedClient(buildMcpServer(session, WriteMode.ReadOnly, WriteLimits(), "agent:test"))
                val result =
                    readClient.callTool(
                        "get_spending_summary",
                        mapOf("dateFrom" to "2026-01-01", "dateTo" to "2026-01-31"),
                    )
                result.isError shouldBe false
                val json = result.json()
                json
                    .getValue(
                        "byBudgetItem",
                    ).jsonArray
                    .single()
                    .jsonObject
                    .getValue("budgetItem")
                    .jsonPrimitive.content shouldBe
                    "Кафе"
                json
                    .getValue(
                        "byBudgetItem",
                    ).jsonArray
                    .single()
                    .jsonObject
                    .getValue("expense")
                    .jsonPrimitive.content shouldBe
                    "-350.0000"
                json
                    .getValue("totals")
                    .jsonObject
                    .getValue("expense")
                    .jsonPrimitive.content shouldBe "-350.0000"
                json.getValue("transferCount").jsonPrimitive.int shouldBe 0
            }
        }
    }

    @Test
    fun `get_context round-trips today and a dictionary name`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val client = connectedClient(buildMcpServer(session, WriteMode.ReadOnly, WriteLimits(), "agent:test"))
                val result = client.callTool("get_context", emptyMap())
                result.isError shouldBe false
                result.text() shouldContain "\"today\""
                result.text() shouldContain "Карта"
            }
        }
    }

    @Test
    fun `add_operations with dryRun previews without writing, in write mode`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val dataset = session.dataset
                val draft =
                    mapOf(
                        "date" to "2026-01-05",
                        "amount" to "350",
                        "currencyId" to dataset.currencies.single { it.name == "RUB" }.id,
                        "budgetItemId" to dataset.budgetItems.single { it.name == "Кафе" }.id,
                        "typeId" to dataset.operationTypes.single { it.name == "Расход" }.id,
                        "accountFrom" to dataset.accounts.single { it.name == "Карта" }.id,
                    )

                val client = connectedClient(buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"))
                val result =
                    client.callTool(
                        "add_operations",
                        mapOf(
                            "drafts" to listOf(draft),
                            "dryRun" to true,
                            "clientRequestId" to UUID.randomUUID().toString(),
                        ),
                    )
                result.isError shouldBe false
                result
                    .json()
                    .getValue("dryRun")
                    .jsonPrimitive.boolean shouldBe true

                val listed = client.callTool("list_operations", emptyMap())
                listed
                    .json()
                    .getValue("totalCount")
                    .jsonPrimitive.int shouldBe 0
            }
        }
    }

    @Test
    fun `add_operations in write mode asks for elicitation confirmation, and a decline writes nothing`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val dataset = session.dataset
                val draft =
                    mapOf(
                        "date" to "2026-01-05",
                        "amount" to "350",
                        "currencyId" to dataset.currencies.single { it.name == "RUB" }.id,
                        "budgetItemId" to dataset.budgetItems.single { it.name == "Кафе" }.id,
                        "typeId" to dataset.operationTypes.single { it.name == "Расход" }.id,
                        "accountFrom" to dataset.accounts.single { it.name == "Карта" }.id,
                    )
                var seenMessage: String? = null
                val client =
                    connectedClientWithElicitation(
                        buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"),
                    ) { request ->
                        seenMessage = request.message
                        ElicitResult(ElicitResult.Action.Decline, content = null)
                    }

                val result =
                    client.callTool(
                        "add_operations",
                        mapOf("drafts" to listOf(draft), "clientRequestId" to UUID.randomUUID().toString()),
                    )
                result.isError shouldBe true
                result
                    .json()
                    .getValue("error")
                    .jsonPrimitive.content shouldBe "declined_by_user"
                seenMessage shouldContain "350"
                client
                    .callTool("list_operations", emptyMap())
                    .json()
                    .getValue("totalCount")
                    .jsonPrimitive.int shouldBe
                    0
            }
        }
    }

    @Test
    fun `add_operations in write mode writes after an elicitation accept`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val dataset = session.dataset
                val draft =
                    mapOf(
                        "date" to "2026-01-05",
                        "amount" to "350",
                        "currencyId" to dataset.currencies.single { it.name == "RUB" }.id,
                        "budgetItemId" to dataset.budgetItems.single { it.name == "Кафе" }.id,
                        "typeId" to dataset.operationTypes.single { it.name == "Расход" }.id,
                        "accountFrom" to dataset.accounts.single { it.name == "Карта" }.id,
                    )
                val client =
                    connectedClientWithElicitation(
                        buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"),
                    ) {
                        ElicitResult(ElicitResult.Action.Accept, JsonObject(emptyMap()))
                    }

                val result =
                    client.callTool(
                        "add_operations",
                        mapOf("drafts" to listOf(draft), "clientRequestId" to UUID.randomUUID().toString()),
                    )
                result.isError shouldBe false
                client
                    .callTool("list_operations", emptyMap())
                    .json()
                    .getValue("totalCount")
                    .jsonPrimitive.int shouldBe
                    1
            }
        }
    }

    @Test
    fun `add_operations in draft mode lands in inbox, then approve_inbox commits it`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val dataset = session.dataset
                val draft =
                    mapOf(
                        "date" to "2026-01-05",
                        "amount" to "350",
                        "currencyId" to dataset.currencies.single { it.name == "RUB" }.id,
                        "budgetItemId" to dataset.budgetItems.single { it.name == "Кафе" }.id,
                        "typeId" to dataset.operationTypes.single { it.name == "Расход" }.id,
                        "accountFrom" to dataset.accounts.single { it.name == "Карта" }.id,
                    )

                val draftClient = connectedClient(buildMcpServer(session, WriteMode.Draft, WriteLimits(), "agent:test"))
                val added =
                    draftClient.callTool(
                        "add_operations",
                        mapOf("drafts" to listOf(draft), "clientRequestId" to UUID.randomUUID().toString()),
                    )
                added.isError shouldBe false

                val readClient =
                    connectedClient(buildMcpServer(session, WriteMode.ReadOnly, WriteLimits(), "agent:test"))
                readClient
                    .callTool(
                        "list_operations",
                        emptyMap(),
                    ).json()
                    .getValue("totalCount")
                    .jsonPrimitive.int shouldBe
                    0
                val inboxId =
                    readClient
                        .callTool("list_inbox", emptyMap())
                        .json()
                        .getValue("entries")
                        .jsonArray
                        .single()
                        .jsonObject
                        .getValue("id")
                        .jsonPrimitive.content

                val writeClient = connectedClient(buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"))
                writeClient.callTool("approve_inbox", mapOf("inboxId" to inboxId)).isError shouldBe false

                readClient
                    .callTool(
                        "list_operations",
                        emptyMap(),
                    ).json()
                    .getValue("totalCount")
                    .jsonPrimitive.int shouldBe
                    1
            }
        }
    }

    @Test
    fun `resources and resource templates are listed, and context resource round-trips a dictionary name`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val client = connectedClient(buildMcpServer(session, WriteMode.ReadOnly, WriteLimits(), "agent:test"))

                client
                    .listResources()
                    .resources
                    .map { it.uri }
                    .toSet() shouldBe
                    setOf("kalita://context", "kalita://operations")
                client
                    .listResourceTemplates(
                        ListResourceTemplatesRequest(),
                    ).resourceTemplates
                    .map { it.uriTemplate } shouldBe
                    listOf("kalita://dictionaries/{name}")

                val context = readResourceText(client, "kalita://context")
                context shouldContain "\"today\""
                context shouldContain "Карта"
            }
        }
    }

    @Test
    fun `dictionaries resource template returns one named dictionary and rejects an unknown one`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val client = connectedClient(buildMcpServer(session, WriteMode.ReadOnly, WriteLimits(), "agent:test"))

                readResourceText(client, "kalita://dictionaries/accounts") shouldContain "Карта"
                readResourceText(client, "kalita://dictionaries/budget-items") shouldContain "Кафе"

                shouldThrow<Exception> { readResourceText(client, "kalita://dictionaries/unknown-kind") }
            }
        }
    }

    @Test
    fun `operations resource mirrors list_operations called with no arguments`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val dataset = session.dataset
                val draft =
                    mapOf(
                        "date" to "2026-01-05",
                        "amount" to "350",
                        "currencyId" to dataset.currencies.single { it.name == "RUB" }.id,
                        "budgetItemId" to dataset.budgetItems.single { it.name == "Кафе" }.id,
                        "typeId" to dataset.operationTypes.single { it.name == "Расход" }.id,
                        "accountFrom" to dataset.accounts.single { it.name == "Карта" }.id,
                    )
                val writeClient = connectedClient(buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test"))
                writeClient.callTool(
                    "add_operations",
                    mapOf(
                        "drafts" to listOf(draft),
                        "clientRequestId" to UUID.randomUUID().toString(),
                    ),
                )

                val readClient =
                    connectedClient(buildMcpServer(session, WriteMode.ReadOnly, WriteLimits(), "agent:test"))
                val resourceResult = readResourceJson(readClient, "kalita://operations")
                val toolResult = readClient.callTool("list_operations", emptyMap()).json()
                resourceResult shouldBe toolResult
            }
        }
    }

    @Test
    fun `prompts are listed, and spending_on interpolates its argument into the message`(
        @TempDir dir: Path,
    ) {
        runBlocking {
            val file = fixture(dir)
            AgentSession.open(file).use { session ->
                val client = connectedClient(buildMcpServer(session, WriteMode.ReadOnly, WriteLimits(), "agent:test"))

                client
                    .listPrompts()
                    .prompts
                    .map { it.name }
                    .toSet() shouldBe
                    setOf(
                        "log_daily_spending",
                        "process_receipt",
                        "process_cloud_receipts",
                        "monthly_summary",
                        "spending_on",
                    )

                val result =
                    client.getPrompt(
                        GetPromptRequest(
                            GetPromptRequestParams(
                                name = "spending_on",
                                arguments =
                                    mapOf(
                                        "category" to "Кафе",
                                    ),
                            ),
                        ),
                    )
                (result.messages.single().content as TextContent).text shouldContain "Кафе"

                shouldThrow<Exception> {
                    client.getPrompt(
                        GetPromptRequest(GetPromptRequestParams(name = "spending_on", arguments = emptyMap())),
                    )
                }
            }
        }
    }
}
