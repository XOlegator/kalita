// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.platform.SecretStore
import kalita.storage.mdb.createDemoFixture
import kalita.sync.CloudReceiptRetentionPolicy
import kalita.sync.CloudReceiptUploadFrame
import kalita.sync.NextcloudCredentials
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private class CloudTestSecretStore : SecretStore {
    private val map = HashMap<String, String>()

    override fun get(key: String): String? = map[key]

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

private class MiniDavServer : AutoCloseable {
    data class Entry(
        val bytes: ByteArray,
        val etag: String,
        val isFolder: Boolean = false,
    )

    val files = ConcurrentHashMap<String, Entry>()
    val offline = AtomicBoolean(false)
    private val counter = AtomicLong()
    private val server =
        HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
            createContext("/remote.php/dav/files/user", ::handle)
            start()
        }
    val url: String = "http://localhost:${server.address.port}"

    private fun handle(ex: HttpExchange) {
        if (offline.get()) {
            ex.requestBody.readBytes().let { }
            ex.sendResponseHeaders(503, -1)
            ex.close()
            return
        }
        val path =
            URLDecoder
                .decode(ex.requestURI.path.removePrefix("/remote.php/dav/files/user"), Charsets.UTF_8)
                .trim('/')
        when (ex.requestMethod) {
            "PROPFIND" -> propfind(ex, path)
            "GET" -> get(ex, path)
            "PUT" -> put(ex, path)
            "MKCOL" -> mkcol(ex, path)
            "DELETE" -> delete(ex, path)
            else -> {
                ex.requestBody.readBytes().let { }
                ex.sendResponseHeaders(405, -1)
                ex.close()
            }
        }
    }

    private fun propfind(
        ex: HttpExchange,
        path: String,
    ) {
        ex.requestBody.readBytes().let { }
        val depth = ex.requestHeaders.getFirst("Depth")
        if (depth == "1") {
            if (path.isNotEmpty() && !files.containsKey(path)) {
                ex.sendResponseHeaders(404, -1)
                ex.close()
                return
            }
            val prefix = if (path.isEmpty()) "" else "$path/"
            val children =
                files.entries.filter { (p, _) ->
                    p != path && p.startsWith(prefix) && !p.removePrefix(prefix).contains('/')
                }
            sendXml(ex, listOf(path to files[path]) + children.map { it.key to it.value })
        } else {
            val f = files[path]
            if (f == null) {
                ex.sendResponseHeaders(404, -1)
                ex.close()
            } else {
                sendXml(ex, listOf(path to f))
            }
        }
    }

    private fun get(
        ex: HttpExchange,
        path: String,
    ) {
        ex.requestBody.readBytes().let { }
        val f = files[path]
        if (f == null) {
            ex.sendResponseHeaders(404, -1)
            ex.close()
            return
        }
        val sha1 = MessageDigest.getInstance("SHA-1").digest(f.bytes).joinToString("") { "%02x".format(it) }
        ex.responseHeaders.add("ETag", "\"${f.etag}\"")
        ex.responseHeaders.add("OC-Checksum", "SHA1:$sha1")
        ex.sendResponseHeaders(200, f.bytes.size.toLong())
        ex.responseBody.use { it.write(f.bytes) }
    }

    private fun put(
        ex: HttpExchange,
        path: String,
    ) {
        val bytes = ex.requestBody.readBytes()
        val existing = files[path]
        if (ex.requestHeaders.getFirst("If-None-Match") == "*" && existing != null) {
            ex.responseHeaders.add("ETag", "\"${existing.etag}\"")
            ex.sendResponseHeaders(412, -1)
            ex.close()
            return
        }
        val etag = "e${counter.incrementAndGet()}"
        files[path] = Entry(bytes, etag)
        ex.responseHeaders.add("ETag", "\"$etag\"")
        ex.sendResponseHeaders(204, -1)
        ex.close()
    }

    private fun mkcol(
        ex: HttpExchange,
        path: String,
    ) {
        ex.requestBody.readBytes().let { }
        if (path.isEmpty() || files.containsKey(path)) {
            ex.sendResponseHeaders(405, -1)
        } else {
            files[path] = Entry(ByteArray(0), "dir", isFolder = true)
            ex.sendResponseHeaders(201, -1)
        }
        ex.close()
    }

    private fun delete(
        ex: HttpExchange,
        path: String,
    ) {
        ex.requestBody.readBytes().let { }
        val removed = files.remove(path)
        if (removed == null) {
            ex.sendResponseHeaders(404, -1)
        } else {
            if (removed.isFolder) {
                val p = "$path/"
                files.keys.filter { it.startsWith(p) }.forEach { files.remove(it) }
            }
            ex.sendResponseHeaders(204, -1)
        }
        ex.close()
    }

    private fun sendXml(
        ex: HttpExchange,
        entries: List<Pair<String, Entry?>>,
    ) {
        val body =
            entries
                .mapNotNull { (p, e) -> e?.let { p to it } }
                .joinToString("") { (p, e) ->
                    val rt = if (e.isFolder) "<d:collection/>" else ""
                    "<d:response><d:href>/remote.php/dav/files/user/$p</d:href><d:propstat><d:prop>" +
                        "<d:getetag>&quot;${e.etag}&quot;</d:getetag>" +
                        "<d:getcontentlength>${e.bytes.size}</d:getcontentlength>" +
                        "<d:resourcetype>$rt</d:resourcetype>" +
                        "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
                }
        val xml = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">$body</d:multistatus>""".toByteArray()
        ex.responseHeaders.add("Content-Type", "application/xml")
        ex.sendResponseHeaders(207, xml.size.toLong())
        ex.responseBody.use { it.write(xml) }
    }

    override fun close() = server.stop(0)
}

class AndroidAppCloudReceiptsTest {
    @TempDir
    lateinit var tempDir: Path

    private var server: MiniDavServer? = null

    @AfterEach
    fun tearDown() {
        server?.close()
    }

    @Test
    fun `offline receipt is queued locally and flushed once network returns`() =
        runBlocking {
            val srv = MiniDavServer().also { server = it }
            val filesDir = tempDir.resolve("files").toFile().apply { mkdirs() }
            val controller = AndroidAppController(filesDir, CloudTestSecretStore())
            createDemoFixture(controller.databaseFile, operationCount = 1)
            controller.moveToNextcloud(NextcloudCredentials(srv.url, "user", "pass"), "/Finance/Data.mdb")

            controller.isNextcloudSession() shouldBe true
            controller.setRememberedCloudCaptureMode(CloudCaptureMode.CLOUD)
            controller.rememberedCloudCaptureMode() shouldBe CloudCaptureMode.CLOUD

            // Offline save queues locally
            srv.offline.set(true)
            val queued =
                controller.saveOrQueueCloudReceipt(
                    frames = listOf(CloudReceiptUploadFrame("photo".toByteArray(), "jpg")),
                    accountHint = "Cash",
                    accountIdHint = 1L,
                    note = "Offline market",
                )
            queued.shouldBeInstanceOf<CloudSaveOutcome.Queued>()
            controller.pendingUploadQueueCount() shouldBe 1

            // Back online -> syncNow flushes queue & syncs settings
            srv.offline.set(false)
            controller.syncNow()
            controller.pendingUploadQueueCount() shouldBe 0

            val overview = controller.loadCloudReceiptsOverview()
            overview.online shouldBe true
            overview.pending shouldHaveSize 1
            overview.pending[0].meta?.note shouldBe "Offline market"

            controller.setCloudRetentionPolicy(CloudReceiptRetentionPolicy.DAYS_7)
            controller.cloudReceiptSettings().retentionPolicy shouldBe CloudReceiptRetentionPolicy.DAYS_7

            controller.deletePendingCloudReceipt(overview.pending[0].id) shouldBe true
            controller.loadCloudReceiptsOverview().pending shouldHaveSize 0
        }
}
