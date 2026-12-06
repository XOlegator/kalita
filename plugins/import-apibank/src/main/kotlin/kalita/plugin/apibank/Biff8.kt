// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.apibank

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Just enough of the OLE2 Compound File Binary format ([MS-CFB]) to pull one named stream out of
 * a legacy `.xls`: header, DIFAT → FAT, directory, and the mini-stream for small streams.
 */
internal class CompoundFile(
    bytes: ByteArray,
) {
    private val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private val sectorSize: Int
    private val miniSectorSize: Int
    private val fat: IntArray
    private val directory: List<Entry>
    private val miniFat: IntArray
    private val miniStream: ByteArray
    private val miniCutoff: Int

    internal class Entry(
        val name: String,
        val type: Int,
        val start: Int,
        val size: Long,
    )

    init {
        require(bytes.size >= HEADER_SIZE && buf.getLong(0) == SIGNATURE) { "not an OLE2 compound file" }
        sectorSize = 1 shl buf.getShort(OFFSET_SECTOR_SHIFT).toInt()
        miniSectorSize = 1 shl buf.getShort(OFFSET_MINI_SECTOR_SHIFT).toInt()
        val fatSectorCount = buf.getInt(OFFSET_FAT_COUNT)
        val directoryStart = buf.getInt(OFFSET_DIR_START)
        miniCutoff = buf.getInt(OFFSET_MINI_CUTOFF)
        val miniFatStart = buf.getInt(OFFSET_MINIFAT_START)
        val difatStart = buf.getInt(OFFSET_DIFAT_START)
        val difatCount = buf.getInt(OFFSET_DIFAT_COUNT)

        fat = readFat(fatSectorCount, difatStart, difatCount)
        directory = parseDirectory(readChain(directoryStart))
        val root = directory.firstOrNull { it.type == DIR_TYPE_ROOT }
        miniStream = if (root != null && root.start >= 0) readChain(root.start) else ByteArray(0)
        miniFat = readMiniFat(miniFatStart)
    }

    private fun readFat(
        fatSectorCount: Int,
        difatStart: Int,
        difatCount: Int,
    ): IntArray {
        val fatSectors = ArrayList<Int>()
        for (i in 0 until HEADER_DIFAT_COUNT) {
            val s = buf.getInt(OFFSET_HEADER_DIFAT + INT_BYTES * i)
            if (s < 0) break // 0xFFFFFFFA..0xFFFFFFFF (FREESECT/ENDOFCHAIN/FATSECT/DIFSECT) are negative as Int
            fatSectors += s
        }
        var difat = difatStart
        var guard = 0
        while (difat >= 0 && guard++ < difatCount + 1) {
            val base = sectorOffset(difat)
            val slots = sectorSize / INT_BYTES - 1
            for (i in 0 until slots) {
                val s = buf.getInt(base + INT_BYTES * i)
                if (s < 0) break
                fatSectors += s
            }
            difat = buf.getInt(base + sectorSize - INT_BYTES)
        }
        val entriesPerSector = sectorSize / INT_BYTES
        val table = IntArray(fatSectors.size * entriesPerSector)
        fatSectors.forEachIndexed { n, s ->
            val base = sectorOffset(s)
            for (i in 0 until entriesPerSector) table[n * entriesPerSector + i] = buf.getInt(base + INT_BYTES * i)
        }
        check(fatSectors.size >= fatSectorCount.coerceAtMost(fatSectors.size))
        return table
    }

    private fun parseDirectory(dirBytes: ByteArray): List<Entry> =
        (0 until dirBytes.size / DIR_ENTRY_SIZE).map { i ->
            val base = i * DIR_ENTRY_SIZE
            val e = ByteBuffer.wrap(dirBytes, base, DIR_ENTRY_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            val nameLen = e.getShort(base + DIR_NAME_LEN_OFFSET).toInt().coerceIn(0, DIR_NAME_MAX_BYTES)
            val name = String(dirBytes, base, (nameLen - UTF16_CHAR_BYTES).coerceAtLeast(0), Charsets.UTF_16LE)
            Entry(
                name = name,
                type = dirBytes[base + DIR_TYPE_OFFSET].toInt(),
                start = e.getInt(base + DIR_START_OFFSET),
                size = e.getInt(base + DIR_SIZE_OFFSET).toLong() and UINT32_MASK,
            )
        }

    private fun readMiniFat(miniFatStart: Int): IntArray {
        if (miniFatStart < 0) return IntArray(0)
        val b = readChain(miniFatStart)
        val view = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return IntArray(b.size / INT_BYTES) { view.getInt(it * INT_BYTES) }
    }

    private fun sectorOffset(sector: Int) = HEADER_SIZE + sector * sectorSize

    private fun readChain(start: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var s = start
        var guard = 0
        while (s >= 0 && s < fat.size && guard++ <= fat.size) {
            val off = sectorOffset(s)
            if (off + sectorSize > buf.capacity()) break
            out.write(buf.array(), off, sectorSize)
            s = fat[s]
        }
        return out.toByteArray()
    }

    private fun readMiniChain(start: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var s = start
        var guard = 0
        while (s >= 0 && s < miniFat.size && guard++ <= miniFat.size) {
            val off = s * miniSectorSize
            if (off + miniSectorSize > miniStream.size) break
            out.write(miniStream, off, miniSectorSize)
            s = miniFat[s]
        }
        return out.toByteArray()
    }

    fun streamNames(): List<String> = directory.filter { it.type == DIR_TYPE_STREAM }.map { it.name }

    fun stream(name: String): ByteArray? {
        val e = directory.firstOrNull { it.type == DIR_TYPE_STREAM && it.name == name } ?: return null
        val raw = if (e.size < miniCutoff) readMiniChain(e.start) else readChain(e.start)
        return raw.copyOf(minOf(e.size, raw.size.toLong()).toInt())
    }

    private companion object {
        const val SIGNATURE = -2226271756974174256L // D0 CF 11 E0 A1 B1 1A E1
        const val HEADER_SIZE = 512
        const val INT_BYTES = 4
        const val UTF16_CHAR_BYTES = 2
        const val UINT32_MASK = 0xFFFFFFFFL
        const val OFFSET_SECTOR_SHIFT = 30
        const val OFFSET_MINI_SECTOR_SHIFT = 32
        const val OFFSET_FAT_COUNT = 44
        const val OFFSET_DIR_START = 48
        const val OFFSET_MINI_CUTOFF = 56
        const val OFFSET_MINIFAT_START = 60
        const val OFFSET_DIFAT_START = 68
        const val OFFSET_DIFAT_COUNT = 72
        const val OFFSET_HEADER_DIFAT = 76
        const val HEADER_DIFAT_COUNT = 109
        const val DIR_ENTRY_SIZE = 128
        const val DIR_NAME_LEN_OFFSET = 64
        const val DIR_NAME_MAX_BYTES = 64
        const val DIR_TYPE_OFFSET = 66
        const val DIR_START_OFFSET = 116
        const val DIR_SIZE_OFFSET = 120
        const val DIR_TYPE_STREAM = 2
        const val DIR_TYPE_ROOT = 5
    }
}

/** One parsed worksheet: cell values by (row, column), zero-based; text, `Double` or `Boolean`. */
internal class BiffSheet(
    val name: String,
    val cells: Map<Pair<Int, Int>, Any>,
) {
    val rowCount: Int = (cells.keys.maxOfOrNull { it.first } ?: -1) + 1

    fun text(
        row: Int,
        col: Int,
    ): String? = cells[row to col] as? String

    fun value(
        row: Int,
        col: Int,
    ): Any? = cells[row to col]

    /** All cells of [row] in column order. */
    fun row(row: Int): List<Pair<Int, Any>> =
        cells.filterKeys { it.first == row }.map { it.key.second to it.value }.sortedBy { it.first }
}

/**
 * The BIFF8 (Excel 97–2003) record subset a statement export actually uses: inline text
 * (`LABEL`), shared-string text (`SST` + `LABELSST`, `CONTINUE`-split), numbers (`NUMBER`, `RK`,
 * `MULRK`), formula results (`FORMULA` + following `STRING`), and sheet boundaries. Only the
 * first worksheet is returned. Formatting, formulas themselves, charts and everything else is
 * skipped on purpose.
 */
internal object Biff8 {
    private class SheetState {
        val sst = ArrayList<String>()
        var sheetName = "Sheet1"
        var inFirstSheet = false
        var sheetsSeen = 0
        val cells = LinkedHashMap<Pair<Int, Int>, Any>()
        var pendingFormula: Pair<Int, Int>? = null
        var done = false
    }

    fun firstSheet(workbook: ByteArray): BiffSheet {
        val buf = ByteBuffer.wrap(workbook).order(ByteOrder.LITTLE_ENDIAN)
        val state = SheetState()
        var pos = 0
        while (pos + RECORD_HEADER_BYTES <= workbook.size && !state.done) {
            val type = buf.getShort(pos).toInt() and UINT16_MASK
            val len = buf.getShort(pos + SHORT_BYTES).toInt() and UINT16_MASK
            val start = pos + RECORD_HEADER_BYTES
            if (start + len > workbook.size) break
            if (type == SST) {
                val (strings, next) = readSst(workbook, pos)
                state.sst += strings
                pos = next
            } else {
                handleRecord(buf, state, type, start, len)
                pos = start + len
            }
        }
        return BiffSheet(state.sheetName, state.cells)
    }

    private fun handleRecord(
        buf: ByteBuffer,
        state: SheetState,
        type: Int,
        start: Int,
        len: Int,
    ) {
        when {
            type == BOF -> handleBof(buf, state, start, len)
            type == EOF && state.inFirstSheet -> state.done = true
            type == BOUNDSHEET && state.sheetsSeen == 0 && state.sheetName == "Sheet1" ->
                state.sheetName = readShortUnicode(buf, start + CELL_HEADER_BYTES)
            state.inFirstSheet -> handleSheetRecord(buf, state, type, start, len)
        }
    }

    private fun handleSheetRecord(
        buf: ByteBuffer,
        state: SheetState,
        type: Int,
        start: Int,
        len: Int,
    ) {
        when (type) {
            LABELSST -> {
                val idx = buf.getInt(start + CELL_HEADER_BYTES)
                state.sst.getOrNull(idx)?.let { state.cells[cellCoords(buf, start)] = it }
            }
            LABEL, RSTRING -> {
                val charCount = buf.getShort(start + CELL_HEADER_BYTES).toInt() and UINT16_MASK
                state.cells[cellCoords(buf, start)] = readUnicode(buf, charCount, start + LABEL_FLAGS_OFFSET).first
            }
            NUMBER -> state.cells[cellCoords(buf, start)] = buf.getDouble(start + CELL_HEADER_BYTES)
            RK -> state.cells[cellCoords(buf, start)] = decodeRk(buf.getInt(start + CELL_HEADER_BYTES))
            MULRK -> readMulRk(buf, state, start, len)
            FORMULA -> handleFormula(buf, state, start)
            STRING -> handleFormulaString(buf, state, start)
        }
    }

    private fun handleBof(
        buf: ByteBuffer,
        state: SheetState,
        start: Int,
        len: Int,
    ) {
        val kind = if (len >= RECORD_HEADER_BYTES) buf.getShort(start + SHORT_BYTES).toInt() and UINT16_MASK else 0
        if (kind == SUBSTREAM_WORKSHEET) {
            state.sheetsSeen++
            state.inFirstSheet = state.sheetsSeen == 1
        }
    }

    private fun readMulRk(
        buf: ByteBuffer,
        state: SheetState,
        start: Int,
        len: Int,
    ) {
        val row = buf.getShort(start).toInt() and UINT16_MASK
        val firstCol = buf.getShort(start + SHORT_BYTES).toInt() and UINT16_MASK
        val lastCol = buf.getShort(start + len - SHORT_BYTES).toInt() and UINT16_MASK
        for (c in firstCol..lastCol) {
            val rkOffset = start + RECORD_HEADER_BYTES + (c - firstCol) * MULRK_ENTRY_BYTES + SHORT_BYTES
            state.cells[row to c] = decodeRk(buf.getInt(rkOffset))
        }
    }

    private fun handleFormula(
        buf: ByteBuffer,
        state: SheetState,
        start: Int,
    ) {
        val at = cellCoords(buf, start)
        val b6 = buf.get(start + FORMULA_MARKER_OFFSET_1).toInt() and UINT8_MASK
        val b7 = buf.get(start + FORMULA_MARKER_OFFSET_2).toInt() and UINT8_MASK
        if (b6 == UINT8_MASK && b7 == UINT8_MASK) {
            when (buf.get(start + CELL_HEADER_BYTES).toInt()) {
                FORMULA_STRING_KIND -> state.pendingFormula = at
                FORMULA_BOOL_KIND -> state.cells[at] = buf.get(start + LABEL_FLAGS_OFFSET).toInt() != 0
            }
        } else {
            state.cells[at] = buf.getDouble(start + CELL_HEADER_BYTES)
        }
    }

    private fun handleFormulaString(
        buf: ByteBuffer,
        state: SheetState,
        start: Int,
    ) {
        val pending = state.pendingFormula
        if (state.inFirstSheet && pending != null) {
            val charCount = buf.getShort(start).toInt() and UINT16_MASK
            state.cells[pending] = readUnicode(buf, charCount, start + SHORT_BYTES).first
            state.pendingFormula = null
        }
    }

    private fun cellCoords(
        buf: ByteBuffer,
        start: Int,
    ): Pair<Int, Int> =
        (buf.getShort(start).toInt() and UINT16_MASK) to (buf.getShort(start + SHORT_BYTES).toInt() and UINT16_MASK)

    private const val RECORD_HEADER_BYTES = 4
    private const val CELL_HEADER_BYTES = 6
    private const val LABEL_FLAGS_OFFSET = 8
    private const val FORMULA_MARKER_OFFSET_1 = 12
    private const val FORMULA_MARKER_OFFSET_2 = 13
    private const val FORMULA_STRING_KIND = 0
    private const val FORMULA_BOOL_KIND = 1
    private const val MULRK_ENTRY_BYTES = 6
    private const val SHORT_BYTES = 2
    private const val UINT8_MASK = 0xFF
    private const val UINT16_MASK = 0xFFFF
    private const val SUBSTREAM_WORKSHEET = 0x0010

    private const val BOF = 0x0809
    private const val EOF = 0x000A
    private const val BOUNDSHEET = 0x0085
    private const val SST = 0x00FC
    private const val LABELSST = 0x00FD
    private const val LABEL = 0x0204
    private const val RSTRING = 0x00D6
    private const val NUMBER = 0x0203
    private const val RK = 0x027E
    private const val MULRK = 0x00BD
    private const val FORMULA = 0x0006
    private const val STRING = 0x0207
}

private const val BIFF_RECORD_HEADER_BYTES = 4
private const val BIFF_SST_RECORD = 0x00FC
private const val BIFF_CONTINUE_RECORD = 0x003C
private const val BIFF_SST_HEADER_BYTES = 8
private const val BIFF_SST_STRING_HEADER_BYTES = 3
private const val BIFF_SHORT_BYTES = 2
private const val BIFF_INT_BYTES = 4
private const val BIFF_UTF16_CHAR_BYTES = 2
private const val BIFF_RICH_RUN_BYTES = 4
private const val BIFF_UINT8_MASK = 0xFF
private const val BIFF_UINT16_MASK = 0xFFFF
private const val BIFF_FLAG_WIDE_CHAR = 0x01
private const val BIFF_FLAG_EXTENDED = 0x04
private const val BIFF_FLAG_RICH_TEXT = 0x08
private const val RK_DIV100_BIT = 1
private const val RK_INT_BIT = 2
private const val RK_INT_SHIFT = 2
private const val RK_IEEE_MASK = 0xFFFFFFFCL
private const val RK_IEEE_SHIFT = 32
private const val RK_DIVISOR = 100.0

private fun decodeRk(rk: Int): Double {
    val div100 = rk and RK_DIV100_BIT != 0
    val isInt = rk and RK_INT_BIT != 0
    val v =
        if (isInt) {
            (rk shr RK_INT_SHIFT).toDouble()
        } else {
            java.lang.Double.longBitsToDouble((rk.toLong() and RK_IEEE_MASK) shl RK_IEEE_SHIFT)
        }
    return if (div100) v / RK_DIVISOR else v
}

/** BIFF8 short unicode string (8-bit length), as in BOUNDSHEET. */
private fun readShortUnicode(
    buf: ByteBuffer,
    at: Int,
): String {
    val len = buf.get(at).toInt() and BIFF_UINT8_MASK
    return readUnicode(buf, len, at + 1).first
}

/**
 * A BIFF8 unicode string whose character count [len] is already known; [flagsAt] points at the
 * option flags byte. Returns the text and the offset just past it (runs/ext data skipped).
 */
private fun readUnicode(
    buf: ByteBuffer,
    len: Int,
    flagsAt: Int,
): Pair<String, Int> {
    val flags = buf.get(flagsAt).toInt() and BIFF_UINT8_MASK
    var p = flagsAt + 1
    val runs =
        if (flags and BIFF_FLAG_RICH_TEXT != 0) {
            (buf.getShort(p).toInt() and BIFF_UINT16_MASK).also { p += BIFF_SHORT_BYTES }
        } else {
            0
        }
    val ext = if (flags and BIFF_FLAG_EXTENDED != 0) buf.getInt(p).also { p += BIFF_INT_BYTES } else 0
    val wide = flags and BIFF_FLAG_WIDE_CHAR != 0
    val text =
        if (wide) {
            String(buf.array(), p, len * BIFF_UTF16_CHAR_BYTES, Charsets.UTF_16LE).also {
                p += len * BIFF_UTF16_CHAR_BYTES
            }
        } else {
            String(buf.array(), p, len, Charsets.ISO_8859_1).also { p += len }
        }
    p += runs * BIFF_RICH_RUN_BYTES + ext
    return text to p
}

private class SstCursor(
    private val wb: ByteArray,
    private val buf: ByteBuffer,
    private val chunks: List<IntRange>,
) {
    var chunk = 0
    var pos = chunks[0].first + BIFF_SST_HEADER_BYTES

    fun ensure(need: Int) {
        while (chunk < chunks.size - 1 && pos + need > chunks[chunk].last + 1) {
            chunk++
            pos = chunks[chunk].first
        }
    }

    fun hasHeader(): Boolean {
        ensure(BIFF_SST_STRING_HEADER_BYTES)
        return chunk < chunks.size && pos + BIFF_SST_STRING_HEADER_BYTES <= chunks[chunk].last + 1
    }

    fun readNextString(): String {
        val len = buf.getShort(pos).toInt() and BIFF_UINT16_MASK
        pos += BIFF_SHORT_BYTES
        var flags = buf.get(pos).toInt() and BIFF_UINT8_MASK
        pos += 1
        val runs = readRunsCount(flags)
        val ext = readExtSize(flags)
        val sb = StringBuilder(len)
        var remaining = len
        while (remaining > 0) {
            val wide = flags and BIFF_FLAG_WIDE_CHAR != 0
            val charBytes = if (wide) BIFF_UTF16_CHAR_BYTES else 1
            val avail = (chunks[chunk].last + 1 - pos) / charBytes
            if (avail <= 0) {
                if (chunk >= chunks.size - 1) break
                chunk++
                pos = chunks[chunk].first
                flags = buf.get(pos).toInt() and BIFF_UINT8_MASK
                pos += 1
            } else {
                val take = minOf(avail, remaining)
                val charset = if (wide) Charsets.UTF_16LE else Charsets.ISO_8859_1
                sb.append(String(wb, pos, take * charBytes, charset))
                pos += take * charBytes
                remaining -= take
            }
        }
        skipTrailingBytes(runs * BIFF_RICH_RUN_BYTES + ext)
        return sb.toString()
    }

    private fun readRunsCount(flags: Int): Int =
        if (flags and BIFF_FLAG_RICH_TEXT != 0) {
            ensure(BIFF_SHORT_BYTES)
            (buf.getShort(pos).toInt() and BIFF_UINT16_MASK).also { pos += BIFF_SHORT_BYTES }
        } else {
            0
        }

    private fun readExtSize(flags: Int): Int =
        if (flags and BIFF_FLAG_EXTENDED != 0) {
            ensure(BIFF_INT_BYTES)
            buf.getInt(pos).also { pos += BIFF_INT_BYTES }
        } else {
            0
        }

    private fun skipTrailingBytes(bytesToSkip: Int) {
        var skip = bytesToSkip
        while (skip > 0) {
            val here = minOf(skip, chunks[chunk].last + 1 - pos)
            pos += here
            skip -= here
            if (skip > 0 && chunk < chunks.size - 1) {
                chunk++
                pos = chunks[chunk].first
            } else if (skip > 0) {
                break
            }
        }
    }
}

/**
 * The shared string table, which may spill into `CONTINUE` records — and a string may be cut at a
 * record boundary, where the continuation starts with a fresh flags byte (the compressed/wide
 * choice can change mid-string). Returns the strings and the offset of the first record after the
 * SST and its continuations.
 */
private fun readSst(
    wb: ByteArray,
    sstPos: Int,
): Pair<List<String>, Int> {
    val buf = ByteBuffer.wrap(wb).order(ByteOrder.LITTLE_ENDIAN)
    val chunks = ArrayList<IntRange>()
    var pos = sstPos
    var first = true
    while (pos + BIFF_RECORD_HEADER_BYTES <= wb.size) {
        val type = buf.getShort(pos).toInt() and BIFF_UINT16_MASK
        val len = buf.getShort(pos + BIFF_SHORT_BYTES).toInt() and BIFF_UINT16_MASK
        val expected = if (first) BIFF_SST_RECORD else BIFF_CONTINUE_RECORD
        if (type != expected) break
        chunks += (pos + BIFF_RECORD_HEADER_BYTES) until (pos + BIFF_RECORD_HEADER_BYTES + len)
        pos += BIFF_RECORD_HEADER_BYTES + len
        first = false
    }
    val strings = ArrayList<String>()
    if (chunks.isNotEmpty()) {
        val unique = buf.getInt(chunks[0].first + BIFF_INT_BYTES)
        val cursor = SstCursor(wb, buf, chunks)
        for (ignored in 0 until unique) {
            if (!cursor.hasHeader()) break
            strings += cursor.readNextString()
        }
    }
    return strings to pos
}

/** `.xls` bytes → first worksheet, through [CompoundFile] + [Biff8]. */
internal fun readXlsFirstSheet(bytes: ByteArray): BiffSheet {
    val cfb = CompoundFile(bytes)
    val stream =
        cfb.stream("Workbook") ?: cfb.stream("Book")
            ?: error("no Workbook stream in the file (streams: ${cfb.streamNames()})")
    return Biff8.firstSheet(stream)
}
