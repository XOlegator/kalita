// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.sync

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

class CloudReceiptInboxTest {
    private lateinit var server: FakeNextcloudServer
    private lateinit var client: NextcloudClient

    @BeforeEach
    fun setUp() {
        server = FakeNextcloudServer()
        client = NextcloudClient(server.baseUrl, server.loginName, "app-password")
    }

    @AfterEach
    fun tearDown() = server.close()

    @Test
    fun `upload multi-page receipt, list, cache, and recognize raw files without meta`(
        @TempDir tempDir: Path,
    ) {
        val cacheDir = tempDir.resolve("cloud-cache").toFile()
        val inbox = CloudReceiptInbox(client, "/Finance/Data.mdb", cacheDir)

        val uploaded =
            inbox.uploadReceiptGroup(
                frames =
                    listOf(
                        CloudReceiptUploadFrame("page-1".toByteArray(), "jpg"),
                        CloudReceiptUploadFrame("page-2".toByteArray(), "jpg"),
                    ),
                metaInput =
                    CloudReceiptMetaInput(
                        device = "android:Galaxy A15",
                        capturedAt = LocalDateTime.of(2026, 12, 19, 14, 32, 5),
                        accountHint = "Карта RSD",
                        accountIdHint = 3L,
                        note = "Weekend groceries",
                    ),
            )
        uploaded.id shouldBe "2026-12-19/14-32-05_r01"
        uploaded.pages shouldHaveSize 2

        // Second receipt at the exact same second increments suffix to _r02 without overwriting.
        val second =
            inbox.uploadReceiptGroup(
                frames = listOf(CloudReceiptUploadFrame("second".toByteArray(), "jpg")),
                metaInput =
                    CloudReceiptMetaInput(
                        device = "android:Galaxy A15",
                        capturedAt = LocalDateTime.of(2026, 12, 19, 14, 32, 5),
                    ),
            )
        second.id shouldBe "2026-12-19/14-32-05_r02"

        // Manual raw file dropped by user without .meta.json is still listed as its own receipt.
        server.seedFolder("Finance/receipt-inbox/2026-12-18")
        server.seedFile("Finance/receipt-inbox/2026-12-18/manual_scan.pdf", "pdf-bytes".toByteArray())

        val pending = inbox.listPending()
        pending.map { it.id } shouldBe
            listOf("2026-12-19/14-32-05_r02", "2026-12-19/14-32-05_r01", "2026-12-18/manual_scan")
        val firstListed = pending.first { it.id == uploaded.id }
        val meta = firstListed.meta.shouldNotBeNull()
        meta.accountHint shouldBe "Карта RSD"
        meta.note shouldBe "Weekend groceries"

        val cached = inbox.downloadToCache(firstListed)
        cached shouldHaveSize 2
        cached[0].readBytes() shouldBe "page-1".toByteArray()
        inbox.groupIdFromCachePath(cached[1].absolutePath) shouldBe uploaded.id
        inbox.cachedPagesFor(firstListed) shouldHaveSize 2
    }

    @Test
    fun `moveToProcessed respects policy and cleanup never touches pending receipts`(
        @TempDir tempDir: Path,
    ) {
        val cacheDir = tempDir.resolve("cloud-cache").toFile()
        val inbox = CloudReceiptInbox(client, "/Finance/Data.mdb", cacheDir)

        val oldGroup =
            inbox.uploadReceiptGroup(
                frames = listOf(CloudReceiptUploadFrame("old-bytes".toByteArray())),
                metaInput =
                    CloudReceiptMetaInput(
                        device = "android",
                        capturedAt = LocalDateTime.of(2026, 11, 10, 10, 0, 0),
                    ),
            )
        val freshPending =
            inbox.uploadReceiptGroup(
                frames = listOf(CloudReceiptUploadFrame("pending-bytes".toByteArray())),
                metaInput =
                    CloudReceiptMetaInput(
                        device = "android",
                        capturedAt = LocalDateTime.of(2026, 12, 19, 12, 0, 0),
                    ),
            )
        val immediateGroup =
            inbox.uploadReceiptGroup(
                frames = listOf(CloudReceiptUploadFrame("immediate-bytes".toByteArray())),
                metaInput =
                    CloudReceiptMetaInput(
                        device = "android",
                        capturedAt = LocalDateTime.of(2026, 12, 18, 9, 0, 0),
                    ),
            )

        inbox.downloadToCache(oldGroup)
        inbox.moveToProcessed(oldGroup.id, CloudReceiptRetentionPolicy.DAYS_30) shouldBe true
        inbox.moveToProcessed(immediateGroup.id, CloudReceiptRetentionPolicy.DELETE_IMMEDIATELY) shouldBe true

        inbox.listPending().map { it.id } shouldBe listOf(freshPending.id)
        inbox.listProcessed().map { it.id } shouldBe listOf(oldGroup.id)

        val cleanup =
            inbox.cleanupProcessed(
                olderThanDays = 30,
                deleteAll = false,
                removeEmptyFoldersAndCache = true,
                today = LocalDate.of(2026, 12, 19),
            )
        cleanup.deletedGroups shouldBe 1
        cleanup.removedEmptyFolders shouldBe 1
        cleanup.removedCacheFiles shouldBe 1
        inbox.listProcessed() shouldHaveSize 0
        // Safety invariant: pending receipt in 2026-12-19 must still be intact.
        inbox.listPending().map { it.id } shouldBe listOf(freshPending.id)
    }

    @Test
    fun `retention policy syncs across devices using latest updatedAt`(
        @TempDir tempDir: Path,
    ) {
        val dirA = tempDir.resolve("device-a").toFile()
        val dirB = tempDir.resolve("device-b").toFile()
        val storeA = CloudReceiptSettingsStore(dirA)
        val storeB = CloudReceiptSettingsStore(dirB)

        storeA.pushPolicy(
            client,
            "/Finance/Data.mdb",
            CloudReceiptRetentionPolicy.DAYS_7,
            Instant.parse("2026-12-19T10:00:00Z"),
        )
        val syncedB = storeB.sync(client, "/Finance/Data.mdb")
        syncedB.retentionPolicy shouldBe CloudReceiptRetentionPolicy.DAYS_7

        storeB.pushPolicy(
            client,
            "/Finance/Data.mdb",
            CloudReceiptRetentionPolicy.DAYS_90,
            Instant.parse("2026-12-19T11:00:00Z"),
        )
        val syncedA = storeA.sync(client, "/Finance/Data.mdb")
        syncedA.retentionPolicy shouldBe CloudReceiptRetentionPolicy.DAYS_90
    }
}
