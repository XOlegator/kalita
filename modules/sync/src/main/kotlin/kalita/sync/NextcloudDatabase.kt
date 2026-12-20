// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.sync

import kalita.storage.api.ChangeSet
import kalita.storage.api.Conflict
import kalita.storage.mdb.AtomicCommit
import kalita.storage.mdb.CommitResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException

/** What [NextcloudDatabase.trySync] actually did — maps straight to [kalita.storage.api.SyncStatus]. */
sealed interface SyncOutcome {
    /** Nothing queued, server unchanged — already in sync. */
    data object UpToDate : SyncOutcome

    /** The whole queue (or the non-conflicting prefix of it) was confirmed on the server. */
    data object Pushed : SyncOutcome

    /** Nothing of ours to send; picked up a newer version from someone else. */
    data object PulledOnly : SyncOutcome

    /** A queued change set could not be rebased onto the server's latest version (§10.5). */
    data class Conflicted(
        val conflicts: List<Conflict>,
    ) : SyncOutcome

    /** Couldn't reach the server; the local copy (and queue) are untouched and still usable. */
    data class Offline(
        val reason: String,
    ) : SyncOutcome
}

/**
 * One Nextcloud-backed `Data.mdb`: a private local cache file plus the queue of change sets not
 * yet confirmed on the server (dev_plan.md §10). [submit] only ever touches the local cache —
 * never the network, so it's as fast as the local-mode equivalent and the user is never kept
 * waiting on it (§10.2); [trySync] is the separate, explicit network round trip (§10.2's
 * `PROPFIND`/`GET`/rebase/`PUT` cycle), reusing `storage-mdb`'s `AtomicCommit`/`MdbEngine` against
 * the cache file exactly as `LocalDatabase` uses them against the shared local file.
 */
private data class SyncCacheFiles(
    val file: File,
    val stateFile: File,
    val queue: PendingQueue,
)

private sealed interface PullResult {
    data class Ready(
        val pulled: Boolean,
        val rebased: List<ChangeSet>,
        val conflicts: List<Conflict>,
    ) : PullResult

    data class Stop(
        val outcome: SyncOutcome,
    ) : PullResult
}

class NextcloudDatabase private constructor(
    private val cache: SyncCacheFiles,
    private val client: NextcloudClient,
    private val remotePath: String,
    private val lock: CacheLock,
    private var baseEtag: String,
) : AutoCloseable {
    val file: File get() = cache.file
    private val queue: PendingQueue get() = cache.queue
    private val stateFile: File get() = cache.stateFile
    val queueSize: Int get() = queue.read().size

    @Synchronized
    fun submit(changeSet: ChangeSet): CommitResult {
        val result = AtomicCommit.commit(file, listOf(changeSet))
        if (result is CommitResult.Committed) queue.append(changeSet)
        return result
    }

    /** The §10.2 sync cycle — see [SyncOutcome] for what it can come back with. */
    @Synchronized
    fun trySync(maxRaceRetries: Int = 5): SyncOutcome {
        repeat(maxRaceRetries) {
            when (val outcome = trySyncOnce()) {
                is RaceRetry -> Unit // someone else's PUT landed between our stat and ours — loop and retry
                else -> return outcome
            }
        }
        return SyncOutcome.Offline("gave up after $maxRaceRetries attempts racing another writer")
    }

    private object RaceRetry : SyncOutcome

    private fun trySyncOnce(): SyncOutcome {
        val pending = queue.read()
        val remoteEtagResult = fetchRemoteEtag()
        val remoteEtag =
            remoteEtagResult?.getOrElse { err ->
                return SyncOutcome.Offline(err.message ?: err.javaClass.simpleName)
            }
        return if (remoteEtag == null) {
            SyncOutcome.Offline("the file no longer exists on the server")
        } else {
            syncWithEtag(remoteEtag, pending)
        }
    }

    private fun syncWithEtag(
        remoteEtag: String,
        pending: List<ChangeSet>,
    ): SyncOutcome =
        when (val pulled = pullAndRebase(remoteEtag, pending)) {
            is PullResult.Stop -> pulled.outcome
            is PullResult.Ready ->
                if (pulled.rebased.isEmpty()) {
                    idleOutcome(pulled)
                } else {
                    pushRebased(pulled.rebased, pulled.conflicts)
                }
        }

    private fun fetchRemoteEtag(): Result<String>? =
        try {
            client.stat(remotePath)?.let { Result.success(it.etag) }
        } catch (e: IOException) {
            Result.failure(e)
        }

    private fun pullAndRebase(
        remoteEtag: String,
        pending: List<ChangeSet>,
    ): PullResult {
        if (remoteEtag == baseEtag) {
            return PullResult.Ready(pulled = false, rebased = pending, conflicts = emptyList())
        }
        val remoteResult = downloadRemote()
        return if (remoteResult == null) {
            PullResult.Stop(SyncOutcome.Offline("the file no longer exists on the server"))
        } else {
            remoteResult.fold(
                onSuccess = { remote ->
                    file.writeBytes(remote.bytes)
                    baseEtag = remote.etag
                    writeState()
                    rebasePending(file, pending)
                },
                onFailure = { err ->
                    PullResult.Stop(SyncOutcome.Offline(err.message ?: err.javaClass.simpleName))
                },
            )
        }
    }

    private fun downloadRemote(): Result<NextcloudFile>? =
        try {
            client.get(remotePath)?.let { Result.success(it) }
        } catch (e: IOException) {
            Result.failure(e)
        }

    private fun pushRebased(
        rebased: List<ChangeSet>,
        conflicts: List<Conflict>,
    ): SyncOutcome =
        when (val put = client.put(remotePath, file.readBytes(), baseEtag)) {
            is NextcloudPutResult.Applied -> {
                baseEtag = put.etag
                writeState()
                queue.removeFirst(rebased.size)
                if (conflicts.isNotEmpty()) SyncOutcome.Conflicted(conflicts) else SyncOutcome.Pushed
            }
            is NextcloudPutResult.PreconditionFailed -> RaceRetry
            is NextcloudPutResult.Failed -> SyncOutcome.Offline("HTTP ${put.code}: ${put.message}")
        }

    private fun writeState() {
        stateFile.parentFile?.mkdirs()
        stateFile.writeText(buildJsonObject { put("baseEtag", baseEtag) }.toString(), Charsets.UTF_8)
    }

    override fun close() = lock.close()

    companion object {
        /**
         * Opens the cache under [dataDirectory] if one already exists (offline-first — no network
         * needed); otherwise this is the first time this device sees this location (FR-S2 "Открыть
         * базу из Nextcloud"), so it downloads the current server copy to seed the cache. Throws if
         * the cache directory is already locked by another process on this device, or the initial
         * download fails.
         */
        fun open(
            server: String,
            loginName: String,
            appPassword: String,
            remotePath: String,
            dataDirectory: File,
        ): NextcloudDatabase {
            val lock =
                CacheLock.tryAcquire(dataDirectory)
                    ?: error("another Kalita process already has this database open on this device")
            var opened: NextcloudDatabase? = null
            return try {
                val client = NextcloudClient(server, loginName, appPassword)
                val cache =
                    SyncCacheFiles(
                        file = File(dataDirectory, "server-copy.mdb"),
                        stateFile = File(dataDirectory, "sync-state.json"),
                        queue = PendingQueue(File(dataDirectory, "queue.json")),
                    )
                val baseEtag =
                    if (cache.file.isFile && cache.stateFile.isFile) {
                        readState(cache.stateFile)
                    } else {
                        val remote = client.get(remotePath) ?: error("no such file on the server: $remotePath")
                        cache.file.writeBytes(remote.bytes)
                        remote.etag
                    }
                val db = NextcloudDatabase(cache, client, remotePath, lock, baseEtag)
                if (!cache.stateFile.isFile) db.writeState()
                NextcloudLocationInfoStore.write(
                    dataDirectory,
                    NextcloudLocationInfo(server, loginName, remotePath),
                )
                db.also { opened = it }
            } finally {
                if (opened == null) lock.close()
            }
        }

        /**
         * FR-S1 "Переместить базу в Nextcloud": seeds a fresh cache for a database just
         * uploaded by [NextcloudStorageProvider.moveLocalDatabaseToNextcloud].
         */
        internal fun seedCache(
            localFile: File,
            etag: String,
            dataDirectory: File,
            locationInfo: NextcloudLocationInfo? = null,
        ) {
            dataDirectory.mkdirs()
            File(dataDirectory, "server-copy.mdb").writeBytes(localFile.readBytes())
            File(
                dataDirectory,
                "sync-state.json",
            ).writeText(buildJsonObject { put("baseEtag", etag) }.toString(), Charsets.UTF_8)
            locationInfo?.let { NextcloudLocationInfoStore.write(dataDirectory, it) }
        }

        private fun readState(stateFile: File): String =
            Json
                .parseToJsonElement(
                    stateFile.readText(Charsets.UTF_8),
                ).jsonObject
                .getValue("baseEtag")
                .jsonPrimitive.content
    }
}

private fun rebasePending(
    file: File,
    pending: List<ChangeSet>,
): PullResult {
    val rebased = ArrayList<ChangeSet>(pending.size)
    var conflicts: List<Conflict> = emptyList()
    var stopOutcome: SyncOutcome? = null
    var index = 0
    while (index < pending.size && stopOutcome == null && conflicts.isEmpty()) {
        val cs = pending[index++]
        when (val result = AtomicCommit.commit(file, listOf(cs))) {
            is CommitResult.Committed -> rebased += cs
            is CommitResult.Conflicts -> conflicts = result.conflicts
            is CommitResult.Failed -> stopOutcome = SyncOutcome.Offline(result.reason)
        }
    }
    return stopOutcome?.let(PullResult::Stop)
        ?: PullResult.Ready(pulled = true, rebased = rebased, conflicts = conflicts)
}

private fun idleOutcome(pulled: PullResult.Ready): SyncOutcome =
    when {
        pulled.conflicts.isNotEmpty() -> SyncOutcome.Conflicted(pulled.conflicts)
        pulled.pulled -> SyncOutcome.PulledOnly
        else -> SyncOutcome.UpToDate
    }
