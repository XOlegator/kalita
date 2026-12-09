// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import kalita.storage.api.ChangeSet
import kalita.storage.api.Op
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.mdb.AtomicCommit
import kalita.storage.mdb.CommitResult
import kalita.storage.mdb.createXCashSchemaFixture
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

internal class CliRunResult(
    val code: Int,
    val out: String,
    val err: String,
)

internal fun runCli(vararg args: String): CliRunResult {
    val o = ByteArrayOutputStream()
    val e = ByteArrayOutputStream()
    val code = run(args.toList(), PrintStream(o), PrintStream(e))
    return CliRunResult(code, o.toString(), e.toString())
}

/** A schema-only fixture plus a Card account, RUB and EUR, Кафе under Еда, and Доход/Расход types. */
internal fun createCliFixture(dir: Path): String {
    val file = dir.resolve("a.mdb").toFile()
    createXCashSchemaFixture(file)
    val ops =
        listOf(
            Op.Insert(Table.Accounts, TempKey("card"), mapOf("Name" to "Карта", "del" to false)),
            Op.Insert(Table.Accounts, TempKey("cash"), mapOf("Name" to "Кошелёк", "del" to false)),
            Op.Insert(Table.Currencies, TempKey("rub"), mapOf("Name" to "RUB", "del" to false)),
            Op.Insert(Table.Currencies, TempKey("eur"), mapOf("Name" to "EUR", "del" to false)),
            Op.Insert(Table.BudgetItems, TempKey("food"), mapOf("Name" to "Еда", "del" to false)),
            Op.Insert(
                Table.BudgetItems,
                TempKey("cafe"),
                mapOf(
                    "Name" to "Кафе",
                    "Parent_ID" to TempKey("food"),
                    "del" to false,
                ),
            ),
            Op.Insert(
                Table.OperationTypes,
                TempKey("expense"),
                mapOf(
                    "Name" to "Расход",
                    "PlusMinus" to -1L,
                    "del" to false,
                ),
            ),
            Op.Insert(
                Table.OperationTypes,
                TempKey("income"),
                mapOf(
                    "Name" to "Доход",
                    "PlusMinus" to 1L,
                    "del" to false,
                ),
            ),
        )
    val result =
        AtomicCommit.commit(
            file,
            listOf(ChangeSet(UUID.randomUUID(), "fixture", null, Instant.EPOCH, "fixture", ops)),
        )
    check(result is CommitResult.Committed) { "fixture setup failed: $result" }
    return file.path
}
