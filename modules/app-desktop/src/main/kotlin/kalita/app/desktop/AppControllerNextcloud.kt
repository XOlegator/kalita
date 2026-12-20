// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.presentation.AppStrings
import kalita.storage.api.DbLocation
import kalita.storage.api.SyncStatus
import kalita.storage.local.AgentChannelServer
import kalita.storage.local.toDataset
import kalita.sync.NextcloudCredentials
import kalita.sync.NextcloudStorageProvider
import java.io.File
import java.io.IOException
import java.security.MessageDigest

private const val NEXTCLOUD_CACHE_HASH_LENGTH = 32

internal fun AppController.nextcloudCacheDirectoryFor(
    server: String,
    remotePath: String,
): File {
    val digest = MessageDigest.getInstance("SHA-256").digest("$server|$remotePath".toByteArray())
    val hash = digest.joinToString("") { "%02x".format(it) }.take(NEXTCLOUD_CACHE_HASH_LENGTH)
    return settings.configDir
        .resolve("nextcloud-cache")
        .resolve(hash)
        .toFile()
}

private fun nextcloudSecretKey(
    server: String,
    loginName: String,
) = "nextcloud|$server|$loginName"

private fun AppController.rememberNextcloudLocation(location: DbLocation.Nextcloud) {
    secretStore.put(nextcloudSecretKey(location.server, location.loginName), location.appPassword)
    settings.nextcloudServer = location.server
    settings.nextcloudLoginName = location.loginName
    settings.nextcloudRemotePath = location.remotePath
    settings.lastLocationIsNextcloud = true
}

internal fun AppController.openNextcloudLocation(location: DbLocation.Nextcloud): OpenResult {
    closeDatabase()
    return try {
        val sess = NextcloudStorageProvider.open(location)
        session = sess
        currentDataDirectory = location.dataDirectory
        activeNextcloudLocation = location
        val readOnly = sess.status is SyncStatus.ReadOnly
        if (!readOnly) {
            agentChannel =
                AgentChannelServer.start(File(location.dataDirectory, "server-copy.mdb")) { changeSet ->
                    applyRemoteChangeSet(changeSet)
                }
        }
        val dataset = sess.snapshot.toDataset(currentDataDirectory)
        feedPresenters(dataset)
        mutableState.value = AppState.Ready(location.remotePath, readOnly, dataset)
        rememberNextcloudLocation(location)
        refreshCloudSummaryAsync(runAutoCleanup = !readOnly)
        OpenResult.Success(readOnly)
    } catch (e: IOException) {
        recordNextcloudError(e)
    } catch (e: IllegalStateException) {
        recordNextcloudError(e)
    } catch (e: IllegalArgumentException) {
        recordNextcloudError(e)
    }
}

private fun AppController.recordNextcloudError(e: Throwable): OpenResult.Failure {
    val msg = e.message ?: e.toString()
    mutableState.value = AppState.Error(msg)
    return OpenResult.Failure(msg)
}

/**
 * FR-S1 "Переместить базу в Nextcloud": uploads the currently open local database as the
 * initial server copy, then opens that same network location in its place.
 */
fun AppController.moveToNextcloud(
    credentials: NextcloudCredentials,
    remotePath: String,
): OpenResult =
    synchronized(this) {
        val currentFile = (mutableState.value as? AppState.Ready)?.filePath?.let(::File)
        if (currentFile == null) {
            OpenResult.Failure(AppStrings.NEXTCLOUD_NO_LOCAL_DB)
        } else {
            val location =
                DbLocation.Nextcloud(
                    credentials.server,
                    credentials.loginName,
                    credentials.appPassword,
                    remotePath,
                    nextcloudCacheDirectoryFor(credentials.server, remotePath),
                )
            when (val move = NextcloudStorageProvider.moveLocalDatabaseToNextcloud(currentFile, location)) {
                is NextcloudStorageProvider.MoveResult.Moved -> openNextcloudLocation(location)
                is NextcloudStorageProvider.MoveResult.AlreadyExistsOnServer ->
                    OpenResult.Failure(AppStrings.NEXTCLOUD_ALREADY_EXISTS)
                is NextcloudStorageProvider.MoveResult.Failed -> OpenResult.Failure(move.reason)
            }
        }
    }

/** FR-S2 "Открыть базу из Nextcloud". */
fun AppController.openFromNextcloud(
    credentials: NextcloudCredentials,
    remotePath: String,
): OpenResult =
    synchronized(this) {
        val location =
            DbLocation.Nextcloud(
                credentials.server,
                credentials.loginName,
                credentials.appPassword,
                remotePath,
                nextcloudCacheDirectoryFor(credentials.server, remotePath),
            )
        openNextcloudLocation(location)
    }

/**
 * FR-S2 at startup: reopens the remembered Nextcloud location if its password is still in
 * [AppController.secretStore].
 */
fun AppController.tryAutoOpenLastNextcloud(): OpenResult? =
    synchronized(this) {
        val creds = readNextcloudLocationFields()
        val password = creds?.let { secretStore.get(nextcloudSecretKey(it.first, it.second)) }
        if (creds == null || password == null) {
            null
        } else {
            val (server, loginName, remotePath) = creds
            openNextcloudLocation(
                DbLocation.Nextcloud(
                    server,
                    loginName,
                    password,
                    remotePath,
                    nextcloudCacheDirectoryFor(server, remotePath),
                ),
            )
        }
    }

private fun AppController.readNextcloudLocationFields(): Triple<String, String, String>? {
    val location =
        settings.nextcloudServer
            ?.takeIf { settings.lastLocationIsNextcloud }
            ?.let { server -> settings.nextcloudLoginName?.let { server to it } }
    val remotePath = settings.nextcloudRemotePath
    return if (location != null && remotePath != null) {
        Triple(location.first, location.second, remotePath)
    } else {
        null
    }
}
