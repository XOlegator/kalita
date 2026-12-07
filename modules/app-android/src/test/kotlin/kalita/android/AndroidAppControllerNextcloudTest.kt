// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.agent.api.ReceiptCategoryRule
import kalita.agent.api.ReceiptImage
import kalita.platform.NoopSecretStore
import kalita.platform.SecretStore
import kalita.storage.api.ChangeSet
import kalita.storage.api.Op
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.local.defaultDataDirectory
import kalita.storage.mdb.AtomicCommit
import kalita.storage.mdb.CommitResult
import kalita.storage.mdb.createDemoFixture
import kalita.storage.mdb.createXCashSchemaFixture
import kalita.sync.NextcloudCredentials
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

/** In-memory stand-in for a real OS secret store — enough to prove [AndroidAppController]'s own
 * plumbing (remember on success, read back on reopen) without touching the Android Keystore
 * [AndroidSecretStore] itself needs, same reasoning as the plain JVM tests elsewhere in this
 * module not needing a real device. */
private class FakeSecretStore : SecretStore {
    private val values = mutableMapOf<String, String>()

    override fun get(key: String): String? = values[key]

    override fun put(
        key: String,
        value: String,
    ) {
        values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }
}

/**
 * [AndroidAppController.openIfExists] reopening a remembered Nextcloud location at "launch" (a
 * fresh [AndroidAppController] instance, same [filesDir]/[SecretStore] — simulating the app
 * process restarting) — the direct fix for FR-S1/FR-S2's "the app password lived in memory only,
 * so a restart asked to log in again."
 */
class AndroidAppControllerNextcloudTest {
    @TempDir
    lateinit var tempDir: Path

    private var server: HttpServer? = null

    @Test
    fun `receipt settings and recognition use the active Nextcloud directory`() =
        runBlocking {
            val filesDir = tempDir.resolve("private").toFile().apply { mkdirs() }
            val fixture = createDemoFixture(tempDir.resolve("picked.mdb").toFile(), operationCount = 1)
            val root = TempKey("expense")
            val changes =
                ChangeSet(
                    UUID.randomUUID(),
                    "test",
                    null,
                    Instant.EPOCH,
                    "fixture",
                    listOf(
                        Op.Insert(Table.BudgetItems, root, mapOf("Name" to "Еда", "del" to false)),
                        Op.Insert(
                            Table.OperationTypes,
                            TempKey("type"),
                            mapOf(
                                "Name" to "Расходы",
                                "GroupBudget_ID" to root,
                                "PlusMinus" to -1L,
                                "del" to false,
                            ),
                        ),
                    ),
                )
            (AtomicCommit.commit(fixture, listOf(changes)) is CommitResult.Committed) shouldBe true
            val controller = AndroidAppController(filesDir, FakeSecretStore())
            fixture.inputStream().use { controller.importAndOpen(it) }
            val local = defaultDataDirectory(File(filesDir, "Data.mdb"))
            val url = startStatefulServer()
            controller.moveToNextcloud(NextcloudCredentials(url, "user", "app-password"), "/Data.mdb")
            val hash =
                MessageDigest
                    .getInstance("SHA-256")
                    .digest("$url|/Data.mdb".toByteArray())
                    .joinToString("") {
                        "%02x".format(it)
                    }.take(32)
            val remote = File(filesDir, "nextcloud-cache/$hash")
            val item = receiptExpenseItems((controller.state.value as AndroidAppState.Ready).dataset).first()
            controller.receiptCategorization().replaceRules(listOf(ReceiptCategoryRule(null, "товар", item.id)))
            val proposal =
                controller
                    .importRecognizedReply(
                        """{"lines":[{"text":"товар","amount":"1"}]}""",
                        listOf(ReceiptImage(byteArrayOf(1))),
                    ).getOrThrow()
            proposal.lines.single().budgetItemId shouldBe item.id
            controller.pendingReceipts().map { it.id } shouldBe listOf(proposal.id)
            controller
                .receiptFrames(proposal)
                .single()
                .readBytes()
                .toList() shouldBe listOf<Byte>(1)
            File(remote, "receipt-categorization.json").isFile shouldBe true
            File(local, "receipt-categorization.json").exists() shouldBe false
            controller.closeDatabase()
        }

    @Test
    fun `agent approval uses Nextcloud cache and queues the change`() =
        runBlocking {
            val filesDir = tempDir.resolve("private").toFile().apply { mkdirs() }
            val fixture = createDemoFixture(tempDir.resolve("picked.mdb").toFile(), operationCount = 1)
            val controller = AndroidAppController(filesDir, FakeSecretStore())
            fixture.inputStream().use { controller.importAndOpen(it) }
            controller.addCurrency("Рубль", null)
            controller.addBudgetItem(null, "Статья")
            val data = (controller.state.value as AndroidAppState.Ready).dataset

            fun entry(id: String) =
                """{"id":"$id","createdAt":"2026-01-01T00:00:00Z","device":"agent:test","clientRequestId":"r","status":"pending","draft":{"date":"2026-11-07","amount":"150","typeId":2,"currencyId":${data.currencies.first().id},"budgetItemId":${data.budgetItems.first().id},"accountFrom":1}}"""
            val localInbox = defaultDataDirectory(File(filesDir, "Data.mdb")).resolve("inbox.jsonl")
            localInbox.parentFile!!.mkdirs()
            localInbox.writeText(entry("local"))
            val url = startStatefulServer()
            controller.moveToNextcloud(NextcloudCredentials(url, "user", "app-password"), "/Data.mdb")
            controller
                .agentInbox()
                .first
                .getValue("entries")
                .jsonArray.size shouldBe 0
            val hash =
                MessageDigest
                    .getInstance("SHA-256")
                    .digest("$url|/Data.mdb".toByteArray())
                    .joinToString("") {
                        "%02x".format(it)
                    }.take(32)
            File(filesDir, "nextcloud-cache/$hash/inbox.jsonl").writeText(entry("remote"))
            controller
                .agentInbox()
                .first
                .getValue("entries")
                .jsonArray.size shouldBe 1
            controller
                .processAgentInbox("remote", "approve")
                .getValue("ok")
                .jsonPrimitive.boolean shouldBe true
            controller.syncStatus.value shouldBe
                kalita.storage.api.SyncStatus
                    .Pending(1)
            controller.syncNow() shouldBe kalita.storage.api.SyncStatus.Synced
            localInbox.readText() shouldBe entry("local")
            controller.closeDatabase()
        }

    @AfterEach
    fun tearDown() {
        server?.stop(0)
    }

    /** Same minimal single-endpoint fake as the desktop `AppController`'s equivalent test — just
     * enough for `moveToNextcloud`'s one network call (an unconditional `PUT`, `If-None-Match: *`
     * always satisfied since this fake server never has the file already). */
    private fun startFakeServer(): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { exchange ->
            // Drain the body before responding; the bytes themselves are irrelevant.
            exchange.requestBody.readBytes().let { }
            exchange.responseHeaders.add("ETag", "\"1\"")
            exchange.sendResponseHeaders(201, -1)
            exchange.close()
        }
        s.start()
        server = s
        return "http://127.0.0.1:${s.address.port}"
    }

    @Test
    fun `a Nextcloud location survives a restart and reopens without logging in again`() =
        runBlocking {
            val filesDir = tempDir.resolve("private").toFile().apply { mkdirs() }
            val secretStore = FakeSecretStore()
            val fixture = createXCashSchemaFixture(tempDir.resolve("picked.mdb").toFile())

            val first = AndroidAppController(filesDir, secretStore)
            fixture.inputStream().use { first.importAndOpen(it) }
            val credentials = NextcloudCredentials(startFakeServer(), "user", "app-password")
            first.moveToNextcloud(credentials, "/Data.mdb")
            first.state.value.shouldBeInstanceOf<AndroidAppState.Ready>()
            first.closeDatabase() // releases the cache lock, same as the real process exiting would

            // A fresh instance over the same filesDir/secretStore — simulating a process restart.
            val second = AndroidAppController(filesDir, secretStore)
            second.openIfExists()
            second.state.value.shouldBeInstanceOf<AndroidAppState.Ready>()
        }

    @Test
    fun `without a stored secret, a remembered location is ignored and the local file wins`() =
        runBlocking {
            val filesDir = tempDir.resolve("private").toFile().apply { mkdirs() }
            val fixture = createXCashSchemaFixture(tempDir.resolve("picked.mdb").toFile())

            val first = AndroidAppController(filesDir, FakeSecretStore())
            fixture.inputStream().use { first.importAndOpen(it) }
            first.moveToNextcloud(NextcloudCredentials(startFakeServer(), "user", "app-password"), "/Data.mdb")

            // A different SecretStore instance (e.g. the real one, cleared, or just never shared) —
            // the remembered location's password isn't there, so this falls back to the local copy
            // importAndOpen left behind, exactly as if SecretStore had never existed.
            val second = AndroidAppController(filesDir, NoopSecretStore)
            second.openIfExists()
            val state = second.state.value
            state.shouldBeInstanceOf<AndroidAppState.Ready>()
            state.readOnly shouldBe false
        }

    @Test
    fun `switching back to a local database clears the remembered Nextcloud location`() =
        runBlocking {
            val filesDir = tempDir.resolve("private").toFile().apply { mkdirs() }
            val secretStore = FakeSecretStore()
            val fixture = createXCashSchemaFixture(tempDir.resolve("picked.mdb").toFile())

            val first = AndroidAppController(filesDir, secretStore)
            fixture.inputStream().use { first.importAndOpen(it) }
            first.moveToNextcloud(NextcloudCredentials(startFakeServer(), "user", "app-password"), "/Data.mdb")

            // Explicitly picking a new local file again — should take priority from now on, not the
            // Nextcloud location just left behind.
            val freshLocal = createXCashSchemaFixture(tempDir.resolve("picked2.mdb").toFile())
            freshLocal.inputStream().use { first.importAndOpen(it) }

            val second = AndroidAppController(filesDir, secretStore)
            second.openIfExists()
            second.state.value.shouldBeInstanceOf<AndroidAppState.Ready>()
            File(filesDir, "nextcloud-location.json").isFile shouldBe false
        }

    /** A fake that keeps one file and its ETag, so a PUT with `If-Match` really moves the version on. */
    private fun startStatefulServer(): String {
        var etag = 1
        var bytes = ByteArray(0)
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { exchange ->
            when (exchange.requestMethod) {
                "PUT" -> {
                    bytes = exchange.requestBody.readBytes()
                    etag++
                    exchange.responseHeaders.add("ETag", "\"$etag\"")
                    exchange.sendResponseHeaders(201, -1)
                }
                "PROPFIND" -> {
                    // Drain the body before responding; the bytes themselves are irrelevant.
                    exchange.requestBody.readBytes().let { }
                    val xml =
                        """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:propstat><d:prop>""" +
                            """<d:getetag>"$etag"</d:getetag><d:getcontentlength>${bytes.size}</d:getcontentlength></d:prop></d:propstat></d:response></d:multistatus>"""
                    exchange.sendResponseHeaders(207, xml.toByteArray().size.toLong())
                    exchange.responseBody.write(xml.toByteArray())
                }
                else -> exchange.sendResponseHeaders(405, -1)
            }
            exchange.close()
        }
        s.start()
        server = s
        return "http://127.0.0.1:${s.address.port}"
    }

    @Test
    fun `a write waits in the queue until syncNow pushes it, and a dead server reads as offline`() =
        runBlocking {
            val filesDir = tempDir.resolve("private").toFile().apply { mkdirs() }
            val fixture = createXCashSchemaFixture(tempDir.resolve("picked.mdb").toFile())
            val controller = AndroidAppController(filesDir, FakeSecretStore())
            fixture.inputStream().use { controller.importAndOpen(it) }
            controller.syncStatus.value shouldBe kalita.storage.api.SyncStatus.Local
            controller.syncNow() shouldBe kalita.storage.api.SyncStatus.Local // nothing to sync for a local file

            controller.moveToNextcloud(NextcloudCredentials(startStatefulServer(), "user", "app-password"), "/Data.mdb")
            controller.syncStatus.value shouldBe kalita.storage.api.SyncStatus.Synced

            controller.addAccount("Карта").shouldBeInstanceOf<kalita.storage.api.SubmitResult.Applied>()
            controller.syncStatus.value shouldBe
                kalita.storage.api.SyncStatus
                    .Pending(1)

            controller.syncNow() shouldBe kalita.storage.api.SyncStatus.Synced
            controller.syncStatus.value shouldBe kalita.storage.api.SyncStatus.Synced

            controller.addAccount("Вклад")
            server?.stop(0) // the phone loses the network
            controller.syncNow().shouldBeInstanceOf<kalita.storage.api.SyncStatus.Offline>()
            controller.syncStatus.value.shouldBeInstanceOf<kalita.storage.api.SyncStatus.Offline>()
        }
}
