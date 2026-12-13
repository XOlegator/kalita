// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.OperationDraft
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified «Входящие черновики» (dev_plan.md FR-AG4, §11.4, §12.19): `<dataDirectory>/inbox.jsonl`
 * holds every pending/resolved draft operation (agent drafts, receipt groups, and bank statement
 * lines) outside `Data.mdb`, rewritten atomically on every change under `inbox.lock`.
 */
class InboxStore(
    dataDirectory: File,
) {
    private val directory = dataDirectory.canonicalFile
    private val file = File(directory, "inbox.jsonl")

    internal fun <T> locked(block: LockedInbox.() -> T): T {
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) {
            "Cannot create inbox directory: $directory"
        }
        return synchronized(locks.computeIfAbsent(directory.path) { Any() }) {
            FileChannel
                .open(
                    File(directory, "inbox.lock").toPath(),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                ).use { channel ->
                    channel.lock().use { LockedInbox().block() }
                }
        }
    }

    fun readAll(): List<InboxEntry> = locked { readAll() }

    fun readGroups(): List<ReceiptGroupMeta> = locked { readGroups() }

    fun add(
        draft: OperationDraft,
        device: String,
        clientRequestId: String,
    ): InboxEntry = locked { add(draft, device, clientRequestId) }

    internal inner class LockedInbox {
        fun readSnapshot(): InboxSnapshot {
            val entries = ArrayList<InboxEntry>()
            val groups = ArrayList<ReceiptGroupMeta>()
            if (file.isFile) {
                for (line in file.readLines()) {
                    if (line.isBlank()) continue
                    val obj = Json.parseToJsonElement(line).jsonObject
                    when (obj["kind"]?.jsonPrimitive?.contentOrNull) {
                        "group" -> groups += InboxJson.decodeGroup(obj)
                        else -> entries += InboxJson.decodeEntry(obj)
                    }
                }
            }
            val migration = migrateLegacyInbox(directory, entries, groups)
            if (migration.changed || migration.migratedFiles.isNotEmpty()) {
                val migrated = InboxSnapshot(entries, groups)
                if (migration.changed) writeSnapshot(migrated)
                markLegacyFilesMigrated(migration.migratedFiles)
                return migrated
            }
            return InboxSnapshot(entries, groups)
        }

        fun readAll(): List<InboxEntry> = readSnapshot().entries

        fun readGroups(): List<ReceiptGroupMeta> = readSnapshot().groups

        fun find(id: String): InboxEntry? = readAll().firstOrNull { it.id == id }

        fun findGroup(groupId: String): ReceiptGroupMeta? = readGroups().firstOrNull { it.groupId == groupId }

        fun add(
            draft: OperationDraft,
            device: String,
            clientRequestId: String,
        ): InboxEntry {
            val snap = readSnapshot()
            val entry =
                InboxEntry(
                    id = UUID.randomUUID().toString(),
                    createdAt = Instant.now(),
                    device = device,
                    clientRequestId = clientRequestId,
                    draft = draft,
                    status = INBOX_STATUS_PENDING,
                )
            writeSnapshot(snap.copy(entries = snap.entries + entry))
            return entry
        }

        fun updateStatus(
            id: String,
            status: String,
        ) = updateStatuses(listOf(id), status)

        fun updateStatuses(
            ids: Collection<String>,
            status: String,
        ) {
            val target = ids.toSet()
            if (target.isEmpty()) return
            val snap = readSnapshot()
            writeSnapshot(
                snap.copy(entries = snap.entries.map { if (it.id in target) it.copy(status = status) else it }),
            )
        }

        fun writeSnapshot(snapshot: InboxSnapshot) {
            val text =
                buildString {
                    for (g in snapshot.groups) append(InboxJson.encodeGroup(g)).append('\n')
                    for (e in snapshot.entries) append(InboxJson.encodeEntry(e)).append('\n')
                }
            val temp = Files.createTempFile(directory.toPath(), "inbox-", ".tmp")
            try {
                FileChannel.open(temp, StandardOpenOption.WRITE).use { channel ->
                    val bytes = java.nio.ByteBuffer.wrap(text.toByteArray(Charsets.UTF_8))
                    while (bytes.hasRemaining()) channel.write(bytes)
                    channel.force(true)
                }
                Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                // Directory fsync is unavailable on some platforms, notably Windows.
                try {
                    FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
                } catch (_: java.io.IOException) {
                    // Atomic replacement still protects against process crashes.
                } catch (_: UnsupportedOperationException) {
                    // The provider does not support syncing directories.
                }
            } finally {
                Files.deleteIfExists(temp)
            }
        }
    }

    companion object {
        private val locks = ConcurrentHashMap<String, Any>()
    }
}
