// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.storage.mdb

import kalita.storage.api.ApplyResult
import kalita.storage.api.ChangeSet
import kalita.storage.api.Conflict
import kalita.storage.api.Op
import kalita.storage.api.RowRef
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

sealed interface CommitResult {
    /** The working file now contains the changes; [tempKeys] maps new rows to their real ids. */
    data class Committed(
        val tempKeys: Map<TempKey, Long>,
    ) : CommitResult

    /** Nothing was written; the change sets stay queued until the conflicts are resolved. */
    data class Conflicts(
        val conflicts: List<Conflict>,
    ) : CommitResult

    /** Nothing was written (I/O error, failed verification, unknown schema). */
    data class Failed(
        val reason: String,
        val cause: Throwable? = null,
    ) : CommitResult
}

/**
 * Atomic commit of change sets into the working `Data.mdb` (ADR-0002, dev_plan.md §9.6):
 * copy → apply on the copy → reopen and verify → fsync → atomic replace. Any failure removes the
 * copy and leaves the working file untouched.
 */
object AtomicCommit {
    fun commit(
        workingFile: File,
        changeSets: List<ChangeSet>,
    ): CommitResult {
        // Replace the file a symlink points to, not the link itself (e.g. a database kept in a synced folder).
        val target =
            try {
                workingFile.toPath().toRealPath().toFile()
            } catch (e: IOException) {
                return CommitResult.Failed(e.message ?: e.javaClass.simpleName, e)
            }
        val tmp = File(target.parentFile, target.name + ".kalita-tmp")
        return try {
            applyOnCopyAndReplace(target, tmp, changeSets)
        } catch (e: IOException) {
            CommitResult.Failed(e.message ?: e.javaClass.simpleName, e)
        } catch (e: IllegalArgumentException) {
            CommitResult.Failed(e.message ?: e.javaClass.simpleName, e)
        } catch (e: IllegalStateException) {
            CommitResult.Failed(e.message ?: e.javaClass.simpleName, e)
        } finally {
            tmp.delete()
        }
    }

    private fun applyOnCopyAndReplace(
        target: File,
        tmp: File,
        changeSets: List<ChangeSet>,
    ): CommitResult {
        // Counted on the copy itself, so a concurrent external write can't skew the row-count check.
        Files.copy(target.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
        val before =
            openReadOnly(tmp).use { db ->
                val mismatch = SchemaFingerprint.check(db) as? SchemaCheck.Mismatch
                if (mismatch != null) return CommitResult.Failed("unknown schema: ${mismatch.problems}")
                Table.entries.associateWith { db.getTable(it.tableName).rowCount }
            }

        val applied: ApplyResult = MdbEngine.apply(tmp, changeSets)
        val failureReason = if (!applied.ok) null else verify(tmp, before, changeSets, applied)
        return when {
            !applied.ok -> CommitResult.Conflicts(applied.conflicts)
            failureReason != null -> CommitResult.Failed("verification failed: $failureReason")
            else -> {
                fsync(tmp)
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
                fsyncDirectory(target.parentFile)
                CommitResult.Committed(applied.tempKeys)
            }
        }
    }

    private fun openReadOnly(file: File): Database = Jackcess.open(file, readOnly = true)

    /** Returns null when the copy is consistent, otherwise a description of the first problem. */
    private fun verify(
        file: File,
        before: Map<Table, Int>,
        changeSets: List<ChangeSet>,
        applied: ApplyResult,
    ): String? =
        openReadOnly(file).use { db ->
            val ops = changeSets.flatMap { it.ops }
            (SchemaFingerprint.check(db) as? SchemaCheck.Mismatch)?.let { "schema changed: ${it.problems}" }
                ?: verifyRowCounts(db, before, ops)
                ?: ops.mapTo(LinkedHashSet()) { it.table }.firstNotNullOfOrNull { indexWalkProblem(db, it) }
                ?: verifyOpsWritten(db, ops, applied)
        }

    private fun verifyRowCounts(
        db: Database,
        before: Map<Table, Int>,
        ops: List<Op>,
    ): String? =
        Table.entries.firstNotNullOfOrNull { table ->
            val expected =
                before.getValue(table) +
                    ops.count { it is Op.Insert && it.table == table } -
                    ops.count { it is Op.HardDelete && it.table == table }
            val actual = db.getTable(table.tableName).rowCount
            if (actual != expected) "${table.tableName}: expected $expected rows, found $actual" else null
        }

    private fun verifyOpsWritten(
        db: Database,
        ops: List<Op>,
        applied: ApplyResult,
    ): String? = ops.firstNotNullOfOrNull { op -> verifyOpWritten(db, op, applied) }

    private fun verifyOpWritten(
        db: Database,
        op: Op,
        applied: ApplyResult,
    ): String? {
        val id =
            when (op) {
                is Op.Insert -> applied.tempKeys[op.tempKey]
                is Op.Update -> op.row.resolve(applied)
                is Op.SetDeleted -> op.row.resolve(applied)
                is Op.HardDelete -> return null
            }
        return if (id == null) {
            "unresolved row in ${op.table.tableName}"
        } else {
            val row = findRowById(db.getTable(op.table.tableName), id)
            when {
                row == null -> "${op.table.tableName}#$id missing after apply"
                op is Op.SetDeleted && (row["del"] == true) != op.new ->
                    "${op.table.tableName}#$id: del flag not stored"
                else -> null
            }
        }
    }

    /** Every index must enumerate exactly the table's rows, otherwise Jet would see a damaged table. */
    private fun indexWalkProblem(
        db: Database,
        table: Table,
    ): String? {
        val t = db.getTable(table.tableName)
        for (index in t.indexes) {
            val walked = Jackcess.cursor(index).count()
            if (walked !=
                t.rowCount
            ) {
                return "${table.tableName}: index ${index.name} lists $walked of ${t.rowCount} rows"
            }
        }
        return null
    }

    private fun RowRef.resolve(applied: ApplyResult): Long? =
        when (this) {
            is RowRef.Existing -> id
            is RowRef.New -> applied.tempKeys[tempKey]
        }

    private fun fsync(file: File) = FileChannel.open(file.toPath(), StandardOpenOption.WRITE).use { it.force(true) }

    // Directories cannot be opened for fsync on Windows; the replace itself is still atomic there.
    private fun fsyncDirectory(dir: File) {
        try {
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: IOException) {
        } catch (_: UnsupportedOperationException) {
        }
    }
}
