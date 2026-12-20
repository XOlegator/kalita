// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.sync

import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Cleans ONLY processed receipt groups inside `receipt-inbox/processed/` — pending photos in
 * `receipt-inbox/YYYY-MM-DD/` are never touched.
 */
internal fun executeProcessedCleanup(
    client: NextcloudClient,
    processedRoot: String,
    cacheRoot: File,
    groups: List<CloudReceiptGroup>,
    options: CleanupOptions,
): CloudReceiptCleanupResult {
    val targets =
        groups.filter { group ->
            group.processed &&
                shouldDeleteProcessedGroup(group, options.olderThanDays, options.deleteAll, options.today)
        }
    var deletedFiles = 0
    var freedBytes = 0L
    var removedCache = 0
    val touchedDateFolders = LinkedHashSet<String>()
    for (group in targets) {
        deletedFiles += deleteRemoteGroup(client, group)
        freedBytes += group.totalBytes
        touchedDateFolders += group.dateFolder
        if (options.removeEmptyFoldersAndCache) {
            removedCache += deleteLocalCacheForGroup(cacheRoot, group)
        }
    }
    var removedFolders = 0
    if (options.removeEmptyFoldersAndCache) {
        for (dateFolder in touchedDateFolders) {
            if (removeFolderIfEmpty(client, "$processedRoot/$dateFolder")) removedFolders++
            val localDir = File(cacheRoot, dateFolder)
            if (localDir.isDirectory && localDir.list().orEmpty().isEmpty()) localDir.delete()
        }
    }
    return CloudReceiptCleanupResult(
        deletedGroups = targets.size,
        deletedFiles = deletedFiles,
        freedBytes = freedBytes,
        removedEmptyFolders = removedFolders,
        removedCacheFiles = removedCache,
    )
}

internal fun shouldDeleteProcessedGroup(
    group: CloudReceiptGroup,
    olderThanDays: Int?,
    deleteAll: Boolean,
    today: LocalDate,
): Boolean =
    when {
        deleteAll -> true
        olderThanDays == null -> false
        else -> {
            val groupDate = group.parsedDate
            groupDate != null && ChronoUnit.DAYS.between(groupDate, today) > olderThanDays
        }
    }

internal fun deleteRemoteGroup(
    client: NextcloudClient,
    group: CloudReceiptGroup,
): Int {
    var deleted = 0
    for (page in group.pages) {
        if (client.delete(page.remotePath)) deleted++
    }
    group.metaPath?.let { path ->
        if (client.delete(path)) deleted++
    }
    return deleted
}

internal fun deleteLocalCacheForGroup(
    cacheRoot: File,
    group: CloudReceiptGroup,
): Int {
    val folder = File(cacheRoot, group.dateFolder)
    if (!folder.isDirectory) return 0
    var removed = 0
    for (page in group.pages) {
        if (File(folder, page.fileName).delete()) removed++
        File(folder, "${page.fileName}.etag").delete()
    }
    return removed
}

internal fun removeFolderIfEmpty(
    client: NextcloudClient,
    folderPath: String,
): Boolean {
    val remaining = client.listOrEmpty(folderPath)
    return if (remaining.isEmpty()) client.delete(folderPath) else false
}

internal fun computeDirectorySize(dir: File): Long {
    if (!dir.isDirectory) return 0L
    return dir
        .walkTopDown()
        .filter { it.isFile && !it.name.endsWith(".etag") && !it.name.endsWith(".tmp") }
        .sumOf { it.length() }
}
