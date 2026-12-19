// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.presentation.AppStrings
import kalita.presentation.OnboardingStrings
import kalita.storage.api.DbLocation
import kalita.storage.mdb.NewDatabaseGenerator
import kalita.storage.mdb.NewDatabasePaths
import kalita.storage.mdb.NewDatabaseTemplate
import kalita.sync.NextcloudCredentials
import kalita.sync.NextcloudStorageProvider
import java.io.File
import java.io.IOException
import java.nio.file.Path

/**
 * Generates a brand-new X-Cash-compatible `Data.mdb` at [targetFile] using [template] and
 * [languageCode], then opens it cleanly (adding it to recent databases without touching any
 * previously opened database).
 */
fun AppController.createDatabase(
    targetFile: File,
    template: NewDatabaseTemplate,
    languageCode: String,
): OpenResult =
    synchronized(this) {
        val created =
            try {
                Result.success(NewDatabaseGenerator.create(targetFile, template, languageCode))
            } catch (e: IOException) {
                Result.failure(e)
            } catch (e: IllegalArgumentException) {
                Result.failure(e)
            }
        created.fold(
            onSuccess = { file -> openDatabase(file) },
            onFailure = { err -> OpenResult.Failure(OnboardingStrings.createFailed(err.message)) },
        )
    }

/**
 * Generates a brand-new X-Cash-compatible `Data.mdb`, uploads it to Nextcloud at [remotePath]
 * (creating missing parent folders and refusing to overwrite an existing server file), and opens
 * the resulting synced session.
 */
fun AppController.createInNextcloud(
    credentials: NextcloudCredentials,
    remotePath: String,
    template: NewDatabaseTemplate,
    languageCode: String,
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
        when (val result = NextcloudStorageProvider.createDatabaseInNextcloud(location, template, languageCode)) {
            is NextcloudStorageProvider.MoveResult.Moved -> openNextcloudLocation(location)
            is NextcloudStorageProvider.MoveResult.AlreadyExistsOnServer ->
                OpenResult.Failure(AppStrings.NEXTCLOUD_ALREADY_EXISTS)
            is NextcloudStorageProvider.MoveResult.Failed ->
                OpenResult.Failure(OnboardingStrings.createFailed(result.reason))
        }
    }

/** Default parent directory proposed when creating a new local database on desktop. */
internal fun defaultNewDatabaseDirectory(settings: AppSettings): File {
    val lastParent = settings.lastDatabasePath?.let { File(it).parentFile }?.takeIf { it.isDirectory }
    val base = lastParent ?: Path.of(System.getProperty("user.home"), "Documents", "kalita").toFile()
    return NewDatabasePaths.proposeLocalDatabaseFile(base, preferSubfolder = true).parentFile
}
