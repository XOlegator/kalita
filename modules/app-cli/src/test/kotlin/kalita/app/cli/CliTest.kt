// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kalita.storage.api.ChangeSet
import kalita.storage.api.Op
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.mdb.AtomicCommit
import kalita.storage.mdb.CommitResult
import kalita.storage.mdb.createXCashSchemaFixture
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

/** Drives the `kalita` CLI the same way `modules:cli`'s `CliTest` drives `devcli`: through `run`,
 * capturing stdout/stderr, never `exitProcess`. Calibrated to that test's thoroughness, not more. */
class CliTest {
    private class Result(val code: Int, val out: String, val err: String)

    private fun cli(vararg args: String): Result {
        val o = ByteArrayOutputStream()
        val e = ByteArrayOutputStream()
        val code = run(args.toList(), PrintStream(o), PrintStream(e))
        return Result(code, o.toString(), e.toString())
    }

    /** A schema-only fixture plus a Card account, RUB and EUR, Кафе under Еда, and Доход/Расход types. */
    private fun fixture(dir: Path): String {
        val file = dir.resolve("a.mdb").toFile()
        createXCashSchemaFixture(file)
        val ops = listOf(
            Op.Insert(Table.Accounts, TempKey("card"), mapOf("Name" to "Карта", "del" to false)),
            Op.Insert(Table.Currencies, TempKey("rub"), mapOf("Name" to "RUB", "del" to false)),
            Op.Insert(Table.Currencies, TempKey("eur"), mapOf("Name" to "EUR", "del" to false)),
            Op.Insert(Table.BudgetItems, TempKey("food"), mapOf("Name" to "Еда", "del" to false)),
            Op.Insert(Table.BudgetItems, TempKey("cafe"), mapOf("Name" to "Кафе", "Parent_ID" to TempKey("food"), "del" to false)),
            Op.Insert(Table.OperationTypes, TempKey("expense"), mapOf("Name" to "Расход", "PlusMinus" to -1L, "del" to false)),
            Op.Insert(Table.OperationTypes, TempKey("income"), mapOf("Name" to "Доход", "PlusMinus" to 1L, "del" to false)),
        )
        val result = AtomicCommit.commit(file, listOf(ChangeSet(UUID.randomUUID(), "fixture", null, Instant.EPOCH, "fixture", ops)))
        check(result is CommitResult.Committed) { "fixture setup failed: $result" }
        return file.path
    }

    @Test
    fun `context --json reports today and dictionaries`(@TempDir dir: Path) {
        val db = fixture(dir)
        val r = cli("context", "--json", "--db", db)
        r.code shouldBe 0
        r.out shouldContain "\"today\""
        r.out shouldContain "Карта"
    }

    @Test
    fun `op add --dry-run previews without writing`(@TempDir dir: Path) {
        val db = fixture(dir)
        val r = cli(
            "op", "add", "--db", db, "--type", "expense", "--amount", "350", "--category", "Кафе",
            "--account", "Карта", "--date", "2026-01-05", "--dry-run", "--mode", "write",
            "--request-id", UUID.randomUUID().toString(), "--json",
        )
        r.code shouldBe 0
        r.out shouldContain "\"dryRun\": true"
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 0"
    }

    @Test
    fun `op add accepts explicit currency and rejects unknown currency`(@TempDir dir: Path) {
        val db = fixture(dir)
        fun add(currency: String, mode: String, vararg extra: String) = cli(
            "op", "add", "--db", db, "--type", "income", "--amount", "100", "--category", "Еда",
            "--account", "Карта", "--currency", currency, "--date", "2026-01-05", "--mode", mode,
            "--request-id", UUID.randomUUID().toString(), "--json", *extra,
        )
        add("unknown currency", "write").code shouldBe 1
        add("EUR", "write", "--dry-run").code shouldBe 0
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 0"
        add("EUR", "write").code shouldBe 0
        cli("op", "list", "--db", db, "--currency", "EUR", "--json").out shouldContain "\"totalCount\": 1"
    }

    @Test
    fun `batch add accepts currency per operation`(@TempDir dir: Path) {
        val db = fixture(dir)
        val batch = dir.resolve("batch.json").toFile()
        batch.writeText("""[{"type":"income","amount":"100","category":"Еда","account":"Карта","currency":"EUR","date":"2026-01-05"}]""")
        cli("op", "add", "--db", db, "--batch", batch.path, "--currency", "RUB", "--request-id", UUID.randomUUID().toString()).code shouldBe 2
        val result = cli("op", "add", "--db", db, "--batch", batch.path, "--mode", "write", "--request-id", UUID.randomUUID().toString(), "--json")
        result.code shouldBe 0
        cli("op", "list", "--db", db, "--currency", "EUR", "--json").out shouldContain "\"totalCount\": 1"
    }

    @Test
    fun `op add in draft mode shows in inbox, then approve commits it`(@TempDir dir: Path) {
        val db = fixture(dir)
        val add = cli(
            "op", "add", "--db", db, "--type", "expense", "--amount", "350", "--category", "Кафе",
            "--account", "Карта", "--currency", "EUR", "--date", "2026-01-05", "--mode", "draft",
            "--request-id", UUID.randomUUID().toString(), "--json",
        )
        add.code shouldBe 0

        val listed = cli("inbox", "list", "--db", db, "--json")
        listed.code shouldBe 0
        listed.out shouldContain "\"id\""
        val inboxId = Regex("\"id\": \"([-0-9a-f]+)\"").find(listed.out)!!.groupValues[1]

        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 0"

        val approved = cli("inbox", "approve", inboxId, "--db", db, "--json")
        approved.code shouldBe 0

        cli("inbox", "list", "--db", db, "--json").out shouldContain "\"entries\": []"
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 1"
        cli("op", "list", "--db", db, "--currency", "EUR", "--json").out shouldContain "\"totalCount\": 1"
    }

    @Test
    fun `op add in write mode commits directly`(@TempDir dir: Path) {
        val db = fixture(dir)
        val r = cli(
            "op", "add", "--db", db, "--type", "income", "--amount", "1000", "--category", "Еда",
            "--account", "Карта", "--date", "2026-01-05", "--mode", "write",
            "--request-id", UUID.randomUUID().toString(), "--json",
        )
        r.code shouldBe 0
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 1"
        cli("balance", "--db", db, "--json").out shouldContain "1000.0000"
    }

    @Test
    fun `summary groups income and expense by budget item over an explicit range`(@TempDir dir: Path) {
        val db = fixture(dir)
        cli(
            "op", "add", "--db", db, "--type", "income", "--amount", "1000", "--category", "Еда",
            "--account", "Карта", "--date", "2026-01-05", "--mode", "write",
            "--request-id", UUID.randomUUID().toString(), "--json",
        ).code shouldBe 0
        cli(
            "op", "add", "--db", db, "--type", "expense", "--amount", "350", "--category", "Кафе",
            "--account", "Карта", "--date", "2026-01-06", "--mode", "write",
            "--request-id", UUID.randomUUID().toString(), "--json",
        ).code shouldBe 0

        val r = cli("summary", "--db", db, "--from", "2026-01-01", "--to", "2026-01-31", "--json")
        r.code shouldBe 0
        r.out shouldContain "\"budgetItem\": \"Еда\""
        r.out shouldContain "\"budgetItem\": \"Кафе\""
        r.out shouldContain "\"income\": \"1000.0000\""
        r.out shouldContain "\"expense\": \"-350.0000\""

        // Outside the range, there is nothing to summarize.
        cli("summary", "--db", db, "--from", "2026-02-01", "--to", "2026-02-28", "--json").out shouldContain "\"byBudgetItem\": []"
    }

    @Test
    fun `op update changes an existing operation, op delete and op restore toggle it`(@TempDir dir: Path) {
        val db = fixture(dir)
        cli(
            "op", "add", "--db", db, "--type", "expense", "--amount", "350", "--category", "Кафе",
            "--account", "Карта", "--date", "2026-01-05", "--mode", "write",
            "--request-id", UUID.randomUUID().toString(), "--json",
        ).code shouldBe 0
        val listed = cli("op", "list", "--db", db, "--json")
        val id = Regex("\"id\": (\\d+)").find(listed.out)!!.groupValues[1]

        val updated = cli(
            "op", "update", id, "--db", db, "--type", "expense", "--amount", "500", "--category", "Кафе",
            "--account", "Карта", "--currency", "EUR", "--date", "2026-01-05", "--comment", "changed",
            "--request-id", UUID.randomUUID().toString(), "--json",
        )
        updated.code shouldBe 0
        cli("op", "list", "--db", db, "--json").out shouldContain "changed"
        cli("op", "list", "--db", db, "--currency", "EUR", "--json").out shouldContain "\"totalCount\": 1"

        val deleted = cli("op", "delete", id, "--db", db, "--request-id", UUID.randomUUID().toString(), "--json")
        deleted.code shouldBe 0
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 0"

        val restored = cli("op", "restore", id, "--db", db, "--request-id", UUID.randomUUID().toString(), "--json")
        restored.code shouldBe 0
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 1"
    }

    @Test
    fun `undo reverses an op add by changeSetId, scoped to the device that made it`(@TempDir dir: Path) {
        val db = fixture(dir)
        val added = cli(
            "op", "add", "--db", db, "--type", "expense", "--amount", "350", "--category", "Кафе",
            "--account", "Карта", "--date", "2026-01-05", "--mode", "write",
            "--request-id", UUID.randomUUID().toString(), "--json",
        )
        added.code shouldBe 0
        val changeSetId = Regex("\"changeSetId\": \"([-0-9a-f]+)\"").find(added.out)!!.groupValues[1]
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 1"

        val undone = cli("undo", changeSetId, "--db", db, "--request-id", UUID.randomUUID().toString(), "--json")
        undone.code shouldBe 0
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 0"
    }

    @Test
    fun `undo with an unknown changeSetId exits non-zero`(@TempDir dir: Path) {
        val db = fixture(dir)
        val r = cli("undo", UUID.randomUUID().toString(), "--db", db, "--request-id", UUID.randomUUID().toString(), "--json")
        r.code shouldBe 1
    }

    @Test
    fun `dict add creates a new account`(@TempDir dir: Path) {
        val db = fixture(dir)
        val r = cli(
            "dict", "add", "--db", db, "--kind", "account", "--name", "Вклад",
            "--request-id", UUID.randomUUID().toString(), "--json",
        )
        r.code shouldBe 0
        r.out shouldContain "\"kind\": \"Account\""
    }

    @Test
    fun `agent add creates a connection, agent list shows it, agent remove drops it`(@TempDir dir: Path) {
        val db = fixture(dir)
        val added = cli("agent", "add", "--db", db, "--name", "Claude Desktop", "--mode", "write", "--max-amount", "500", "--json")
        added.code shouldBe 0
        added.out shouldContain "\"name\": \"Claude Desktop\""
        added.out shouldContain "\"mode\": \"Write\""

        val listed = cli("agent", "list", "--db", db, "--json")
        listed.code shouldBe 0
        listed.out shouldContain "Claude Desktop"

        val removed = cli("agent", "remove", "--db", db, "--name", "Claude Desktop", "--json")
        removed.code shouldBe 0
        cli("agent", "list", "--db", db, "--json").out shouldContain "\"connections\": []"
    }

    @Test
    fun `agent add with an existing name replaces it, not duplicates it`(@TempDir dir: Path) {
        val db = fixture(dir)
        cli("agent", "add", "--db", db, "--name", "A", "--mode", "draft", "--json")
        cli("agent", "add", "--db", db, "--name", "A", "--mode", "write", "--json")

        val listed = cli("agent", "list", "--db", db, "--json")
        Regex("\"name\"").findAll(listed.out).count() shouldBe 1
        listed.out shouldContain "\"mode\": \"Write\""
    }

    @Test
    fun `mcp with an unknown --connection exits 2 before touching stdio`(@TempDir dir: Path) {
        val db = fixture(dir)
        val r = cli("mcp", "--db", db, "--connection", "nope")
        r.code shouldBe 2
        r.err shouldContain "no such agent connection"
    }

    @Test
    fun `mcp writes only JSON-RPC to stdout, logger output goes to stderr`(@TempDir dir: Path) {
        val db = fixture(dir)
        val request = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",""" +
            """"capabilities":{},"clientInfo":{"name":"test","version":"0"}}}"""
        val originalIn = System.`in`
        val originalOut = System.out
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        try {
            System.setIn(ByteArrayInputStream((request + "\n").toByteArray()))
            System.setOut(PrintStream(stdout, true))
            // `mcp` blocks for the life of the client, and does not return on its own after stdin ends
            // in-process, so run it on a daemon thread and only inspect what it has written so far.
            val server = Thread {
                run(listOf("mcp", "--db", db, "--mode", "read-only"), PrintStream(stdout, true), PrintStream(stderr, true))
            }
            server.isDaemon = true
            server.start()
            server.join(10_000)
        } finally {
            System.setIn(originalIn)
            System.setOut(originalOut)
        }
        val lines = stdout.toString().lines().filter { it.isNotBlank() }
        lines.isNotEmpty() shouldBe true
        lines.forEach { it.trimStart().startsWith("{") shouldBe true }
        stdout.toString() shouldNotContain "kotlin-logging"
    }

    @Test
    fun `an ambiguous category name is reported and exits non-zero`(@TempDir dir: Path) {
        val dbPath = fixture(dir)
        // Add a second account also named "Карта" so --account "Карта" becomes ambiguous.
        val ops = listOf(Op.Insert(Table.Accounts, TempKey("card2"), mapOf("Name" to "Карта", "del" to false)))
        AtomicCommit.commit(java.io.File(dbPath), listOf(ChangeSet(UUID.randomUUID(), "fixture", null, Instant.EPOCH, "fixture", ops)))

        val r = cli(
            "op", "add", "--db", dbPath, "--type", "expense", "--amount", "350", "--category", "Кафе",
            "--account", "Карта", "--date", "2026-01-05", "--mode", "draft",
            "--request-id", UUID.randomUUID().toString(), "--json",
        )
        r.code shouldBe 1
        r.out shouldContain "ambiguous_or_not_found"
    }

    @Test
    fun `a nonexistent database exits 2`() {
        cli("context", "--db", "/no/such/file.mdb", "--json").code shouldBe 2
    }

    @Test
    fun `--help prints real usage text, not the literal word null`() {
        // Regression test: PrintHelpMessage.message is null in Clikt 5.1.0 (confirmed by
        // disassembly), so a handler that prints e.message directly prints "null" instead of the
        // formatted help — found by sanity-checking the jpackage-packaged CLI, not by a prior test.
        val r = cli("--help")
        r.code shouldBe 0
        r.out shouldContain "Usage: kalita"
        r.out shouldContain "mcp"
        r.out shouldNotContain "null"
    }

    @Test
    fun `--version, -V and version print the version number alone`() {
        // Every shipped `kalita` is a jpackage image, which passes its --app-version as this property.
        withAppVersion("0.20.0") {
            for (args in listOf(listOf("--version"), listOf("-V"), listOf("version"))) {
                val r = cli(*args.toTypedArray())
                r.code shouldBe 0
                r.out.trim() shouldBe "0.20.0"
                r.err shouldBe ""
            }
        }
        cli("--help").out shouldContain "--version"
    }

    @Test
    fun `without a launcher version the CLI says dev, as the desktop's About does`() {
        withAppVersion(null) { cli("--version").out.trim() shouldBe "dev" }
    }

    private fun withAppVersion(version: String?, block: () -> Unit) {
        val previous = System.getProperty("jpackage.app-version")
        try {
            if (version == null) System.clearProperty("jpackage.app-version") else System.setProperty("jpackage.app-version", version)
            block()
        } finally {
            if (previous == null) System.clearProperty("jpackage.app-version") else System.setProperty("jpackage.app-version", previous)
        }
    }

    @Test
    fun `no arguments also prints real usage text`() {
        val r = cli()
        r.out shouldContain "Usage: kalita"
        r.out shouldNotContain "null"
    }
}
