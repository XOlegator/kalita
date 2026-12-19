// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.storage.mdb

import kalita.storage.api.Table
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime

/**
 * Creates a brand-new Jet 4 (`Data.mdb`) database compatible with both Kalita and X-Cash 2.1.1.54.
 *
 * Refuses to overwrite an existing file: callers allocate a safe directory via [NewDatabasePaths].
 * Writes into a temporary file alongside [targetFile], validates the generated schema, and moves
 * it atomically into place.
 */
object NewDatabaseGenerator {
    private const val DEFAULT_AUDIT_USER_ID = 1
    private const val INCOME_ORD = 1L
    private const val EXPENSE_ORD = 2L
    private const val TRANSFER_ORD = 3L

    /**
     * Generates a new `Data.mdb` at [targetFile] using [template] and starter data localized for
     * [languageCode] (falling back to English for unsupported languages).
     */
    fun create(
        targetFile: File,
        template: NewDatabaseTemplate,
        languageCode: String,
        now: LocalDateTime = LocalDateTime.now(),
    ): File {
        require(!targetFile.exists()) { "Refusing to overwrite existing database: ${targetFile.absolutePath}" }
        val parent = targetFile.absoluteFile.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
            throw IOException("Failed to create directory: ${parent.absolutePath}")
        }
        val tmp = File(parent, "${targetFile.name}.kalita-new-${System.nanoTime()}.tmp")
        val stamp = now.withNano(0)
        val pack = StarterTemplates.forLanguage(languageCode)
        return try {
            createXCashSchemaFixture(tmp, primaryKeyFlag = true)
            populateDatabase(tmp, template, pack, stamp)
            ensureXCashExtraTables(tmp)
            verifyGenerated(tmp)
            moveIntoPlace(tmp, targetFile)
            targetFile
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun populateDatabase(
        file: File,
        template: NewDatabaseTemplate,
        pack: StarterTemplatePack,
        stamp: LocalDateTime,
    ) {
        Jackcess.open(file, autoSync = false).use { db ->
            val rootIds = insertBudgetTree(db, template, pack, stamp)
            insertOperationTypes(db, pack, rootIds, stamp)
            insertCurrencies(db, template, pack, stamp)
            if (template == NewDatabaseTemplate.RECOMMENDED) {
                val accounts = db.getTable(Table.Accounts.tableName)
                for (name in pack.accounts) {
                    accounts.addRow(
                        Jackcess.AUTO_NUMBER,
                        DEFAULT_AUDIT_USER_ID,
                        DEFAULT_AUDIT_USER_ID,
                        stamp,
                        stamp,
                        false,
                        name,
                    )
                }
            }
            db.flush()
        }
    }

    private fun insertBudgetTree(
        db: Database,
        template: NewDatabaseTemplate,
        pack: StarterTemplatePack,
        stamp: LocalDateTime,
    ): Map<Long, Long> {
        val items = db.getTable(Table.BudgetItems.tableName)
        val incomeName = pack.typeNames[1L] ?: "Income"
        val expenseName = pack.typeNames[-1L] ?: "Expense"
        val transferName = pack.typeNames[0L] ?: "Transfer"

        val incomeRootId = addBudgetRow(items, null, incomeName, INCOME_ORD, stamp)
        val expenseRootId = addBudgetRow(items, null, expenseName, EXPENSE_ORD, stamp)
        val transferRootId = addBudgetRow(items, null, transferName, TRANSFER_ORD, stamp)
        val roots = mapOf(1L to incomeRootId, -1L to expenseRootId, 0L to transferRootId)

        if (template == NewDatabaseTemplate.RECOMMENDED) {
            insertStarterItems(items, pack.budgetItems, roots, stamp)
        }
        return roots
    }

    private fun insertStarterItems(
        items: JetTable,
        starterItems: List<StarterBudgetItem>,
        roots: Map<Long, Long>,
        stamp: LocalDateTime,
    ) {
        val parentIds = HashMap<Pair<Long, String>, Long>()
        val childOrder = HashMap<Long, Long>()
        for (entry in starterItems) {
            val branchRoot = roots[entry.branchSign] ?: continue
            val parentId =
                if (entry.parentName == null) {
                    branchRoot
                } else {
                    parentIds[entry.branchSign to entry.parentName] ?: branchRoot
                }
            val nextOrd = (childOrder[parentId] ?: 0L) + 1L
            childOrder[parentId] = nextOrd
            val insertedId = addBudgetRow(items, parentId, entry.name, nextOrd, stamp)
            if (entry.parentName == null) {
                parentIds[entry.branchSign to entry.name] = insertedId
            }
        }
    }

    private fun addBudgetRow(
        items: JetTable,
        parentId: Long?,
        name: String,
        ord: Long,
        stamp: LocalDateTime,
    ): Long {
        val row =
            items.addRow(
                Jackcess.AUTO_NUMBER,
                DEFAULT_AUDIT_USER_ID,
                DEFAULT_AUDIT_USER_ID,
                stamp,
                stamp,
                false,
                parentId?.toInt(),
                name,
                ord.toInt(),
            )
        return (row[0] as Number).toLong()
    }

    private fun insertOperationTypes(
        db: Database,
        pack: StarterTemplatePack,
        rootIds: Map<Long, Long>,
        stamp: LocalDateTime,
    ) {
        val types = db.getTable(Table.OperationTypes.tableName)
        val specs =
            listOf(
                Triple(1L, pack.typeNames[1L] ?: "Income", rootIds.getValue(1L)),
                Triple(-1L, pack.typeNames[-1L] ?: "Expense", rootIds.getValue(-1L)),
                Triple(0L, pack.typeNames[0L] ?: "Transfer", rootIds.getValue(0L)),
            )
        for ((sign, name, rootId) in specs) {
            types.addRow(
                Jackcess.AUTO_NUMBER,
                DEFAULT_AUDIT_USER_ID,
                DEFAULT_AUDIT_USER_ID,
                stamp,
                stamp,
                false,
                name,
                rootId.toInt(),
                sign.toInt(),
            )
        }
    }

    private fun insertCurrencies(
        db: Database,
        template: NewDatabaseTemplate,
        pack: StarterTemplatePack,
        stamp: LocalDateTime,
    ) {
        val currencies = db.getTable(Table.Currencies.tableName)
        val selected =
            when (template) {
                NewDatabaseTemplate.CLEAN -> pack.currencies.filter { it.isBase }.take(1)
                NewDatabaseTemplate.RECOMMENDED -> pack.currencies
            }
        for (currency in selected) {
            currencies.addRow(
                Jackcess.AUTO_NUMBER,
                DEFAULT_AUDIT_USER_ID,
                DEFAULT_AUDIT_USER_ID,
                stamp,
                stamp,
                false,
                currency.name,
                currency.code,
            )
        }
    }

    private fun ensureXCashExtraTables(file: File) {
        when (val upgraded = XCashCompat.upgrade(file)) {
            is UpgradeResult.Upgraded -> upgraded.backup.delete()
            is UpgradeResult.NothingToDo -> Unit
            is UpgradeResult.Failed -> throw IOException("X-Cash compatibility setup failed: ${upgraded.reason}")
        }
    }

    private fun verifyGenerated(file: File) {
        Jackcess.open(file, readOnly = true).use { db ->
            val schema = SchemaFingerprint.check(db)
            if (schema is SchemaCheck.Mismatch) {
                throw IOException("Generated database schema mismatch: ${schema.problems}")
            }
        }
        val compat = XCashCompat.check(file)
        if (compat is XCashCompatReport.Incompatible) {
            throw IOException("Generated database is missing X-Cash tables: ${compat.missing}")
        }
    }

    private fun moveIntoPlace(
        tmp: File,
        targetFile: File,
    ) {
        try {
            Files.move(tmp.toPath(), targetFile.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: IOException) {
            Files.move(tmp.toPath(), targetFile.toPath())
        }
    }
}
