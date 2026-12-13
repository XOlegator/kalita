// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.storage.api.DbLocation
import kalita.storage.local.LocalStorageProvider
import kalita.storage.local.defaultDataDirectory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

/** Copies [input] into [AndroidAppController.filesDir] as `Data.mdb`, replacing whatever was open before —
 * an explicit switch back to local, so any remembered Nextcloud location stops shadowing it. */
fun AndroidAppController.importAndOpen(input: InputStream) {
    resetSession(AndroidAppState.Loading)
    runCatching {
        databaseFile.outputStream().use { out -> input.copyTo(out) }
        nextcloudLocationFile().delete()
        openPrivateFile()
    }.onFailure { err ->
        setStateError(err.message ?: err.toString())
    }
}

/**
 * Copies the current `Data.mdb` out to [output] (e.g. a SAF-picked destination). A plain
 * byte copy is safe while the session is open — same as [kalita.storage.local.BackupManager],
 * which copies the live file mid-session before every write; Jackcess has no separate WAL
 * state, and the OS lock guarding concurrent writers sits on a sidecar lock file, not on
 * `Data.mdb` itself.
 */
fun AndroidAppController.exportTo(output: OutputStream) {
    databaseFile.inputStream().use { it.copyTo(output) }
}

/** If a remembered Nextcloud location's password is still in [AndroidAppController.secretStore], reopens it
 * (FR-S2); otherwise, if `Data.mdb` is already there from a previous launch, opens that
 * instead; otherwise does nothing. `suspend` on [AndroidAppController.ioDispatcher] — reopening a Nextcloud
 * location can hit the network (a missing/stale local cache falls back to a real `GET`), and Android throws
 * `NetworkOnMainThreadException` for that on the calling thread outright; found live, the hard way, from the
 * UI-triggered [moveToNextcloud]/[openFromNextcloud] calls, which share this same exposure. */
suspend fun AndroidAppController.openIfExists() =
    withContext(ioDispatcher) {
        val location = rememberedNextcloudLocation()
        when {
            location != null -> openNextcloudLocation(location)
            databaseFile.isFile -> openPrivateFile()
            else -> setStateNoDatabase()
        }
    }

internal fun AndroidAppController.openPrivateFile() {
    synchronized(this) {
        runCatching {
            val sess = LocalStorageProvider.open(DbLocation.Local(databaseFile, defaultDataDirectory(databaseFile)))
            session = sess
            agentDataDirectory = defaultDataDirectory(databaseFile)
            publish(sess)
        }.onFailure { err ->
            if (err is CancellationException) throw err
            setStateError(err.message ?: err.toString())
        }
    }
}
