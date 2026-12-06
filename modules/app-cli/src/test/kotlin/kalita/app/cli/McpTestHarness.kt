// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

@file:OptIn(ExperimentalMcpApi::class)

package kalita.app.cli

import io.modelcontextprotocol.kotlin.sdk.ExperimentalMcpApi
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.ClientOptions
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.testing.ChannelTransport
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ClientCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.ElicitRequest
import io.modelcontextprotocol.kotlin.sdk.types.ElicitResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ReadResourceRequest
import io.modelcontextprotocol.kotlin.sdk.types.ReadResourceRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.TextResourceContents
import kalita.storage.api.ChangeSet
import kalita.storage.api.Op
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.mdb.AtomicCommit
import kalita.storage.mdb.CommitResult
import kalita.storage.mdb.createXCashSchemaFixture
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

internal fun createMcpFixture(dir: Path): File {
    val file = dir.resolve("a.mdb").toFile()
    createXCashSchemaFixture(file)
    val ops =
        listOf(
            Op.Insert(Table.Accounts, TempKey("card"), mapOf("Name" to "Карта", "del" to false)),
            Op.Insert(Table.Currencies, TempKey("rub"), mapOf("Name" to "RUB", "del" to false)),
            Op.Insert(Table.BudgetItems, TempKey("food"), mapOf("Name" to "Еда", "del" to false)),
            Op.Insert(
                Table.BudgetItems,
                TempKey("cafe"),
                mapOf(
                    "Name" to "Кафе",
                    "Parent_ID" to TempKey("food"),
                    "del" to false,
                ),
            ),
            Op.Insert(
                Table.OperationTypes,
                TempKey("expense"),
                mapOf(
                    "Name" to "Расход",
                    "PlusMinus" to -1L,
                    "del" to false,
                ),
            ),
            Op.Insert(
                Table.OperationTypes,
                TempKey("income"),
                mapOf(
                    "Name" to "Доход",
                    "PlusMinus" to 1L,
                    "del" to false,
                ),
            ),
        )
    val result =
        AtomicCommit.commit(
            file,
            listOf(ChangeSet(UUID.randomUUID(), "fixture", null, Instant.EPOCH, "fixture", ops)),
        )
    check(result is CommitResult.Committed) { "fixture setup failed: $result" }
    return file
}

internal suspend fun connectedMcpClient(server: Server): Client {
    val (clientTransport, serverTransport) = ChannelTransport.createLinkedPair()
    server.createSession(serverTransport)
    val client = Client(Implementation(name = "test-client", version = "1.0.0"))
    client.connect(clientTransport)
    return client
}

/**
 * Like [connectedMcpClient], but declaring the `elicitation` capability and answering every
 * `elicitation/create` request with [onElicit] — for exercising `confirmAddOperations`.
 */
internal suspend fun connectedMcpClientWithElicitation(
    server: Server,
    onElicit: (ElicitRequest) -> ElicitResult,
): Client {
    val (clientTransport, serverTransport) = ChannelTransport.createLinkedPair()
    server.createSession(serverTransport)
    val client =
        Client(
            Implementation(name = "test-client", version = "1.0.0"),
            ClientOptions(capabilities = ClientCapabilities(elicitation = ClientCapabilities.Elicitation())),
        )
    client.setElicitationHandler(onElicit)
    client.connect(clientTransport)
    return client
}

internal fun CallToolResult.textContent(): String = (content.single() as TextContent).text

internal fun CallToolResult.jsonContent(): JsonObject = Json.parseToJsonElement(textContent()).jsonObject

internal suspend fun readMcpResourceText(
    client: Client,
    uri: String,
): String {
    val result = client.readResource(ReadResourceRequest(ReadResourceRequestParams(uri = uri)))
    return (result.contents.single() as TextResourceContents).text
}

internal suspend fun readMcpResourceJson(
    client: Client,
    uri: String,
): JsonObject = Json.parseToJsonElement(readMcpResourceText(client, uri)).jsonObject
