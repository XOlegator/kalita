// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.storage.mdb

import kalita.storage.api.Table
import java.io.File
import java.math.BigDecimal
import java.time.LocalDateTime

private const val AMOUNT_PER_OPERATION = 10L

/** Root ids of `createOperationFormFixture`'s three budget branches (insertion order). */
private const val INCOME_ROOT_ID = 1L
private const val EXPENSE_ROOT_ID = 2L
private const val TRANSFER_ROOT_ID = 3L

/**
 * Empty database with the exact MVP table layout of dev_plan.md appendix A (generated from
 * [XCASH_SCHEMA], no vendor data). Used by tests and as the base for stage 1 fixtures.
 */
fun createXCashSchemaFixture(
    file: File,
    primaryKeyFlag: Boolean = true,
): File {
    Jackcess.create(file).use { db ->
        for (spec in XCASH_SCHEMA) {
            val builder = TableBuilder(spec.table.tableName)
            for ((name, type) in spec.columns) {
                val column = ColumnBuilder(name, type)
                if (name == "id") Jackcess.autoNumber(column)
                builder.addColumn(column)
            }
            if (primaryKeyFlag) {
                builder.addIndex(
                    Jackcess.primaryKey(Jackcess.indexOn(IndexBuilder(Jackcess.PRIMARY_KEY_NAME), true, "id")),
                )
            } else {
                // Real X-Cash files: a unique index on id, but without the primary-key flag.
                builder.addIndex(Jackcess.unique(Jackcess.indexOn(IndexBuilder("idxId"), true, "id")))
            }
            for ((column, ascending) in spec.secondaryIndexes) {
                builder.addIndex(Jackcess.indexOn(IndexBuilder("idx$column"), ascending, column))
            }
            builder.toTable(db)
        }
    }
    return file
}

/**
 * Full-schema database with demo data: accounts, operation types, budget items, and operations.
 * Used by the `--self-test` smoke check and integration tests that need a populated DB.
 */
fun createDemoFixture(
    file: File,
    operationCount: Int = 12,
    softDeleteEvery: Int = 4,
): File {
    createXCashSchemaFixture(file)
    Jackcess.open(file).use { db ->
        val accounts = db.getTable("Account")
        for (name in listOf("Кошелёк", "Карта", "Вклад", "Заначка", "Копилка")) {
            accounts.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, name)
        }
        val types = db.getTable("TypeOper")
        for ((i, name) in listOf("Зарплата", "Продукты", "Транспорт").withIndex()) {
            types.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, name, null, (if (i == 0) 1L else -1L))
        }
        val ops = db.getTable("DvizhenieDeneg")
        val now = LocalDateTime.now()
        for (i in 1..operationCount) {
            ops.addRow(
                Jackcess.AUTO_NUMBER,
                null,
                null,
                null,
                null,
                i % softDeleteEvery == 0,
                now.minusDays(i.toLong()),
                BigDecimal.valueOf(i * AMOUNT_PER_OPERATION),
                null,
                null,
                null,
                "fixture operation $i",
                null,
                null,
                null,
            )
        }
    }
    return file
}

/**
 * Dictionary shaped for the operation form's own UI tests (dev_plan.md §15-UX): the three budget
 * roots «Приход»/«Расход»/«Перемещение» with children under the first two, and the three operation
 * types bound to those roots via `TypeOper.GroupBudget_ID` — income (PlusMinus +1), expense (−1),
 * transfer (0) — plus two accounts and one currency, no operations. Autonumber ids follow the
 * insertion order: budget roots 1–3, then «Зарплата»/«Подарки» (income), «Продукты»/«Машина»
 * (expense); types 1–3.
 */
fun createOperationFormFixture(file: File): File {
    createXCashSchemaFixture(file)
    Jackcess.open(file).use { db ->
        val items = db.getTable(Table.BudgetItems.tableName)
        items.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, null, "Приход", INCOME_ROOT_ID)
        items.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, null, "Расход", EXPENSE_ROOT_ID)
        items.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, null, "Перемещение", TRANSFER_ROOT_ID)
        items.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, INCOME_ROOT_ID, "Зарплата", 1L)
        items.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, INCOME_ROOT_ID, "Подарки", 2L)
        items.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, EXPENSE_ROOT_ID, "Продукты", 1L)
        items.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, EXPENSE_ROOT_ID, "Машина", 2L)
        val types = db.getTable(Table.OperationTypes.tableName)
        types.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, "Приход", INCOME_ROOT_ID, 1L)
        types.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, "Расход", EXPENSE_ROOT_ID, -1L)
        types.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, "Перемещение", TRANSFER_ROOT_ID, 0L)
        val currencies = db.getTable(Table.Currencies.tableName)
        currencies.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, "Рубль", null)
        val accounts = db.getTable(Table.Accounts.tableName)
        accounts.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, "Кошелёк")
        accounts.addRow(Jackcess.AUTO_NUMBER, null, null, null, null, false, "Карта")
    }
    return file
}
