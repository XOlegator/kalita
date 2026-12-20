// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.qt.widgets.QApplication
import kalita.agent.api.ProposeReceiptTool
import kalita.agent.api.ReceiptLine
import kalita.agent.api.ReceiptProposalInput
import kalita.agent.api.WriteMode
import kalita.i18n.I18n
import kalita.platform.NoopSecretStore
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.CompanionFormatStrings
import kalita.storage.mdb.createOperationFormFixture
import kalita.sync.CloudReceiptGroup
import kalita.sync.CloudReceiptInbox
import kalita.sync.CloudReceiptMetaInput
import kalita.sync.CloudReceiptRetentionPolicy
import kalita.sync.CloudReceiptUploadFrame
import kalita.sync.NextcloudClient
import kalita.sync.NextcloudCredentials
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Path
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Offscreen Qt UI + controller tests for Nextcloud companion receipt management
 * ([CloudReceiptsDialog], [InboxCompanionBanner], and auto-move after review).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudReceiptsDialogTest {
    @BeforeAll
    fun initQt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @AfterAll
    fun shutdownQt() {
        QApplication.shutdown()
    }

    @BeforeEach
    fun pinLanguage() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun restoreLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    private fun startFakeDav(): Pair<FakeDavState, String> {
        val state = FakeDavState()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange -> state.handle(exchange) }
        server.start()
        state.server = server
        return state to "http://127.0.0.1:${server.address.port}"
    }

    @Test
    fun `nextcloud companion banner, cloud dialog tabs, and auto-move on approval work offscreen`(
        @TempDir dir: Path,
    ) {
        val (dav, baseUrl) = startFakeDav()
        var controller: AppController? = null
        try {
            val ctrl = openNextcloudSession(dir, baseUrl)
            controller = ctrl
            val group = uploadSampleReceipt(dir, baseUrl)
            verifyCloudDialogAndPropose(ctrl, group)
            verifyApproveMovesAndCleanups(ctrl)
        } finally {
            controller?.closeDatabase()
            dav.server?.stop(0)
        }
    }

    private fun openNextcloudSession(
        dir: Path,
        baseUrl: String,
    ): AppController {
        val localDb = createOperationFormFixture(dir.resolve("Data.mdb").toFile())
        val ctrl = AppController(AppSettings(dir.resolve("config")), secretStore = NoopSecretStore)
        ctrl.openDatabase(localDb) shouldBe OpenResult.Success(false)
        ctrl.isNextcloudSession() shouldBe false
        InboxDialog(null, ctrl).also {
            it.companionBanner.isHidden() shouldBe true
            it.close()
        }
        val credentials = NextcloudCredentials(baseUrl, "alice", "app-pass")
        ctrl.moveToNextcloud(credentials, "/Kalita/Data.mdb") shouldBe OpenResult.Success(false)
        ctrl.isNextcloudSession() shouldBe true
        ctrl.awaitCloudTasksForTest()
        return ctrl
    }

    private fun uploadSampleReceipt(
        dir: Path,
        baseUrl: String,
    ): CloudReceiptGroup {
        val client = NextcloudClient(baseUrl, "alice", "app-pass")
        val remoteInbox = CloudReceiptInbox(client, "/Kalita/Data.mdb", dir.resolve("phone-cache").toFile())
        return remoteInbox.uploadReceiptGroup(
            frames = listOf(CloudReceiptUploadFrame(minimalZipBytes(), "jpg")),
            metaInput =
                CloudReceiptMetaInput(
                    capturedAt = LocalDateTime.of(2026, 4, 12, 14, 30),
                    device = "android:pixel",
                    accountHint = "Cash",
                    note = "Bakery test",
                ),
        )
    }

    private fun verifyCloudDialogAndPropose(
        ctrl: AppController,
        group: CloudReceiptGroup,
    ) {
        val loaded = ctrl.loadCloudReceiptsState()
        loaded.enabled shouldBe true
        loaded.online shouldBe true
        loaded.pending.shouldHaveSize(1)

        val downloaded = ctrl.downloadCloudReceiptToCache(group)
        downloaded.shouldHaveSize(1)
        downloaded.first().isFile shouldBe true

        val dialog = CloudReceiptsDialog(null, ctrl)
        dialog.tabs.tabText(CloudReceiptsDialog.TAB_PENDING) shouldBe CompanionFormatStrings.tabPending(1)
        dialog.tabs.tabText(CloudReceiptsDialog.TAB_GUIDE) shouldBe CompanionDesktopStrings.TAB_GUIDE
        dialog.close()

        val ds = (ctrl.state.value as AppState.Ready).dataset
        ctrl.withAgentSession { agent ->
            val result =
                ProposeReceiptTool(agent).execute(
                    ReceiptProposalInput(
                        date = LocalDate.of(2026, 4, 12),
                        merchant = "Bakery",
                        currencyId = ds.currencies.first().id,
                        accountFromId = ds.accounts.first().id,
                        total = BigDecimal("150.00"),
                        note = "Bakery test",
                        imagePath = downloaded.first().absolutePath,
                        cloudReceiptId = group.id,
                        lines =
                            listOf(
                                ReceiptLine(
                                    "Bread",
                                    BigDecimal("150.00"),
                                    ds.budgetItems.last { !it.deleted }.id,
                                ),
                            ),
                    ),
                    WriteMode.Draft,
                    "cloud-rec-1",
                    "agent:test",
                )
            result["ok"]?.jsonPrimitive?.content shouldBe "true"
        }
    }

    private fun verifyApproveMovesAndCleanups(ctrl: AppController) {
        val cloudInbox = InboxDialog(null, ctrl)
        cloudInbox.companionBanner.isHidden() shouldBe false
        cloudInbox.cloudFooterHint.isHidden() shouldBe false
        val firstNode = checkNotNull(ctrl.unifiedInbox()).nodes.first()
        cloudInbox.close()

        ctrl.approveAgentInbox(firstNode.entryIds)
        ctrl.awaitCloudTasksForTest()

        val afterApprove = ctrl.loadCloudReceiptsState()
        afterApprove.pending.shouldHaveSize(0)
        afterApprove.processed.shouldHaveSize(1)

        val savedSettings = ctrl.setCloudRetentionPolicy(CloudReceiptRetentionPolicy.DAYS_7)
        savedSettings.retentionPolicy shouldBe CloudReceiptRetentionPolicy.DAYS_7

        val cleaned =
            checkNotNull(
                ctrl.cleanupProcessedCloudReceipts(
                    olderThanDays = null,
                    deleteAll = true,
                    removeEmptyFoldersAndCache = true,
                ),
            )
        cleaned.deletedGroups shouldBe 1
        ctrl.loadCloudReceiptsState().processed.shouldHaveSize(0)
    }

    private fun minimalZipBytes(): ByteArray =
        ByteArrayOutputStream()
            .also { out ->
                ZipOutputStream(out).use { zip ->
                    zip.putNextEntry(ZipEntry("frame.txt"))
                    zip.write("receipt-photo".toByteArray())
                    zip.closeEntry()
                }
            }.toByteArray()
}

private class FakeDavState {
    var server: HttpServer? = null
    private val files = ConcurrentHashMap<String, ByteArray>()
    private val folders = ConcurrentHashMap.newKeySet<String>().apply { add("/") }
    private val prefix = "/remote.php/dav/files/alice"

    fun handle(exchange: HttpExchange) {
        val davPath =
            exchange.requestURI.path
                .removePrefix(prefix)
                .ifEmpty { "/" }
        when (exchange.requestMethod) {
            "MKCOL" -> handleMkcol(exchange, davPath)
            "PUT" -> handlePut(exchange, davPath)
            "GET" -> handleGet(exchange, davPath, body = true)
            "HEAD" -> handleGet(exchange, davPath, body = false)
            "MOVE" -> handleMove(exchange, davPath)
            "DELETE" -> handleDelete(exchange, davPath)
            "PROPFIND" -> handlePropfind(exchange, davPath)
            else -> {
                exchange.requestBody.readBytes().let { }
                exchange.sendResponseHeaders(405, -1)
                exchange.close()
            }
        }
    }

    private fun handleMkcol(
        exchange: HttpExchange,
        path: String,
    ) {
        exchange.requestBody.readBytes().let { }
        folders.add(normalize(path))
        exchange.sendResponseHeaders(201, -1)
        exchange.close()
    }

    private fun handlePut(
        exchange: HttpExchange,
        path: String,
    ) {
        val bytes = exchange.requestBody.readBytes()
        val normalized = normalize(path)
        if (exchange.requestHeaders.getFirst("If-None-Match") == "*" && files.containsKey(normalized)) {
            exchange.sendResponseHeaders(412, -1)
            exchange.close()
            return
        }
        folders.add(normalized.substringBeforeLast('/', "").ifEmpty { "/" })
        files[normalized] = bytes
        exchange.responseHeaders.add("ETag", "\"etag-${normalized.hashCode()}-${bytes.size}\"")
        exchange.sendResponseHeaders(201, -1)
        exchange.close()
    }

    private fun handleGet(
        exchange: HttpExchange,
        path: String,
        body: Boolean,
    ) {
        exchange.requestBody.readBytes().let { }
        val normalized = normalize(path)
        val bytes = files[normalized]
        if (bytes == null) {
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
            return
        }
        exchange.responseHeaders.add("ETag", "\"etag-${normalized.hashCode()}-${bytes.size}\"")
        if (body) {
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        } else {
            exchange.responseHeaders.add("Content-Length", bytes.size.toString())
            exchange.sendResponseHeaders(200, -1)
        }
        exchange.close()
    }

    private fun handleMove(
        exchange: HttpExchange,
        path: String,
    ) {
        exchange.requestBody.readBytes().let { }
        val from = normalize(path)
        val destHeader = exchange.requestHeaders.getFirst("Destination") ?: ""
        val to = normalize(URI(destHeader).path.removePrefix(prefix))
        val data = files.remove(from)
        if (data == null) {
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
            return
        }
        folders.add(to.substringBeforeLast('/', "").ifEmpty { "/" })
        files[to] = data
        exchange.sendResponseHeaders(201, -1)
        exchange.close()
    }

    private fun handleDelete(
        exchange: HttpExchange,
        path: String,
    ) {
        exchange.requestBody.readBytes().let { }
        val normalized = normalize(path)
        val removed = files.remove(normalized) != null || folders.remove(normalized)
        exchange.sendResponseHeaders(if (removed) 204 else 404, -1)
        exchange.close()
    }

    private fun handlePropfind(
        exchange: HttpExchange,
        path: String,
    ) {
        exchange.requestBody.readBytes().let { }
        val normalized = normalize(path)
        val depth = exchange.requestHeaders.getFirst("Depth")?.toIntOrNull() ?: 1
        if (normalized !in folders && !files.containsKey(normalized)) {
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
            return
        }
        val responses = ArrayList<String>()
        responses += davResponse(normalized, isFolder = normalized in folders, size = files[normalized]?.size ?: 0)
        if (depth >= 1 && normalized in folders) appendPropfindChildren(normalized, responses)
        val xml =
            """<?xml version="1.0" encoding="utf-8"?>
<d:multistatus xmlns:d="DAV:">
${responses.joinToString("\n")}
</d:multistatus>"""
        val payload = xml.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/xml; charset=utf-8")
        exchange.sendResponseHeaders(207, payload.size.toLong())
        exchange.responseBody.use { it.write(payload) }
        exchange.close()
    }

    private fun appendPropfindChildren(
        normalized: String,
        responses: MutableList<String>,
    ) {
        val childPrefix = if (normalized == "/") "/" else "$normalized/"
        folders
            .filter { it != normalized && it.startsWith(childPrefix) && !it.removePrefix(childPrefix).contains('/') }
            .sorted()
            .forEach { responses += davResponse(it, isFolder = true, size = 0) }
        files.entries
            .filter { it.key.startsWith(childPrefix) && !it.key.removePrefix(childPrefix).contains('/') }
            .sortedBy { it.key }
            .forEach { (filePath, bytes) -> responses += davResponse(filePath, isFolder = false, size = bytes.size) }
    }

    private fun davResponse(
        normalizedPath: String,
        isFolder: Boolean,
        size: Int,
    ): String {
        val href = "$prefix${if (normalizedPath == "/") "/" else "$normalizedPath${if (isFolder) "/" else ""}"}"
        val etag = "\"etag-${normalizedPath.hashCode()}-$size\""
        val resType = if (isFolder) "<d:collection/>" else ""
        val lenTag = if (isFolder) "" else "<d:getcontentlength>$size</d:getcontentlength>"
        return """
            <d:response>
              <d:href>$href</d:href>
              <d:propstat>
                <d:prop>
                  <d:resourcetype>$resType</d:resourcetype>
                  <d:getetag>$etag</d:getetag>
                  $lenTag
                </d:prop>
                <d:status>HTTP/1.1 200 OK</d:status>
              </d:propstat>
            </d:response>
            """.trimIndent()
    }

    private fun normalize(path: String): String {
        val trimmed = path.trimEnd('/')
        return if (trimmed.isEmpty()) {
            "/"
        } else if (trimmed.startsWith("/")) {
            trimmed
        } else {
            "/$trimmed"
        }
    }
}
