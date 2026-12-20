// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.sync

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object CloudReceiptNaming {
    private val DATE_FOLDER_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val GROUPED_PAGE_REGEX = Regex("""^(.+_r\d+)_p(\d+)\.[^.]+$""")
    private val LEGACY_PAGE_REGEX = Regex("""^(\d{2}-\d{2}-\d{2}_r\d+)_p(\d+)\.[^.]+$""")
    private const val META_SUFFIX = ".meta.json"
    private val RECEIPT_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "tiff", "tif", "bmp", "pdf")
    private val TIME_FMT = DateTimeFormatter.ofPattern("HH-mm-ss", Locale.ROOT)
    private const val INDEX_RADIX_WIDTH = 2
    private const val MAX_R_INDEX = 99

    fun isDateFolder(name: String): Boolean =
        DATE_FOLDER_REGEX.matches(name) && runCatching { LocalDate.parse(name) }.isSuccess

    fun isSupportedReceiptFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in RECEIPT_EXTENSIONS
    }

    fun metaPrefix(fileName: String): String? =
        if (fileName.endsWith(META_SUFFIX)) fileName.removeSuffix(META_SUFFIX) else null

    fun groupKeyForFile(fileName: String): String {
        val grouped = GROUPED_PAGE_REGEX.matchEntire(fileName)
        return grouped?.groupValues?.get(1) ?: fileName.substringBeforeLast('.').ifEmpty { fileName }
    }

    fun pageSortOrder(fileName: String): Int {
        val match = GROUPED_PAGE_REGEX.matchEntire(fileName)
        return match?.groupValues?.get(2)?.toIntOrNull() ?: Int.MAX_VALUE
    }

    fun baseReceiptInboxFolder(dbRemotePath: String): String {
        val parent =
            dbRemotePath
                .trim('/')
                .substringBeforeLast('/', "")
        return if (parent.isEmpty()) "receipt-inbox" else "$parent/receipt-inbox"
    }

    fun nextAvailablePrefix(
        time: LocalTime,
        existingNames: Set<String>,
    ): String {
        val timePart = time.format(TIME_FMT)
        val usedIndices =
            existingNames
                .mapNotNull { extractIndexForTime(it, timePart) }
                .toSet()
        var index = 1
        while (index in usedIndices && index < MAX_R_INDEX) index++
        return "${timePart}_r${index.toString().padStart(INDEX_RADIX_WIDTH, '0')}"
    }

    fun pageFileName(
        prefix: String,
        pageIndexOneBased: Int,
        extension: String,
    ): String {
        val cleanExt = extension.trimStart('.').lowercase(Locale.ROOT).ifBlank { "jpg" }
        return "${prefix}_p$pageIndexOneBased.$cleanExt"
    }

    fun groupIdFromFileName(
        dateFolder: String,
        fileName: String,
    ): String? {
        if (!isDateFolder(dateFolder) || !isSupportedReceiptFile(fileName)) return null
        val prefix = LEGACY_PAGE_REGEX.matchEntire(fileName)?.groupValues?.get(1) ?: groupKeyForFile(fileName)
        return "$dateFolder/$prefix"
    }

    private fun extractIndexForTime(
        fileName: String,
        timePart: String,
    ): Int? {
        val prefix = "${timePart}_r"
        return if (fileName.startsWith(prefix)) {
            fileName.removePrefix(prefix).takeWhile { it.isDigit() }.toIntOrNull()
        } else {
            null
        }
    }
}
