// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.presentation.AppStrings
import kalita.presentation.OnboardingStrings
import kalita.storage.api.DbLocation
import kalita.storage.api.SubmitResult
import kalita.storage.api.SyncStatus
import kalita.storage.mdb.NewDatabaseTemplate
import kalita.sync.NextcloudCredentials
import kalita.sync.NextcloudStorageProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest

private const val NEXTCLOUD_CACHE_HASH_CHARS = 32

/** Non-secret bookkeeping for "which Nextcloud location opens at launch" (FR-S2's half of
 * "the last database opens at launch", dev_plan.md §9.4) — the app password itself never goes
 * here, only into [AndroidAppController.secretStore]. Deliberately a plain file next to `Data.mdb`,
 * not Android `SharedPreferences`: [AndroidAppController] takes no [android.content.Context] at all
 * (see the class doc comment on plain-JVM testability), and this needs nothing SharedPreferences
 * would give that a JSON file in the already-available [AndroidAppController.filesDir] doesn't. */
internal fun AndroidAppController.nextcloudLocationFile(): File = File(filesDir, "nextcloud-location.json")

/**
 * FR-A7 «Синхронизировать»: one §10.2 round trip — push the queue, pull what is newer, rebase on
 * conflict ([kalita.storage.api.StorageSession.refresh]). Local-only databases have nothing to sync.
 * Runs on [AndroidAppController.ioDispatcher]: a real network call, which Android refuses on the main thread.
 * A changed snapshot is re-published, so the journal shows what the other device wrote.
 */
suspend fun AndroidAppController.syncNow(): SyncStatus? =
    withContext(ioDispatcher) {
        val sess = session
        when {
            sess == null -> null
            sess.status is SyncStatus.Local || sess.status is SyncStatus.ReadOnly -> sess.status
            else -> {
                runCatching {
                    flushCloudReceiptQueue()
                    syncCloudReceiptSettings()
                }.onFailure { if (it is CancellationException) throw it }
                runCatching { sess.refresh() }.fold(
                    onSuccess = { changed ->
                        if (changed) publish(sess) else setSyncStatus(sess.status)
                        sess.status
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        val offline = SyncStatus.Offline(err.message ?: err.javaClass.simpleName)
                        setSyncStatus(offline)
                        offline
                    },
                )
            }
        }
    }

/**
 * FR-S1 "Переместить базу в Nextcloud": uploads the currently open local `Data.mdb` as the
 * initial server copy, then opens that same network location in its place. [credentials] are
 * remembered afterward — a later [openIfExists] (app restart)
 * reopens the same location without asking to log in again.
 */
suspend fun AndroidAppController.moveToNextcloud(
    credentials: NextcloudCredentials,
    remotePath: String,
): SubmitResult =
    withContext(ioDispatcher) {
        if (!databaseFile.isFile) {
            SubmitResult.Failed(AppStrings.NEXTCLOUD_NO_LOCAL_DB)
        } else {
            val location = buildNextcloudLocation(credentials, remotePath)
            when (val move = NextcloudStorageProvider.moveLocalDatabaseToNextcloud(databaseFile, location)) {
                is NextcloudStorageProvider.MoveResult.Moved -> {
                    openNextcloudLocation(location)
                    SubmitResult.Applied(emptyMap())
                }
                is NextcloudStorageProvider.MoveResult.AlreadyExistsOnServer ->
                    SubmitResult.Failed(AppStrings.NEXTCLOUD_ALREADY_EXISTS)
                is NextcloudStorageProvider.MoveResult.Failed -> SubmitResult.Failed(move.reason)
            }
        }
    }

/** FR-S2 "Открыть базу из Nextcloud" — on another device, or the first time this one sees this location. */
suspend fun AndroidAppController.openFromNextcloud(
    credentials: NextcloudCredentials,
    remotePath: String,
) = withContext(ioDispatcher) {
    openNextcloudLocation(buildNextcloudLocation(credentials, remotePath))
}

/** Generates a new X-Cash-compatible `Data.mdb`, uploads it to Nextcloud without overwriting, and opens it. */
suspend fun AndroidAppController.createInNextcloud(
    credentials: NextcloudCredentials,
    remotePath: String,
    template: NewDatabaseTemplate,
    languageCode: String,
): SubmitResult =
    withContext(ioDispatcher) {
        val location = buildNextcloudLocation(credentials, remotePath)
        when (val result = NextcloudStorageProvider.createDatabaseInNextcloud(location, template, languageCode)) {
            is NextcloudStorageProvider.MoveResult.Moved -> {
                openNextcloudLocation(location)
                SubmitResult.Applied(emptyMap())
            }
            is NextcloudStorageProvider.MoveResult.AlreadyExistsOnServer -> {
                setStateError(AppStrings.NEXTCLOUD_ALREADY_EXISTS)
                SubmitResult.Failed(AppStrings.NEXTCLOUD_ALREADY_EXISTS)
            }
            is NextcloudStorageProvider.MoveResult.Failed -> {
                val msg = OnboardingStrings.createFailed(result.reason)
                setStateError(msg)
                SubmitResult.Failed(msg)
            }
        }
    }

internal fun AndroidAppController.openNextcloudLocation(location: DbLocation.Nextcloud) {
    synchronized(this) {
        resetSession(AndroidAppState.Loading)
        runCatching {
            val sess = NextcloudStorageProvider.open(location)
            session = sess
            agentDataDirectory = location.dataDirectory
            activeNextcloudLocation = location
            publish(sess)
            rememberNextcloudLocation(location)
        }.onFailure { err ->
            if (err is CancellationException) throw err
            setStateError(err.message ?: err.toString())
        }
    }
}

internal fun AndroidAppController.rememberedNextcloudLocation(): DbLocation.Nextcloud? {
    val file = nextcloudLocationFile()
    val parsed =
        if (!file.isFile) {
            null
        } else {
            runCatching {
                val obj = Json.parseToJsonElement(file.readText()).jsonObject
                Triple(
                    obj.getValue("server").jsonPrimitive.content,
                    obj.getValue("loginName").jsonPrimitive.content,
                    obj.getValue("remotePath").jsonPrimitive.content,
                )
            }.getOrNull()
        }
    return parsed?.let { (server, loginName, remotePath) ->
        secretStore.get(secretKey(server, loginName))?.let { password ->
            DbLocation.Nextcloud(server, loginName, password, remotePath, nextcloudCacheDirectory(server, remotePath))
        }
    }
}

private fun AndroidAppController.buildNextcloudLocation(
    credentials: NextcloudCredentials,
    remotePath: String,
): DbLocation.Nextcloud =
    DbLocation.Nextcloud(
        credentials.server,
        credentials.loginName,
        credentials.appPassword,
        remotePath,
        nextcloudCacheDirectory(credentials.server, remotePath),
    )

/** Same hashing scheme as the desktop `AppController`'s own `nextcloudCacheDirectory` (dev_plan.md §9.4). */
private fun AndroidAppController.nextcloudCacheDirectory(
    server: String,
    remotePath: String,
): File {
    val digest = MessageDigest.getInstance("SHA-256").digest("$server|$remotePath".toByteArray())
    val hash = digest.joinToString("") { "%02x".format(it) }.take(NEXTCLOUD_CACHE_HASH_CHARS)
    return File(File(filesDir, "nextcloud-cache"), hash)
}

/** Called once a Nextcloud session actually opens — covers [moveToNextcloud], [openFromNextcloud]
 * and [openIfExists]'s own reuse of a previous one alike, so a later launch can find it again.
 * `SecretStore` key scheme matches the desktop `AppController`'s own (`secretKey`) — not load-
 * bearing (each platform's store is separate), kept identical only for readability. */
private fun AndroidAppController.rememberNextcloudLocation(location: DbLocation.Nextcloud) {
    secretStore.put(secretKey(location.server, location.loginName), location.appPassword)
    nextcloudLocationFile().writeText(
        buildJsonObject {
            put("server", location.server)
            put("loginName", location.loginName)
            put("remotePath", location.remotePath)
        }.toString(),
    )
}

private fun secretKey(
    server: String,
    loginName: String,
): String = "nextcloud|$server|$loginName"
