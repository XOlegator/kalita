// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.types.GetPromptRequest
import io.modelcontextprotocol.kotlin.sdk.types.GetPromptRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kalita.agent.api.AgentSession
import kalita.agent.api.WriteLimits
import kalita.agent.api.WriteMode
import kalita.platform.SecretStore
import kalita.storage.mdb.createOperationFormFixture
import kalita.sync.CloudReceiptInbox
import kalita.sync.CloudReceiptMetaInput
import kalita.sync.CloudReceiptUploadFrame
import kalita.sync.NextcloudClient
import kalita.sync.NextcloudLocationInfo
import kalita.sync.NextcloudLocationInfoStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * End-to-end tests for Nextcloud companion tools in MCP (`list_cloud_receipts`,
 * `fetch_cloud_receipt`, `propose_receipt` with `cloudReceiptId`, `mark_cloud_receipt_processed`,
 * `cleanup_cloud_receipts`, `process_cloud_receipts` prompt) and `kalita cloud-receipts` CLI.
 */
class CloudReceiptsMcpAndCliTest {
    @Test
    fun `mcp tools and process_cloud_receipts prompt manage Nextcloud inbox end to end`(
        @TempDir dir: Path,
    ) {
        val (dav, baseUrl) = startDav()
        try {
            val (dbFile, secretStore, groupId) = setupNextcloudCompanionEnv(dir, baseUrl, "mcp")
            AgentSession.open(dbFile, secretStore = secretStore).use { session ->
                runBlocking {
                    val server = buildMcpServer(session, WriteMode.Write, WriteLimits(), "agent:test")
                    val client = connectedMcpClient(server)

                    val ctx = callJson(client, "get_context")
                    ctx["cloudReceiptInbox"]
                        ?.jsonObject
                        ?.get("pendingCount")
                        ?.jsonPrimitive
                        ?.int shouldBe 1

                    val prompt = client.getPrompt(GetPromptRequest(GetPromptRequestParams("process_cloud_receipts")))
                    (prompt.messages.single().content as TextContent).text shouldContain "list_cloud_receipts"

                    verifyMcpCloudWorkflow(client, session, groupId)
                }
            }
        } finally {
            dav.server?.stop(0)
        }
    }

    @Test
    fun `cli cloud-receipts and context commands work with secretStore`(
        @TempDir dir: Path,
    ) {
        val (dav, baseUrl) = startDav()
        try {
            val (dbFile, secretStore, groupId) = setupNextcloudCompanionEnv(dir, baseUrl, "cli")
            val ctxOut = invokeCli(listOf("context", "--db", dbFile.absolutePath, "--json"), secretStore)
            ctxOut.first shouldBe 0
            Json
                .parseToJsonElement(ctxOut.second)
                .jsonObject["cloudReceiptInbox"]
                ?.jsonObject
                ?.get("pendingCount")
                ?.jsonPrimitive
                ?.int shouldBe 1

            val listOut =
                invokeCli(listOf("cloud-receipts", "list", "--db", dbFile.absolutePath, "--json"), secretStore)
            listOut.first shouldBe 0
            listOut.second shouldContain groupId

            val fetchOut =
                invokeCli(
                    listOf("cloud-receipts", "fetch", groupId, "--db", dbFile.absolutePath, "--json"),
                    secretStore,
                )
            fetchOut.first shouldBe 0
            fetchOut.second shouldContain "imagePath"

            val markOut =
                invokeCli(
                    listOf("cloud-receipts", "mark-processed", groupId, "--db", dbFile.absolutePath, "--json"),
                    secretStore,
                )
            markOut.first shouldBe 0
            Json
                .parseToJsonElement(markOut.second)
                .jsonObject["ok"]
                ?.jsonPrimitive
                ?.boolean shouldBe true

            val cleanOut =
                invokeCli(
                    listOf("cloud-receipts", "cleanup", "--db", dbFile.absolutePath, "--all", "--json"),
                    secretStore,
                )
            cleanOut.first shouldBe 0
            Json
                .parseToJsonElement(cleanOut.second)
                .jsonObject["deletedGroups"]
                ?.jsonPrimitive
                ?.int shouldBe 1
        } finally {
            dav.server?.stop(0)
        }
    }

    private suspend fun verifyMcpCloudWorkflow(
        client: Client,
        session: AgentSession,
        groupId: String,
    ) {
        callJson(client, "list_cloud_receipts").getValue("pending").jsonArray.shouldHaveSize(1)

        val fetched = callJson(client, "fetch_cloud_receipt", mapOf("groupId" to groupId))
        val localPath =
            fetched
                .getValue("files")
                .jsonArray
                .first()
                .jsonPrimitive.content
        File(localPath).isFile shouldBe true

        val proposed =
            callJson(
                client,
                "propose_receipt",
                mapOf(
                    "merchant" to "Shop",
                    "date" to "2026-04-12",
                    "currencyId" to
                        session.dataset.currencies
                            .first()
                            .id,
                    "accountFromId" to
                        session.dataset.accounts
                            .first()
                            .id,
                    "imagePath" to localPath,
                    "cloudReceiptId" to groupId,
                    "clientRequestId" to "cloud-req-1",
                    "lines" to
                        listOf(
                            mapOf(
                                "text" to "Tea",
                                "amount" to "100.00",
                                "budgetItemId" to
                                    session.dataset.budgetItems
                                        .last { !it.deleted }
                                        .id,
                            ),
                        ),
                ),
            )
        proposed.getValue("ok").jsonPrimitive.boolean shouldBe true

        val marked = callJson(client, "mark_cloud_receipt_processed", mapOf("groupId" to groupId))
        marked.getValue("ok").jsonPrimitive.boolean shouldBe true
        marked.getValue("action").jsonPrimitive.content shouldBe "moved_to_processed"

        val cleaned = callJson(client, "cleanup_cloud_receipts", mapOf("deleteAll" to true))
        cleaned.getValue("deletedGroups").jsonPrimitive.int shouldBe 1
    }

    private suspend fun callJson(
        client: Client,
        name: String,
        args: Map<String, Any?> = emptyMap(),
    ): JsonObject =
        Json
            .parseToJsonElement(
                (checkNotNull(client.callTool(name, args)).content.single() as TextContent).text,
            ).jsonObject

    private fun setupNextcloudCompanionEnv(
        dir: Path,
        baseUrl: String,
        sub: String,
    ): Triple<File, SecretStore, String> {
        val cacheDir = dir.resolve("nextcloud-cache/$sub/abcdef").toFile().apply { mkdirs() }
        val dbFile = createOperationFormFixture(File(cacheDir, "server-copy.mdb"))
        File(cacheDir, "sync-state.json").writeText("{}")
        val location = NextcloudLocationInfo(baseUrl, "alice", "/Kalita/Data.mdb")
        NextcloudLocationInfoStore.write(cacheDir, location)
        val secrets =
            object : SecretStore {
                private val store = ConcurrentHashMap<String, String>()

                init {
                    store["nextcloud|$baseUrl|alice"] = "app-pass"
                }

                override fun get(key: String): String? = store[key]

                override fun put(
                    key: String,
                    value: String,
                ) {
                    store[key] = value
                }

                override fun remove(key: String) {
                    store.remove(key)
                }
            }
        val inbox = CloudReceiptInbox(NextcloudClient(baseUrl, "alice", "app-pass"), location.remotePath, cacheDir)
        val uploaded =
            inbox.uploadReceiptGroup(
                frames = listOf(CloudReceiptUploadFrame(byteArrayOf(1, 2, 3, 4), "jpg")),
                metaInput =
                    CloudReceiptMetaInput(
                        capturedAt = LocalDateTime.of(2026, 4, 12, 10, 15),
                        device = "android:test",
                        accountHint = "Cash",
                        note = "Tea",
                    ),
            )
        return Triple(dbFile, secrets, uploaded.id)
    }

    private fun invokeCli(
        args: List<String>,
        secretStore: SecretStore,
    ): Pair<Int, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = run(args, PrintStream(out), PrintStream(err), secretStore)
        return code to out.toString(Charsets.UTF_8)
    }

    private fun startDav(): Pair<CliFakeDav, String> {
        val state = CliFakeDav()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange -> state.handle(exchange) }
        server.start()
        state.server = server
        return state to "http://127.0.0.1:${server.address.port}"
    }
}

private class CliFakeDav {
    var server: HttpServer? = null
    private val files = ConcurrentHashMap<String, ByteArray>()
    private val folders = ConcurrentHashMap.newKeySet<String>().apply { add("/") }
    private val prefix = "/remote.php/dav/files/alice"

    fun handle(exchange: HttpExchange) {
        val path =
            normalize(
                exchange.requestURI.path
                    .removePrefix(prefix)
                    .ifEmpty { "/" },
            )
        when (exchange.requestMethod) {
            "MKCOL" -> {
                exchange.requestBody.readBytes().let { }
                folders.add(path)
                exchange.sendResponseHeaders(201, -1)
            }
            "PUT" -> put(exchange, path)
            "GET" -> get(exchange, path)
            "MOVE" -> move(exchange, path)
            "DELETE" -> {
                exchange.requestBody.readBytes().let { }
                val ok = files.remove(path) != null || folders.remove(path)
                exchange.sendResponseHeaders(if (ok) 204 else 404, -1)
            }
            "PROPFIND" -> propfind(exchange, path)
            else -> {
                exchange.requestBody.readBytes().let { }
                exchange.sendResponseHeaders(405, -1)
            }
        }
        exchange.close()
    }

    private fun put(
        exchange: HttpExchange,
        path: String,
    ) {
        val bytes = exchange.requestBody.readBytes()
        if (exchange.requestHeaders.getFirst("If-None-Match") == "*" && files.containsKey(path)) {
            exchange.sendResponseHeaders(412, -1)
            return
        }
        folders.add(path.substringBeforeLast('/', "").ifEmpty { "/" })
        files[path] = bytes
        exchange.responseHeaders.add("ETag", "\"etag-${bytes.size}\"")
        exchange.sendResponseHeaders(201, -1)
    }

    private fun get(
        exchange: HttpExchange,
        path: String,
    ) {
        exchange.requestBody.readBytes().let { }
        val bytes = files[path]
        if (bytes == null) {
            exchange.sendResponseHeaders(404, -1)
            return
        }
        exchange.responseHeaders.add("ETag", "\"etag-${bytes.size}\"")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun move(
        exchange: HttpExchange,
        path: String,
    ) {
        exchange.requestBody.readBytes().let { }
        val dest = normalize(URI(exchange.requestHeaders.getFirst("Destination") ?: "").path.removePrefix(prefix))
        val data = files.remove(path)
        if (data == null) {
            exchange.sendResponseHeaders(404, -1)
            return
        }
        folders.add(dest.substringBeforeLast('/', "").ifEmpty { "/" })
        files[dest] = data
        exchange.sendResponseHeaders(201, -1)
    }

    private fun propfind(
        exchange: HttpExchange,
        path: String,
    ) {
        exchange.requestBody.readBytes().let { }
        val depth = exchange.requestHeaders.getFirst("Depth")?.toIntOrNull() ?: 1
        if (path !in folders && !files.containsKey(path)) {
            exchange.sendResponseHeaders(404, -1)
            return
        }
        val entries = ArrayList<String>()
        entries += davXml(path, path in folders, files[path]?.size ?: 0)
        if (depth >= 1 && path in folders) appendChildren(path, entries)
        val xml =
            """<?xml version="1.0" encoding="utf-8"?>
<d:multistatus xmlns:d="DAV:">
${entries.joinToString("\n")}
</d:multistatus>"""
        val payload = xml.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/xml; charset=utf-8")
        exchange.sendResponseHeaders(207, payload.size.toLong())
        exchange.responseBody.use { it.write(payload) }
    }

    private fun appendChildren(
        path: String,
        entries: MutableList<String>,
    ) {
        val childPrefix = if (path == "/") "/" else "$path/"
        folders
            .filter { it != path && it.startsWith(childPrefix) && !it.removePrefix(childPrefix).contains('/') }
            .sorted()
            .forEach { entries += davXml(it, true, 0) }
        files.entries
            .filter { it.key.startsWith(childPrefix) && !it.key.removePrefix(childPrefix).contains('/') }
            .sortedBy { it.key }
            .forEach { (k, v) -> entries += davXml(k, false, v.size) }
    }

    private fun davXml(
        path: String,
        folder: Boolean,
        size: Int,
    ): String {
        val href = "$prefix${if (path == "/") "/" else "$path${if (folder) "/" else ""}"}"
        val len = if (folder) "" else "<d:getcontentlength>$size</d:getcontentlength>"
        val res = if (folder) "<d:collection/>" else ""
        return """
            <d:response>
              <d:href>$href</d:href>
              <d:propstat>
                <d:prop>
                  <d:resourcetype>$res</d:resourcetype>
                  <d:getetag>"etag-$size"</d:getetag>
                  $len
                </d:prop>
                <d:status>HTTP/1.1 200 OK</d:status>
              </d:propstat>
            </d:response>
            """.trimIndent()
    }

    private fun normalize(path: String): String {
        val t = path.trimEnd('/')
        return if (t.isEmpty()) {
            "/"
        } else if (t.startsWith("/")) {
            t
        } else {
            "/$t"
        }
    }
}
