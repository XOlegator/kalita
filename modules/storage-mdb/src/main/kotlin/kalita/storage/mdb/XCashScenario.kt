// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.storage.mdb

import java.io.File
import java.time.LocalDateTime
import kotlin.random.Random

private const val GROUP_BUDGET_TABLE = "GroupBudget"
private const val ACCOUNT_TABLE = "Account"
private const val COURSE_TABLE = "Course"
private const val EDITED_COMMENT_PREFIX = "Изменено "
private const val NULLED_SUMMA = 12345.67
private const val EDITOR_USER_ID = 3
private const val CREATOR_USER_ID = 3
private const val BASE_YEAR = 2026
private const val SCENARIO_MONTH = 10
private const val SCENARIO_DAY = 10
private const val SCENARIO_HOUR = 12
private const val DEFAULT_SEED = 42L

private const val BUDGET_GROUP_COUNT = 5
private const val BUDGET_ORD_BASE = 200
private const val INITIAL_GROUP_PARENT = 2
private const val OPERATION_COUNT = 600
private const val COURSE_COUNT = 400
private const val COURSE_DELETE_LIMIT = 30
private const val COURSE_DELETE_MODULO = 13

private const val COMMENT_KIND_BOUND = 10
private const val SHORT_COMMENT_MAX_KIND = 4
private const val LONG_COMMENT_MIN_KIND = 5
private const val LONG_COMMENT_MAX_KIND = 7
private const val VERY_LONG_COMMENT_KIND = 8
private const val LONG_COMMENT_BASE_REPEAT = 10
private const val LONG_COMMENT_EXTRA_REPEAT = 20
private const val VERY_LONG_COMMENT_REPEAT = 400

private const val OP_YEAR_BASE = 2024
private const val OP_YEAR_SPAN = 3
private const val MONTHS_IN_YEAR = 12
private const val DAYS_IN_MONTH = 28
private const val MAX_AMOUNT_CENTS = 10_000_000
private const val CENTS_PER_UNIT = 100.0
private const val CURRENCY_MODULO = 5
private const val PRIMARY_CURRENCY_ID = 10
private const val SECONDARY_CURRENCY_ID = 12
private const val THIRD_CURRENCY_ID = 11
private const val FOURTH_CURRENCY_ID = 17
private const val ACCOUNT_POOL_SIZE = 6
private const val COUNTERPARTY_OFFSET = 4
private const val COUNTERPARTY_POOL = 4
private const val EDIT_MODULO = 7
private const val DELETE_MODULO = 11
private const val NULLIFY_MODULO = 13
private const val EDIT_REPEAT_BASE = 50
private const val EDIT_REPEAT_MODULO = 30
private const val COURSE_DAYS_DIVISOR = 3
private const val COURSE_BASE_RATE = 80
private const val COURSE_RATE_SPREAD = 20
private const val TRANSFER_TYPE_ID = 8
private const val TRANSFER_BUDGET_ID = 72

fun runXCashWriteScenario(
    file: File,
    seed: Long = DEFAULT_SEED,
): ScenarioResult {
    val rnd = Random(seed)
    val now = LocalDateTime.of(BASE_YEAR, SCENARIO_MONTH, SCENARIO_DAY, SCENARIO_HOUR, 0)

    return Jackcess.create(file).use { db ->
        val dvizhenieDeneg = createOperationsTable(db)
        val groupBudget = createGroupBudgetTable(db)
        val account = createAccountTable(db)
        val course = createCourseTable(db)

        populateDictionariesAndOperations(groupBudget, account, dvizhenieDeneg, rnd, now)
        val counts = mutateOperations(dvizhenieDeneg, now)
        populateAndTrimCourses(course, rnd, now)

        ScenarioResult(
            operations = dvizhenieDeneg.rowCount,
            groupBudget = groupBudget.rowCount,
            accounts = account.rowCount,
            courses = course.rowCount,
            editedOperations = counts.edited,
            softDeletedOperations = counts.softDeleted,
            nulledOperations = counts.nulled,
        )
    }
}

private fun createOperationsTable(db: Database): JetTable =
    TableBuilder(OPERATIONS_TABLE)
        .addColumn(Jackcess.autoNumber(ColumnBuilder("id", DataType.LONG)))
        .addColumn(ColumnBuilder("Editor", DataType.LONG))
        .addColumn(ColumnBuilder("Creator", DataType.LONG))
        .addColumn(ColumnBuilder("DateCreate", DataType.SHORT_DATE_TIME))
        .addColumn(ColumnBuilder("DateEdit", DataType.SHORT_DATE_TIME))
        .addColumn(ColumnBuilder(DELETED_COLUMN, DataType.BOOLEAN))
        .addColumn(ColumnBuilder("Date", DataType.SHORT_DATE_TIME))
        .addColumn(ColumnBuilder("Summa", DataType.DOUBLE))
        .addColumn(ColumnBuilder("Currency_ID", DataType.LONG))
        .addColumn(ColumnBuilder("TypeOper_ID", DataType.LONG))
        .addColumn(ColumnBuilder("GroupBudget_ID", DataType.LONG))
        .addColumn(ColumnBuilder("AccountFrom", DataType.LONG))
        .addColumn(ColumnBuilder("AccountTo", DataType.LONG))
        .addColumn(ColumnBuilder("People_ID", DataType.LONG))
        // MEMO (Jet "Long Text"), not TEXT (255-char limit) — scenario 8.2 deliberately writes
        // comments over 4 KB to exercise multi-page LVAL, the finding that mattered most there.
        .addColumn(ColumnBuilder("Comment", DataType.MEMO))
        .toTable(db)

private fun createGroupBudgetTable(db: Database): JetTable =
    TableBuilder(GROUP_BUDGET_TABLE)
        .addColumn(Jackcess.autoNumber(ColumnBuilder("id", DataType.LONG)))
        .addColumn(ColumnBuilder("Editor", DataType.LONG))
        .addColumn(ColumnBuilder("Creator", DataType.LONG))
        .addColumn(ColumnBuilder("DateCreate", DataType.SHORT_DATE_TIME))
        .addColumn(ColumnBuilder("DateEdit", DataType.SHORT_DATE_TIME))
        .addColumn(ColumnBuilder(DELETED_COLUMN, DataType.BOOLEAN))
        .addColumn(ColumnBuilder("Parent_ID", DataType.LONG))
        .addColumn(ColumnBuilder("Name", DataType.TEXT))
        .addColumn(ColumnBuilder("Ord", DataType.LONG))
        .toTable(db)

private fun createAccountTable(db: Database): JetTable =
    TableBuilder(ACCOUNT_TABLE)
        .addColumn(Jackcess.autoNumber(ColumnBuilder("id", DataType.LONG)))
        .addColumn(ColumnBuilder("Editor", DataType.LONG))
        .addColumn(ColumnBuilder("Creator", DataType.LONG))
        .addColumn(ColumnBuilder("DateCreate", DataType.SHORT_DATE_TIME))
        .addColumn(ColumnBuilder("DateEdit", DataType.SHORT_DATE_TIME))
        .addColumn(ColumnBuilder(DELETED_COLUMN, DataType.BOOLEAN))
        .addColumn(ColumnBuilder("Name", DataType.TEXT))
        .toTable(db)

private fun createCourseTable(db: Database): JetTable =
    TableBuilder(COURSE_TABLE)
        .addColumn(Jackcess.autoNumber(ColumnBuilder("id", DataType.LONG)))
        .addColumn(ColumnBuilder("Editor", DataType.LONG))
        .addColumn(ColumnBuilder("Creator", DataType.LONG))
        .addColumn(ColumnBuilder("DateCreate", DataType.SHORT_DATE_TIME))
        .addColumn(ColumnBuilder("DateEdit", DataType.SHORT_DATE_TIME))
        .addColumn(ColumnBuilder(DELETED_COLUMN, DataType.BOOLEAN))
        .addColumn(ColumnBuilder("Currency_ID", DataType.LONG))
        .addColumn(ColumnBuilder("Date", DataType.SHORT_DATE_TIME))
        .addColumn(ColumnBuilder("Course", DataType.DOUBLE))
        // Two secondary indexes, one DESC (dev_plan.md §8.2) — exercises Jet's own index
        // maintenance/traversal on both orderings, not just the autonumber primary key.
        .addIndex(Jackcess.indexOn(IndexBuilder("idxDate"), true, "Date"))
        .addIndex(Jackcess.indexOn(IndexBuilder("idxDateDesc"), false, "Date"))
        .toTable(db)

private fun populateDictionariesAndOperations(
    groupBudget: JetTable,
    account: JetTable,
    dvizhenieDeneg: JetTable,
    rnd: Random,
    now: LocalDateTime,
) {
    repeat(BUDGET_GROUP_COUNT) { i ->
        groupBudget.addRow(
            Jackcess.AUTO_NUMBER,
            EDITOR_USER_ID,
            CREATOR_USER_ID,
            now,
            now,
            false,
            INITIAL_GROUP_PARENT,
            "Тест статья $i ёЁ",
            BUDGET_ORD_BASE + i,
        )
    }

    account.addRow(Jackcess.AUTO_NUMBER, EDITOR_USER_ID, CREATOR_USER_ID, now, now, false, "Карта Тинькофф")

    val types = listOf(2 to 2, 1 to 1, TRANSFER_TYPE_ID to TRANSFER_BUDGET_ID)
    repeat(OPERATION_COUNT) { i ->
        val (typeOperId, groupBudgetId) = types[rnd.nextInt(types.size)]
        dvizhenieDeneg.addRow(
            Jackcess.AUTO_NUMBER,
            EDITOR_USER_ID,
            CREATOR_USER_ID,
            now,
            now,
            false,
            LocalDateTime.of(
                OP_YEAR_BASE + rnd.nextInt(OP_YEAR_SPAN),
                1 + rnd.nextInt(MONTHS_IN_YEAR),
                1 + rnd.nextInt(DAYS_IN_MONTH),
                0,
                0,
            ),
            rnd.nextInt(MAX_AMOUNT_CENTS) / CENTS_PER_UNIT,
            if (rnd.nextInt(CURRENCY_MODULO) == 0) PRIMARY_CURRENCY_ID else SECONDARY_CURRENCY_ID,
            typeOperId,
            groupBudgetId,
            if (typeOperId != 1) 1 + rnd.nextInt(ACCOUNT_POOL_SIZE) else null,
            if (typeOperId != 2) 1 + rnd.nextInt(ACCOUNT_POOL_SIZE) else null,
            if (rnd.nextBoolean()) COUNTERPARTY_OFFSET + rnd.nextInt(COUNTERPARTY_POOL) else null,
            scenarioComment(i, rnd),
        )
    }
}

private fun scenarioComment(
    i: Int,
    rnd: Random,
): String =
    when (val kind = rnd.nextInt(COMMENT_KIND_BOUND)) {
        in 0..SHORT_COMMENT_MAX_KIND -> "Покупка №$i"
        in LONG_COMMENT_MIN_KIND..LONG_COMMENT_MAX_KIND ->
            "Длинный комментарий ".repeat(LONG_COMMENT_BASE_REPEAT + rnd.nextInt(LONG_COMMENT_EXTRA_REPEAT)) + i
        VERY_LONG_COMMENT_KIND -> "Очень длинный ".repeat(VERY_LONG_COMMENT_REPEAT) + i
        else -> "Комментарий $kind №$i"
    }

private data class MutationCounts(
    val edited: Int,
    val softDeleted: Int,
    val nulled: Int,
)

private fun mutateOperations(
    dvizhenieDeneg: JetTable,
    now: LocalDateTime,
): MutationCounts {
    var edited = 0
    var softDeleted = 0
    var nulled = 0
    Jackcess.cursor(dvizhenieDeneg).forEachIndexed { n, row ->
        when {
            n % EDIT_MODULO == 0 -> {
                row["Comment"] = EDITED_COMMENT_PREFIX.repeat(EDIT_REPEAT_BASE + n % EDIT_REPEAT_MODULO) + row["id"]
                row["DateEdit"] = now.plusMinutes(1)
                dvizhenieDeneg.updateRow(row)
                edited++
            }
            n % DELETE_MODULO == 0 -> {
                row[DELETED_COLUMN] = true
                dvizhenieDeneg.updateRow(row)
                softDeleted++
            }
            n % NULLIFY_MODULO == 0 -> {
                row["Summa"] = NULLED_SUMMA
                row["Comment"] = null
                dvizhenieDeneg.updateRow(row)
                nulled++
            }
        }
    }
    return MutationCounts(edited, softDeleted, nulled)
}

private fun populateAndTrimCourses(
    course: JetTable,
    rnd: Random,
    now: LocalDateTime,
) {
    val currencyIds = listOf(PRIMARY_CURRENCY_ID, THIRD_CURRENCY_ID, FOURTH_CURRENCY_ID)
    repeat(COURSE_COUNT) { i ->
        course.addRow(
            Jackcess.AUTO_NUMBER,
            EDITOR_USER_ID,
            CREATOR_USER_ID,
            now,
            now,
            false,
            currencyIds[i % currencyIds.size],
            LocalDateTime.of(BASE_YEAR, 1, 1, 0, 0).plusDays((i / COURSE_DAYS_DIVISOR).toLong()),
            COURSE_BASE_RATE + rnd.nextDouble() * COURSE_RATE_SPREAD,
        )
    }

    var deleted = 0
    val courseCursor = Jackcess.cursor(course)
    for (row in courseCursor) {
        if (deleted >= COURSE_DELETE_LIMIT) break
        if ((row["id"] as Int) % COURSE_DELETE_MODULO == 0) {
            courseCursor.deleteCurrentRow()
            deleted++
        }
    }
    check(deleted == COURSE_DELETE_LIMIT) {
        "expected to hard-delete exactly $COURSE_DELETE_LIMIT course rows, deleted $deleted"
    }
}
