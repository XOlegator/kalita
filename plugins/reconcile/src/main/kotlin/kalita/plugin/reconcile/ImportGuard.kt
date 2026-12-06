// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.reconcile

import kalita.storage.api.TempKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.UUID

/** Fail closed if a previous import may have committed without recording its links. */
class ImportGuard(
    dataDirectory: File,
) : AutoCloseable {
    private val directory = dataDirectory
    private val marker = File(directory, "bank-import-in-progress")
    private val lockFile = File(directory, "bank-import.lock")
    private var channel: FileChannel? = null
    private var lock: FileLock? = null
    private var lockPath: java.nio.file.Path? = null

    private companion object {
        val heldPaths = HashSet<java.nio.file.Path>()
    }

    enum class Recovery { BUSY, NO_MARKER, UNCONFIRMED, RECOVERED }

    private fun acquire(): Boolean {
        check(lock == null) { "Import already held by this guard" }
        Files.createDirectories(directory.toPath())
        val path = directory.toPath().toRealPath().resolve(lockFile.name)
        synchronized(heldPaths) {
            if (!heldPaths.add(path)) return false
            var opened: FileChannel? = null
            var acquired: FileLock? = null
            try {
                val fc = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
                opened = fc
                acquired = tryAcquireLock(fc)
                if (acquired != null) {
                    channel = fc
                    lock = acquired
                    lockPath = path
                }
            } finally {
                if (acquired == null) {
                    opened?.close()
                    heldPaths.remove(path)
                }
            }
            return acquired != null
        }
    }

    private fun tryAcquireLock(channel: FileChannel): FileLock? =
        try {
            channel.tryLock()
        } catch (_: OverlappingFileLockException) {
            null
        }

    /** Legacy claim. Its empty marker cannot be recovered automatically. */
    @Synchronized
    fun begin(): Boolean {
        if (!acquire()) return false
        var committed = false
        return try {
            Files.newByteChannel(marker.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { }
            committed = true
            true
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            false
        } finally {
            if (!committed) close()
        }
    }

    /** Persist before submit; null ID is allowed only for a link-only preparation. */
    @Synchronized
    fun begin(
        prepared: ReconcileWriter.Prepared,
        changeSetId: UUID?,
        at: Instant,
        device: String,
    ): Boolean {
        require(
            (changeSetId == null) == prepared.isEmpty,
        ) { "A change set ID is required exactly when there are changes" }
        val text = encodeIntent(prepared, changeSetId, at, device)
        if (!acquire()) return false
        var committed = false
        try {
            if (Files.notExists(marker.toPath())) {
                writeMarker(text)
                committed = true
            }
        } finally {
            if (!committed) close()
        }
        return committed
    }

    private fun writeMarker(text: String) {
        val tmp = Files.createTempFile(directory.toPath(), "bank-import-", ".tmp")
        try {
            FileChannel.open(tmp, StandardOpenOption.WRITE).use {
                val bytes = java.nio.ByteBuffer.wrap(text.toByteArray(Charsets.UTF_8))
                while (bytes.hasRemaining()) it.write(bytes)
                it.force(true)
            }
            Files.move(tmp, marker.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    /**
     * The callback must return the temp keys from the history entry for the exact ID, or null
     * if it cannot prove that ID was applied. Exceptions leave the marker intact.
     */
    @Synchronized
    fun recover(confirmApplied: (UUID) -> Map<TempKey, Long>?): Recovery {
        if (!acquire()) return Recovery.BUSY
        return try {
            recoverWithLock(confirmApplied)
        } finally {
            close()
        }
    }

    private fun recoverWithLock(confirmApplied: (UUID) -> Map<TempKey, Long>?): Recovery {
        if (Files.notExists(marker.toPath())) return Recovery.NO_MARKER
        val intent = decodeIntent(marker.readText())
        val keys = if (intent.id == null) emptyMap() else confirmApplied(intent.id)
        return if (keys == null) {
            Recovery.UNCONFIRMED
        } else {
            val links = intent.prepared.links(keys, intent.at, intent.device)
            val store = ReconLinkStore(directory)
            val existing = store.current()
            val missing =
                links.filter { link ->
                    val old = existing[link.bankTx]
                    check(old == null || old == link) { "Conflicting link for ${link.bankTx}" }
                    old == null
                }
            store.append(missing)
            Files.delete(marker.toPath())
            Recovery.RECOVERED
        }
    }

    /** Call only once links have been recorded, or the commit is known not to have happened. */
    @Synchronized
    fun finish() {
        checkNotNull(lock) { "Import lock not held" }
        try {
            Files.delete(marker.toPath())
        } finally {
            close()
        }
    }

    /** Release the live lock without clearing an uncertain marker. */
    @Synchronized
    override fun close() {
        synchronized(heldPaths) {
            try {
                lock?.release()
            } finally {
                lock = null
                try {
                    channel?.close()
                } finally {
                    channel = null
                    heldPaths.remove(lockPath)
                    lockPath = null
                }
            }
        }
    }
}

private data class ImportIntent(
    val id: UUID?,
    val prepared: ReconcileWriter.Prepared,
    val at: Instant,
    val device: String,
)

private fun encodeIntent(
    prepared: ReconcileWriter.Prepared,
    id: UUID?,
    at: Instant,
    device: String,
): String {
    validateIntent(prepared, id)
    return buildJsonObject {
        put("version", 1)
        put("changeSetId", id?.toString()?.let(::JsonPrimitive) ?: JsonNull)
        put("at", at.toString())
        put("device", device)
        put("insertCount", prepared.insertCount)
        put("updateCount", prepared.updateCount)
        put(
            "fixed",
            JsonArray(
                prepared.fixed.map { link ->
                    buildJsonObject {
                        put("bankTx", link.bankTx)
                        put("rows", JsonArray(link.rows.map(::JsonPrimitive)))
                        put("kind", link.kind.name)
                    }
                },
            ),
        )
        put(
            "pending",
            JsonArray(
                prepared.pending.map { (bankTx, key) ->
                    buildJsonObject {
                        put("bankTx", bankTx)
                        put("tempKey", key.value)
                    }
                },
            ),
        )
    }.toString()
}

private fun decodeIntent(text: String): ImportIntent {
    val root = Json.parseToJsonElement(text).jsonObject
    require(root.getValue("version").jsonPrimitive.int == 1)
    val idValue = root.getValue("changeSetId")
    val id = if (idValue == JsonNull) null else UUID.fromString(idValue.jsonPrimitive.content)
    val at = Instant.parse(root.getValue("at").jsonPrimitive.content)
    val device = root.getValue("device").jsonPrimitive.content
    val fixed =
        root.getValue("fixed").jsonArray.map {
            val obj = it.jsonObject
            ReconLink(
                obj.getValue("bankTx").jsonPrimitive.content,
                obj.getValue("rows").jsonArray.map { row ->
                    row.jsonPrimitive.long
                },
                LinkKind.valueOf(obj.getValue("kind").jsonPrimitive.content),
                at,
                device,
            )
        }
    val pending =
        root.getValue("pending").jsonArray.map {
            val obj = it.jsonObject
            obj.getValue("bankTx").jsonPrimitive.content to TempKey(obj.getValue("tempKey").jsonPrimitive.content)
        }
    val prepared =
        ReconcileWriter.Prepared(
            fixed,
            pending,
            root.getValue("insertCount").jsonPrimitive.int,
            root.getValue("updateCount").jsonPrimitive.int,
        )
    validateIntent(prepared, id)
    return ImportIntent(id, prepared, at, device)
}

private fun validateIntent(
    prepared: ReconcileWriter.Prepared,
    id: UUID?,
) {
    require(prepared.insertCount == prepared.pending.size && prepared.updateCount >= 0)
    require((id == null) == prepared.isEmpty)
    val bankTxs = prepared.fixed.map { it.bankTx } + prepared.pending.map { it.first }
    require(bankTxs.all { it.isNotBlank() } && bankTxs.distinct().size == bankTxs.size)
    val keys = prepared.pending.map { it.second.value }
    require(keys.all { it.isNotBlank() } && keys.distinct().size == keys.size)
}
