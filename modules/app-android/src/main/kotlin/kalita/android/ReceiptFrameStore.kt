// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.agent.api.ReceiptImage
import java.io.File
import java.nio.file.Files
import java.util.UUID

internal class ReceiptFrameStore(
    dataDirectory: File,
) {
    private val root = File(dataDirectory, "android-receipt-frames")
    private val proposals = File(dataDirectory, "receipt-proposals")

    fun <T> publishing(
        id: String,
        block: () -> T,
    ): T {
        val key = File(root, id).absoluteFile.normalize().path
        synchronized(lock) { active[key] = (active[key] ?: 0) + 1 }
        try {
            return block()
        } finally {
            synchronized(lock) {
                val count = active.getValue(key)
                if (count == 1) active.remove(key) else active[key] = count - 1
            }
        }
    }

    fun deleteOrphans() =
        synchronized(lock) {
            val proposalNames =
                if (Files.notExists(proposals.toPath())) {
                    emptySet()
                } else {
                    proposals.listFiles()?.map { it.name }?.toSet() ?: return@synchronized
                }
            root.listFiles()?.forEach { directory ->
                if (isOrphanFrameDirectory(directory, proposalNames)) {
                    runCatching { directory.deleteRecursively() }
                        .onFailure { /* best-effort: an undeleted orphan directory is only clutter */ }
                }
            }
        }

    private fun isOrphanFrameDirectory(
        directory: File,
        proposalNames: Set<String>,
    ): Boolean {
        val validDir = validId(directory.name) && directory.isDirectory && !Files.isSymbolicLink(directory.toPath())
        val insideRoot = directory.canonicalFile.parentFile == root.canonicalFile
        val activeOrLinked =
            directory.absoluteFile.normalize().path in active || "${directory.name}.json" in proposalNames
        return validDir && insideRoot && !activeOrLinked
    }

    fun save(
        id: String,
        images: List<ReceiptImage>,
    ) {
        require(validId(id))
        require(images.size <= MAX_FRAMES_PER_RECEIPT) { "Слишком много снимков чека" }
        if (images.isEmpty()) return
        check(root.mkdirs() || root.isDirectory) { "Не удалось создать хранилище снимков" }
        val directory = File(root, id)
        Files.createDirectory(directory.toPath())
        runCatching {
            images.forEachIndexed { index, image -> File(directory, "${index + 1}.jpg").writeBytes(image.bytes) }
        }.onFailure {
            directory.deleteRecursively()
        }.getOrThrow()
    }

    fun delete(id: String) {
        require(validId(id))
        File(root, id).deleteRecursively()
    }

    fun deleteFrames(id: String) {
        require(validId(id))
        val directory = File(root, id)
        require(directory.canonicalFile.parentFile == root.canonicalFile) { "Недопустимый каталог снимков" }
        check(directory.deleteRecursively()) { "Не удалось удалить снимки чека" }
    }

    fun frames(id: String): List<File> {
        val directory = File(root, id)
        return if (!validId(id) || directory.canonicalFile.parentFile != root.canonicalFile) {
            emptyList()
        } else {
            (1..MAX_FRAMES_PER_RECEIPT)
                .map { File(directory, "$it.jpg") }
                .filter { it.isFile && it.canonicalFile.parentFile == directory.canonicalFile }
        }
    }

    private fun validId(id: String): Boolean = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

    private companion object {
        const val MAX_FRAMES_PER_RECEIPT = 10
        val lock = Any()
        val active = mutableMapOf<String, Int>()
    }
}
