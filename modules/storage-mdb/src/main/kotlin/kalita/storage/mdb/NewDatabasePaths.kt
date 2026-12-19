// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.storage.mdb

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Allocates safe non-overwriting paths for newly created X-Cash databases (`Data.mdb`).
 *
 * Because X-Cash requires the fixed filename `Data.mdb`, creating a new database inside a folder
 * that already contains `Data.mdb` places the new file in a timestamped subdirectory
 * (`YYYY-MM-DD_HH-MM/Data.mdb`), preserving the previous database intact.
 */
object NewDatabasePaths {
    const val DATABASE_FILE_NAME = "Data.mdb"
    private const val MAX_COLLISION_ATTEMPTS = 99
    private val FOLDER_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm")

    /** Formats a timestamped subfolder name such as `2026-12-19_19-05`. */
    fun formatTimestampFolder(now: LocalDateTime = LocalDateTime.now()): String = FOLDER_FORMAT.format(now)

    /**
     * Proposes a local `Data.mdb` path under [baseDir] that never collides with an existing file.
     * When [preferSubfolder] is `true` or [baseDir] already contains `Data.mdb`, allocates a unique
     * timestamped subfolder under [baseDir].
     */
    fun proposeLocalDatabaseFile(
        baseDir: File,
        preferSubfolder: Boolean = true,
        now: LocalDateTime = LocalDateTime.now(),
    ): File {
        val directFile = File(baseDir, DATABASE_FILE_NAME)
        return if (!preferSubfolder && !directFile.exists()) {
            directFile
        } else {
            val folder = allocateUniqueSubfolder(baseDir, formatTimestampFolder(now))
            File(folder, DATABASE_FILE_NAME)
        }
    }

    /**
     * Resolves a safe target `Data.mdb` inside the user-selected [selectedDir]. If [selectedDir]
     * already contains `Data.mdb`, automatically nests into a timestamped subfolder so the existing
     * database is never overwritten.
     */
    fun resolveSafeTargetInDirectory(
        selectedDir: File,
        now: LocalDateTime = LocalDateTime.now(),
    ): File = proposeLocalDatabaseFile(selectedDir, preferSubfolder = false, now = now)

    /**
     * Proposes a safe WebDAV remote path for a new database in [folderPath] given the folder's
     * existing child names ([existingNames]). If `Data.mdb` already exists in [folderPath],
     * nests into a non-colliding timestamped subfolder.
     */
    fun proposeRemoteDatabasePath(
        folderPath: String,
        existingNames: Collection<String>,
        now: LocalDateTime = LocalDateTime.now(),
    ): String {
        val cleanFolder = folderPath.trim('/')
        val lowerExisting = existingNames.map { it.lowercase() }.toSet()
        val hasExistingDb = DATABASE_FILE_NAME.lowercase() in lowerExisting
        val suffix =
            if (!hasExistingDb) {
                DATABASE_FILE_NAME
            } else {
                val baseName = formatTimestampFolder(now)
                val folderName = allocateUniqueName(baseName, lowerExisting)
                "$folderName/$DATABASE_FILE_NAME"
            }
        return if (cleanFolder.isEmpty()) "/$suffix" else "/$cleanFolder/$suffix"
    }

    private fun allocateUniqueSubfolder(
        baseDir: File,
        baseName: String,
    ): File {
        var candidate = File(baseDir, baseName)
        var counter = 1
        while (File(candidate, DATABASE_FILE_NAME).exists() && counter <= MAX_COLLISION_ATTEMPTS) {
            candidate = File(baseDir, "$baseName-${counter.toString().padStart(2, '0')}")
            counter++
        }
        return candidate
    }

    private fun allocateUniqueName(
        baseName: String,
        lowerExisting: Set<String>,
    ): String {
        var candidate = baseName
        var counter = 1
        while (candidate.lowercase() in lowerExisting && counter <= MAX_COLLISION_ATTEMPTS) {
            candidate = "$baseName-${counter.toString().padStart(2, '0')}"
            counter++
        }
        return candidate
    }
}
