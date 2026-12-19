// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.presentation.OnboardingStrings
import kalita.storage.api.DbLocation
import kalita.storage.local.LocalStorageProvider
import kalita.storage.local.defaultDataDirectory
import kalita.storage.mdb.NewDatabaseGenerator
import kalita.storage.mdb.NewDatabasePaths
import kalita.storage.mdb.NewDatabaseTemplate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime

private const val ACTIVE_LOCAL_DB_FILE = "active-local-db.txt"
private const val DATABASES_SUBDIR = "databases"

internal fun resolveActiveLocalDatabaseFile(filesDir: File): File {
    val rootDefault = File(filesDir, NewDatabasePaths.DATABASE_FILE_NAME)
    val marker = File(filesDir, ACTIVE_LOCAL_DB_FILE)
    if (!marker.isFile) return rootDefault
    val rel = marker.readText(StandardCharsets.UTF_8).trim()
    val candidate = if (rel.isEmpty()) rootDefault else File(filesDir, rel)
    return if (candidate.isFile) candidate else rootDefault
}

private fun AndroidAppController.persistActiveLocalDatabase(target: File) {
    databaseFile = target
    val rel = target.toRelativeString(filesDir).replace('\\', '/')
    filesDir.mkdirs()
    File(filesDir, ACTIVE_LOCAL_DB_FILE).writeText(rel, StandardCharsets.UTF_8)
}

/**
 * Proposes a non-overwriting local path for a new or imported `Data.mdb`.
 *
 * The first database lives at `filesDir/Data.mdb` (matching existing installs); every subsequent
 * database is placed in a timestamped subfolder under `filesDir/databases/YYYY-MM-DD_HH-MM/Data.mdb`
 * so previously used databases stay intact and switchable.
 */
fun AndroidAppController.proposeNewLocalDatabaseFile(now: LocalDateTime = LocalDateTime.now()): File {
    val rootDb = File(filesDir, NewDatabasePaths.DATABASE_FILE_NAME)
    return if (!rootDb.exists()) {
        rootDb
    } else {
        NewDatabasePaths.proposeLocalDatabaseFile(File(filesDir, DATABASES_SUBDIR), preferSubfolder = true, now = now)
    }
}

/** Lists all locally stored `Data.mdb` files (root plus timestamped subfolders), marking the active one. */
fun AndroidAppController.listLocalDatabases(): List<LocalDatabaseEntry> {
    val result = mutableListOf<LocalDatabaseEntry>()
    val activeCanonical = databaseFile.absoluteFile.normalize()
    val rootDb = File(filesDir, NewDatabasePaths.DATABASE_FILE_NAME)
    if (rootDb.isFile) {
        result +=
            LocalDatabaseEntry(
                file = rootDb,
                relativePath = NewDatabasePaths.DATABASE_FILE_NAME,
                isRoot = true,
                isCurrent = rootDb.absoluteFile.normalize() == activeCanonical,
            )
    }
    val subRoot = File(filesDir, DATABASES_SUBDIR)
    val subDirs =
        subRoot
            .listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            .orEmpty()
    for (dir in subDirs) {
        val db = File(dir, NewDatabasePaths.DATABASE_FILE_NAME)
        if (db.isFile) {
            result +=
                LocalDatabaseEntry(
                    file = db,
                    relativePath = "${dir.name}/${NewDatabasePaths.DATABASE_FILE_NAME}",
                    isRoot = false,
                    isCurrent = db.absoluteFile.normalize() == activeCanonical,
                )
        }
    }
    return result
}

/**
 * Copies [input] into app storage as `Data.mdb` without overwriting an existing valid database
 * (the first import lands at `filesDir/Data.mdb`; subsequent ones use a timestamped subfolder),
 * then opens it and clears any remembered Nextcloud location so local stays active.
 */
fun AndroidAppController.importAndOpen(input: InputStream) {
    val previousFile = databaseFile
    resetSession(AndroidAppState.Loading)
    val target = proposeNewLocalDatabaseFile()
    runCatching {
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> input.copyTo(out) }
        nextcloudLocationFile().delete()
        persistActiveLocalDatabase(target)
        openPrivateFile()
        if (state.value is AndroidAppState.Error) {
            target.delete()
            if (previousFile.isFile) persistActiveLocalDatabase(previousFile)
        }
    }.onFailure { err ->
        target.delete()
        if (previousFile.isFile) persistActiveLocalDatabase(previousFile)
        setStateError(err.message ?: err.toString())
    }
}

/**
 * Creates a brand-new X-Cash-compatible `Data.mdb` using [template] and [languageCode] in a safe
 * non-overwriting location, then opens it cleanly.
 */
fun AndroidAppController.createLocalDatabase(
    template: NewDatabaseTemplate,
    languageCode: String,
    now: LocalDateTime = LocalDateTime.now(),
) {
    val previousFile = databaseFile
    resetSession(AndroidAppState.Loading)
    val target = proposeNewLocalDatabaseFile(now)
    runCatching {
        NewDatabaseGenerator.create(target, template, languageCode, now)
        nextcloudLocationFile().delete()
        persistActiveLocalDatabase(target)
        openPrivateFile()
    }.onFailure { err ->
        if (previousFile.isFile) persistActiveLocalDatabase(previousFile)
        setStateError(OnboardingStrings.createFailed(err.message))
    }
}

/** Switches to an already stored local database [target] without modifying other local databases. */
fun AndroidAppController.switchLocalDatabase(target: File) {
    resetSession(AndroidAppState.Loading)
    nextcloudLocationFile().delete()
    persistActiveLocalDatabase(target)
    openPrivateFile()
}

/**
 * Copies the current `Data.mdb` out to [output] (e.g. a SAF-picked destination). A plain
 * byte copy is safe while the session is open — same as [kalita.storage.local.BackupManager].
 */
fun AndroidAppController.exportTo(output: OutputStream) {
    databaseFile.inputStream().use { it.copyTo(output) }
}

/** Reopens the remembered Nextcloud location or the active local `Data.mdb` if present. */
suspend fun AndroidAppController.openIfExists() =
    withContext(ioDispatcher) {
        val location = rememberedNextcloudLocation()
        val activeLocal =
            when {
                databaseFile.isFile -> databaseFile
                else -> listLocalDatabases().firstOrNull()?.file
            }
        when {
            location != null -> openNextcloudLocation(location)
            activeLocal != null -> {
                persistActiveLocalDatabase(activeLocal)
                openPrivateFile()
            }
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
