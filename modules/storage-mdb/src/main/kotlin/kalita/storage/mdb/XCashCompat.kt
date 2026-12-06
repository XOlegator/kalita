// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.storage.mdb

import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Compatibility of a `Data.mdb` with the *original* X-Cash 2.1.1.54 (dev_plan.md §3.8).
 *
 * Databases created by older X-Cash builds lack service tables (`_Languages`, `_Messages`, …) that
 * 2.1.1.54 reads on start-up; it then stops with «The Microsoft Jet database engine cannot find the input
 * table or query '_Languages'». That is a property of the file, not of anything Kalita wrote: the same
 * error appears on a copy taken before Kalita's first write. [upgrade] adds the missing tables (empty,
 * plus the small system lookups) and touches nothing else.
 */
sealed interface XCashCompatReport {
    /** The file has every service table X-Cash 2.1.1.54 needs. */
    data object Compatible : XCashCompatReport

    /**
     * [missing] tables and [missingColumns] (as `Table.Column`) would make X-Cash 2.1.1.54 stop with an
     * error on start-up or while using the corresponding feature.
     */
    data class Incompatible(
        val missing: List<String>,
        val missingColumns: List<String>,
    ) : XCashCompatReport
}

sealed interface UpgradeResult {
    data class Upgraded(
        val added: List<String>,
        val addedColumns: List<String>,
        val backup: File,
    ) : UpgradeResult

    data object NothingToDo : UpgradeResult

    data class Failed(
        val reason: String,
        val cause: Throwable? = null,
    ) : UpgradeResult
}

object XCashCompat {
    private val definitions: XCashCompatDefinitions by lazy { parseCompatDefinitions() }

    fun check(file: File): XCashCompatReport =
        Jackcess.open(file, readOnly = true).use { db ->
            val tables = findMissingTables(definitions, db).map(XCashTableDef::name)
            val columns = findMissingColumns(definitions, db).map { "${it.table}.${it.name}" }
            if (tables.isEmpty() &&
                columns.isEmpty()
            ) {
                XCashCompatReport.Compatible
            } else {
                XCashCompatReport.Incompatible(tables, columns)
            }
        }

    /**
     * Copy → add tables to the copy → reopen and verify → backup the original → atomic replace
     * (same discipline as [AtomicCommit]). The working file is untouched on any failure.
     */
    fun upgrade(
        workingFile: File,
        reference: File? = null,
    ): UpgradeResult {
        val target =
            try {
                workingFile.toPath().toRealPath().toFile()
            } catch (e: IOException) {
                return UpgradeResult.Failed(e.message ?: e.javaClass.simpleName, e)
            }
        return try {
            performUpgrade(target, reference)
        } catch (e: IOException) {
            UpgradeResult.Failed(e.message ?: e.javaClass.simpleName, e)
        } catch (e: IllegalArgumentException) {
            UpgradeResult.Failed(e.message ?: e.javaClass.simpleName, e)
        } catch (e: IllegalStateException) {
            UpgradeResult.Failed(e.message ?: e.javaClass.simpleName, e)
        }
    }

    private fun performUpgrade(
        target: File,
        reference: File?,
    ): UpgradeResult {
        val tmp = File(target.parentFile, target.name + ".kalita-tmp")
        return try {
            Files.copy(target.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            val (added, addedColumns) = applyChanges(tmp, reference)
            val validationError =
                if (added.isEmpty() && addedColumns.isEmpty() && reference == null) {
                    null
                } else {
                    verify(tmp, added, addedColumns)
                        ?: reference?.let { verifyMetadata(tmp, it) }
                }
            when {
                added.isEmpty() && addedColumns.isEmpty() && reference == null -> UpgradeResult.NothingToDo
                validationError != null -> UpgradeResult.Failed("verification failed: $validationError")
                else -> commitUpgrade(target, tmp, added, addedColumns)
            }
        } finally {
            tmp.delete()
        }
    }

    private fun applyChanges(
        tmp: File,
        reference: File?,
    ): Pair<List<String>, List<String>> =
        Jackcess.open(tmp, autoSync = false).use { db ->
            val todo = findMissingTables(definitions, db)
            todo.forEach { create(db, it) }
            val columns = findMissingColumns(definitions, db)
            columns.forEach { c ->
                val column = ColumnBuilder(c.name, c.type)
                if (c.size > 0) Jackcess.lengthInUnits(column, c.size)
                column.addToTable(db.getTable(c.table))
            }
            if (reference != null) syncMetadata(db, reference)
            db.flush()
            todo.map(XCashTableDef::name) to columns.map { "${it.table}.${it.name}" }
        }

    private fun commitUpgrade(
        target: File,
        tmp: File,
        added: List<String>,
        addedColumns: List<String>,
    ): UpgradeResult {
        val backup =
            File(
                target.parentFile,
                target.nameWithoutExtension + ".pre-xcash-upgrade-" + STAMP.format(LocalDateTime.now()) + ".mdb",
            )
        Files.copy(target.toPath(), backup.toPath(), StandardCopyOption.COPY_ATTRIBUTES)
        FileChannel.open(tmp.toPath(), StandardOpenOption.WRITE).use { it.force(true) }
        Files.move(
            tmp.toPath(),
            target.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
        return UpgradeResult.Upgraded(added, addedColumns, backup)
    }

    /**
     * The tables that describe X-Cash's own screens (which registers, columns, filters each journal has).
     * Their rows reference each other by id, so they only work as a consistent set: an older database
     * carries the previous generation of the set, and 2.1.1.54 then builds a blank «Доходы/Расходы» tab
     * (verified by swapping them one group at a time). They hold no user data.
     */
    private val METADATA_TABLES =
        listOf("_Tables", "_Columns", "_Objects", "_Registers", "_RegistersColumns", "_RegistersTables")

    /** Replaces the rows of [METADATA_TABLES] with those of [reference], a pristine X-Cash 2.1.1.54 `Data.mdb`. */
    private fun syncMetadata(
        db: Database,
        reference: File,
    ) {
        Jackcess.open(reference, readOnly = true).use { ref ->
            db.isAllowAutoNumberInsert = true
            for (name in METADATA_TABLES) {
                val target = db.getTable(name) ?: error("$name is missing from the database")
                val source = ref.getTable(name) ?: error("$name is missing from the reference database")
                val cursor = Jackcess.cursor(target)
                while (cursor.moveToNextRow()) cursor.deleteCurrentRow()
                val known = target.columns.map { it.name }.toSet()
                for (row in source) target.addRowFromMap(row.filterKeys { it in known })
            }
        }
    }

    private fun verifyMetadata(
        file: File,
        reference: File,
    ): String? =
        Jackcess.open(file, readOnly = true).use { db ->
            Jackcess.open(reference, readOnly = true).use { ref ->
                METADATA_TABLES.firstNotNullOfOrNull { name -> verifyMetadataTable(db, ref, name) }
            }
        }

    private fun verifyMetadataTable(
        db: Database,
        ref: Database,
        name: String,
    ): String? {
        val expected = ref.getTable(name).rowCount
        val actual = db.getTable(name).rowCount
        return if (actual != expected) {
            "$name: expected $expected rows, found $actual"
        } else {
            db.getTable(name).indexes.firstNotNullOfOrNull { index ->
                val walked = Jackcess.cursor(index).count()
                if (walked != actual) "$name: index ${index.name} lists $walked of $actual rows" else null
            }
        }
    }

    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    private fun create(
        db: Database,
        def: XCashTableDef,
    ) = createCompatTable(db, def)

    private fun verify(
        file: File,
        added: List<String>,
        addedColumns: List<String>,
    ): String? = verifyUpgradedCopy(definitions, file, added, addedColumns)
}

/**
 * Raw catalog names, trimmed: old databases hold e.g. `_Conformity ` (trailing space)
 * that the table lookup misses.
 */
private fun catalogNames(db: Database): Set<String> =
    db.getSystemTable("MSysObjects").map { it["Name"].toString().trim().lowercase() }.toSet()

private fun findMissingTables(
    definitions: XCashCompatDefinitions,
    db: Database,
): List<XCashTableDef> {
    val have = catalogNames(db)
    return definitions.tables.filter { it.name.trim().lowercase() !in have }
}

private fun findMissingColumns(
    definitions: XCashCompatDefinitions,
    db: Database,
): List<XCashColumnDef> =
    definitions.columns.filter { c ->
        val table = db.getTable(c.table)
        table != null && table.columns.none { it.name.equals(c.name, ignoreCase = true) }
    }

private fun createCompatTable(
    db: Database,
    def: XCashTableDef,
) {
    val builder = TableBuilder(def.name)
    for ((name, type, size) in def.columns) {
        val column = ColumnBuilder(name, type)
        if (size > 0) Jackcess.lengthInUnits(column, size)
        if (name in def.autoNumber) Jackcess.autoNumber(column)
        builder.addColumn(column)
    }
    for ((name, primary, columns) in def.indexes) {
        val index = indexOnColumns(IndexBuilder(name), true, columns)
        builder.addIndex(if (primary) Jackcess.primaryKey(index) else index)
    }
    val table = builder.toTable(db)
    for (row in def.rows) {
        val values =
            LinkedHashMap<String, Any?>(def.columns.size).apply {
                def.columns.forEachIndexed { i, (name, type, _) ->
                    put(
                        name,
                        if (name in def.autoNumber) Jackcess.AUTO_NUMBER else convertCompatValue(row[i], type),
                    )
                }
            }
        table.addRowFromMap(values)
    }
}

private fun verifyUpgradedCopy(
    definitions: XCashCompatDefinitions,
    file: File,
    added: List<String>,
    addedColumns: List<String>,
): String? =
    Jackcess.open(file, readOnly = true).use { db ->
        added.firstNotNullOfOrNull { verifyAddedTable(definitions, db, it) }
            ?: addedColumns.firstNotNullOfOrNull { verifyAddedColumn(db, it) }
            ?: (SchemaFingerprint.check(db) as? SchemaCheck.Mismatch)?.let { "schema changed: ${it.problems}" }
    }

private fun verifyAddedTable(
    definitions: XCashCompatDefinitions,
    db: Database,
    name: String,
): String? {
    val table = db.getTable(name) ?: return "$name missing after upgrade"
    val expected =
        definitions.tables
            .first { it.name == name }
            .rows.size
    return if (table.rowCount != expected) {
        "$name: expected $expected rows, found ${table.rowCount}"
    } else {
        table.indexes.firstNotNullOfOrNull { index ->
            val walked = Jackcess.cursor(index).count()
            if (walked != table.rowCount) {
                "$name: index ${index.name} lists $walked of ${table.rowCount} rows"
            } else {
                null
            }
        }
    }
}

private fun verifyAddedColumn(
    db: Database,
    qualified: String,
): String? {
    val (table, column) = qualified.split('.', limit = 2)
    return if (db.getTable(table).columns.none { it.name == column }) {
        "$qualified missing after upgrade"
    } else {
        null
    }
}

private class XCashTableDef(
    val name: String,
) {
    val columns = mutableListOf<Triple<String, DataType, Int>>()
    val autoNumber = mutableSetOf<String>()
    val indexes = mutableListOf<Triple<String, Boolean, List<String>>>()
    val rows = mutableListOf<List<String?>>()
}

private class XCashColumnDef(
    val table: String,
    val name: String,
    val type: DataType,
    val size: Int,
)

private class XCashCompatDefinitions(
    val tables: List<XCashTableDef>,
    val columns: List<XCashColumnDef>,
)

private const val COL_TYPE = 3
private const val COL_SIZE = 4
private const val COL_AUTO = 4
private const val COL_INDEX_COLS = 3

private fun convertCompatValue(
    raw: String?,
    type: DataType,
): Any? =
    when {
        raw == null -> null
        type == DataType.LONG -> raw.toInt()
        type == DataType.BOOLEAN -> raw.toBoolean()
        type == DataType.SHORT_DATE_TIME -> LocalDateTime.parse(raw)
        type == DataType.MONEY -> BigDecimal(raw)
        else -> raw
    }

private fun unescapeCompatField(s: String): String? {
    if (s == "\\N") return null
    val sb = StringBuilder()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '\\' && i + 1 < s.length) {
            sb.append(
                when (val n = s[++i]) {
                    't' -> '\t'
                    'n' -> '\n'
                    'r' -> '\r'
                    else -> n
                },
            )
        } else {
            sb.append(c)
        }
        i++
    }
    return sb.toString()
}

private fun parseCompatDefinitions(): XCashCompatDefinitions {
    val stream =
        XCashCompat::class.java.getResourceAsStream("xcash-2.1-extra-tables.tsv")
            ?: error("xcash-2.1-extra-tables.tsv is missing from the classpath")
    val result = mutableListOf<XCashTableDef>()
    val extraColumns = mutableListOf<XCashColumnDef>()
    stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) continue
            val f = line.split('\t')
            when (f[0]) {
                "A" -> extraColumns.add(XCashColumnDef(f[1], f[2], DataType.valueOf(f[COL_TYPE]), f[COL_SIZE].toInt()))
                "T" -> result += XCashTableDef(f[1])
                "C" ->
                    result.last().run {
                        columns += Triple(f[1], DataType.valueOf(f[2]), f[COL_TYPE].toInt())
                        if (f[COL_AUTO] == "1") autoNumber += f[1]
                    }
                "I" -> result.last().indexes += Triple(f[1], f[2] == "pk", f[COL_INDEX_COLS].split(','))
                "R" -> result.last().rows += f.drop(1).map(::unescapeCompatField)
            }
        }
    }
    return XCashCompatDefinitions(result, extraColumns)
}
