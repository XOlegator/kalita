// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.sync

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val MAX_PREFIX_COLLISION_RETRIES = 20
private const val INDEX_RADIX_WIDTH = 2
private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH-mm-ss", Locale.ROOT)

/**
 * Companion-mode cloud receipt queue in Nextcloud (`receipt-inbox/`, dev_plan.md §CR).
 * Never touches `Data.mdb`; uses `ensureFolder` + `putIfAbsent` (`If-None-Match: *`) on uploads
 * so concurrent devices never overwrite each other's photos.
 */
class CloudReceiptInbox(
    private val client: NextcloudClient,
    dbRemotePath: String,
    val cacheRoot: File,
) {
    val pendingRoot: String = CloudReceiptNaming.baseReceiptInboxFolder(dbRemotePath)
    val processedRoot: String = "$pendingRoot/processed"

    fun uploadReceiptGroup(
        frames: List<CloudReceiptUploadFrame>,
        metaInput: CloudReceiptMetaInput,
    ): CloudReceiptGroup {
        require(frames.isNotEmpty()) { "At least one receipt frame is required" }
        val dateFolder = metaInput.capturedAt.toLocalDate().toString()
        val pendingFolder = "$pendingRoot/$dateFolder"
        val processedFolder = "$processedRoot/$dateFolder"
        client.ensureFolder(pendingFolder)

        val existingNames =
            (client.listOrEmpty(pendingFolder) + client.listOrEmpty(processedFolder))
                .filterNot { it.isFolder }
                .map { it.path.substringAfterLast('/') }
                .toMutableSet()

        return uploadWithUniquePrefix(
            UploadAttemptContext(client, pendingFolder, dateFolder, frames, metaInput, existingNames),
        )
    }

    fun listPending(): List<CloudReceiptGroup> = listGroupsUnder(client, pendingRoot, processed = false)

    fun listProcessed(): List<CloudReceiptGroup> = listGroupsUnder(client, processedRoot, processed = true)

    fun downloadToCache(group: CloudReceiptGroup): List<File> {
        val folder = File(cacheRoot, group.dateFolder)
        folder.mkdirs()
        return group.pages.map { page -> downloadCachedPage(client, folder, page) }
    }

    fun cachedPagesFor(group: CloudReceiptGroup): List<File> {
        val folder = File(cacheRoot, group.dateFolder)
        return group.pages.mapNotNull { page ->
            val target = File(folder, page.fileName)
            if (target.isFile && (page.sizeBytes <= 0L || target.length() == page.sizeBytes)) target else null
        }
    }

    fun groupIdFromCachePath(path: String): String? {
        val file = File(path).absoluteFile.normalize()
        val root = cacheRoot.absoluteFile.normalize()
        val rel =
            runCatching { file.toPath().toAbsolutePath().normalize() }
                .getOrNull()
                ?.let { target ->
                    val rootPath = root.toPath()
                    if (target.startsWith(rootPath)) rootPath.relativize(target) else null
                } ?: return null
        return if (rel.nameCount == 2) {
            CloudReceiptNaming.groupIdFromFileName(rel.getName(0).toString(), rel.getName(1).toString())
        } else {
            null
        }
    }

    fun moveToProcessed(
        groupId: String,
        policy: CloudReceiptRetentionPolicy,
    ): Boolean {
        val group = listPending().firstOrNull { it.id == groupId } ?: return false
        if (policy == CloudReceiptRetentionPolicy.DELETE_IMMEDIATELY) {
            deleteRemoteGroup(client, group)
            deleteLocalCacheForGroup(cacheRoot, group)
        } else {
            val targetFolder = "$processedRoot/${group.dateFolder}"
            client.ensureFolder(targetFolder)
            for (page in group.pages) {
                client.move(page.remotePath, "$targetFolder/${page.fileName}", overwrite = true)
            }
            group.metaPath?.let { metaPath ->
                client.move(metaPath, "$targetFolder/${metaPath.substringAfterLast('/')}", overwrite = true)
            }
        }
        removeFolderIfEmpty(client, "$pendingRoot/${group.dateFolder}")
        return true
    }

    fun deletePendingGroup(groupId: String): Boolean {
        val group = listPending().firstOrNull { it.id == groupId } ?: return false
        deleteRemoteGroup(client, group)
        deleteLocalCacheForGroup(cacheRoot, group)
        removeFolderIfEmpty(client, "$pendingRoot/${group.dateFolder}")
        return true
    }

    fun cleanupProcessed(
        olderThanDays: Int? = null,
        deleteAll: Boolean = false,
        removeEmptyFoldersAndCache: Boolean = true,
        today: LocalDate = LocalDate.now(),
    ): CloudReceiptCleanupResult =
        executeProcessedCleanup(
            client = client,
            processedRoot = processedRoot,
            cacheRoot = cacheRoot,
            groups = listProcessed(),
            options = CleanupOptions(olderThanDays, deleteAll, removeEmptyFoldersAndCache, today),
        )

    fun cacheSizeBytes(): Long = computeDirectorySize(cacheRoot)
}

private data class UploadAttemptContext(
    val client: NextcloudClient,
    val pendingFolder: String,
    val dateFolder: String,
    val frames: List<CloudReceiptUploadFrame>,
    val metaInput: CloudReceiptMetaInput,
    val existingNames: MutableSet<String>,
)

private fun uploadWithUniquePrefix(ctx: UploadAttemptContext): CloudReceiptGroup {
    val time = ctx.metaInput.capturedAt.toLocalTime()
    var prefix = CloudReceiptNaming.nextAvailablePrefix(time, ctx.existingNames)
    var attempt = 0
    while (attempt < MAX_PREFIX_COLLISION_RETRIES) {
        val uploaded = tryUploadPrefix(ctx, prefix)
        if (uploaded != null) return uploaded
        attempt++
        ctx.existingNames += "${prefix}_p1.jpg"
        prefix = bumpPrefix(time, prefix, attempt)
    }
    error("Could not allocate a unique receipt prefix in ${ctx.pendingFolder}")
}

private fun bumpPrefix(
    time: LocalTime,
    previous: String,
    attempt: Int,
): String {
    val currentNum = previous.substringAfterLast("_r").toIntOrNull() ?: 1
    val nextNum = currentNum + attempt
    return "${time.format(TIME_FORMAT)}_r${nextNum.toString().padStart(INDEX_RADIX_WIDTH, '0')}"
}

private fun tryUploadPrefix(
    ctx: UploadAttemptContext,
    prefix: String,
): CloudReceiptGroup? {
    val pages = ArrayList<CloudReceiptPage>(ctx.frames.size)
    val pageNames = ArrayList<String>(ctx.frames.size)
    for ((index, frame) in ctx.frames.withIndex()) {
        val name = CloudReceiptNaming.pageFileName(prefix, index + 1, frame.extension)
        val remotePath = "${ctx.pendingFolder}/$name"
        when (val put = ctx.client.putIfAbsent(remotePath, frame.bytes)) {
            is NextcloudPutResult.Applied -> {
                pageNames += name
                pages += CloudReceiptPage(name, remotePath, frame.bytes.size.toLong(), put.etag)
            }
            is NextcloudPutResult.PreconditionFailed -> {
                pages.forEach { ctx.client.delete(it.remotePath) }
                return null
            }
            is NextcloudPutResult.Failed -> {
                pages.forEach { ctx.client.delete(it.remotePath) }
                throw NextcloudHttpException(put.code, put.message)
            }
        }
    }
    val groupId = "${ctx.dateFolder}/$prefix"
    val meta =
        CloudReceiptMeta(
            receiptGroupId = groupId,
            capturedAt = ctx.metaInput.capturedAt.toString(),
            device = ctx.metaInput.device,
            pages = pageNames,
            accountHint = ctx.metaInput.accountHint,
            accountIdHint = ctx.metaInput.accountIdHint,
            note = ctx.metaInput.note,
            qrUrl = ctx.metaInput.qrUrl,
        )
    val metaPath = "${ctx.pendingFolder}/$prefix.meta.json"
    val metaBytes = CloudReceiptMetaJson.encode(meta).toByteArray(Charsets.UTF_8)
    ctx.client.putIfAbsent(metaPath, metaBytes)
    return CloudReceiptGroup(
        id = groupId,
        dateFolder = ctx.dateFolder,
        prefix = prefix,
        processed = false,
        pages = pages,
        metaPath = metaPath,
        meta = meta,
        totalBytes = pages.sumOf { it.sizeBytes },
    )
}

private fun listGroupsUnder(
    client: NextcloudClient,
    rootFolder: String,
    processed: Boolean,
): List<CloudReceiptGroup> {
    val dateFolders =
        client
            .listOrEmpty(rootFolder)
            .filter { it.isFolder }
            .map { it.path.substringAfterLast('/') }
            .filter { CloudReceiptNaming.isDateFolder(it) }
            .sortedDescending()
    return dateFolders.flatMap { dateFolder ->
        listGroupsInDateFolder(client, "$rootFolder/$dateFolder", dateFolder, processed)
    }
}

private fun listGroupsInDateFolder(
    client: NextcloudClient,
    folderPath: String,
    dateFolder: String,
    processed: Boolean,
): List<CloudReceiptGroup> {
    val entries = client.listOrEmpty(folderPath).filterNot { it.isFolder }
    val metaEntries = LinkedHashMap<String, NextcloudEntry>()
    val pagesByKey = LinkedHashMap<String, MutableList<CloudReceiptPage>>()
    for (entry in entries) {
        val name = entry.path.substringAfterLast('/')
        val metaPrefix = CloudReceiptNaming.metaPrefix(name)
        when {
            metaPrefix != null -> metaEntries[metaPrefix] = entry
            CloudReceiptNaming.isSupportedReceiptFile(name) -> {
                val key = CloudReceiptNaming.groupKeyForFile(name)
                pagesByKey.getOrPut(key) { ArrayList() } +=
                    CloudReceiptPage(name, entry.path, entry.size ?: 0L, entry.etag)
            }
        }
    }
    return pagesByKey.entries
        .map { (prefix, pages) ->
            val sortedPages =
                pages.sortedWith(
                    compareBy({ CloudReceiptNaming.pageSortOrder(it.fileName) }, { it.fileName }),
                )
            val metaEntry = metaEntries[prefix]
            val meta =
                metaEntry?.let {
                    client
                        .get(
                            it.path,
                        )?.bytes
                        ?.toString(Charsets.UTF_8)
                        ?.let(CloudReceiptMetaJson::decode)
                }
            CloudReceiptGroup(
                id = "$dateFolder/$prefix",
                dateFolder = dateFolder,
                prefix = prefix,
                processed = processed,
                pages = sortedPages,
                metaPath = metaEntry?.path,
                meta = meta,
                totalBytes = sortedPages.sumOf { it.sizeBytes },
            )
        }.sortedByDescending { it.prefix }
}

private fun downloadCachedPage(
    client: NextcloudClient,
    folder: File,
    page: CloudReceiptPage,
): File {
    val target = File(folder, page.fileName)
    val etagFile = File(folder, "${page.fileName}.etag")
    val cachedEtag = if (etagFile.isFile) runCatching { etagFile.readText(Charsets.UTF_8).trim() }.getOrNull() else null
    val upToDate = target.isFile && page.etag != null && cachedEtag == page.etag
    if (upToDate) return target
    val remote =
        client.get(page.remotePath)
            ?: error("Cloud receipt file is missing on server: ${page.remotePath}")
    val tmp = File(folder, "${page.fileName}.tmp")
    tmp.writeBytes(remote.bytes)
    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    etagFile.writeText(remote.etag, Charsets.UTF_8)
    return target
}
