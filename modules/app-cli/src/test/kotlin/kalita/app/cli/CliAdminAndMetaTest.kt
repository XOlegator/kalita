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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

/** Dictionary, agent connection, MCP stdio gating, and CLI meta (`--help`/`--version`) tests. */
class CliAdminAndMetaTest {
    @Test
    fun `dict add creates a new account`(
        @TempDir dir: Path,
    ) {
        val db = createCliFixture(dir)
        val r =
            runCli(
                "dict",
                "add",
                "--db",
                db,
                "--kind",
                "account",
                "--name",
                "Вклад",
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
            )
        r.code shouldBe 0
        r.out shouldContain """"kind": "Account""""
    }

    @Test
    fun `agent add creates a connection, agent list shows it, agent remove drops it`(
        @TempDir dir: Path,
    ) {
        val db = createCliFixture(dir)
        val added =
            runCli(
                "agent",
                "add",
                "--db",
                db,
                "--name",
                "Claude Desktop",
                "--mode",
                "write",
                "--max-amount",
                "500",
                "--json",
            )
        added.code shouldBe 0
        added.out shouldContain """"name": "Claude Desktop""""
        added.out shouldContain """"mode": "Write""""

        val listed = runCli("agent", "list", "--db", db, "--json")
        listed.code shouldBe 0
        listed.out shouldContain "Claude Desktop"

        val removed = runCli("agent", "remove", "--db", db, "--name", "Claude Desktop", "--json")
        removed.code shouldBe 0
        runCli("agent", "list", "--db", db, "--json").out shouldContain """"connections": []"""
    }

    @Test
    fun `agent add with an existing name replaces it, not duplicates it`(
        @TempDir dir: Path,
    ) {
        val db = createCliFixture(dir)
        runCli("agent", "add", "--db", db, "--name", "A", "--mode", "draft", "--json")
        runCli("agent", "add", "--db", db, "--name", "A", "--mode", "write", "--json")

        val listed = runCli("agent", "list", "--db", db, "--json")
        Regex(""""name"""").findAll(listed.out).count() shouldBe 1
        listed.out shouldContain """"mode": "Write""""
    }

    @Test
    fun `mcp with an unknown --connection exits 2 before touching stdio`(
        @TempDir dir: Path,
    ) {
        val db = createCliFixture(dir)
        val r = runCli("mcp", "--db", db, "--connection", "nope")
        r.code shouldBe 2
        r.err shouldContain "no such agent connection"
    }

    @Test
    fun `mcp writes only JSON-RPC to stdout, logger output goes to stderr`(
        @TempDir dir: Path,
    ) {
        val db = createCliFixture(dir)
        val request =
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",""" +
                """"capabilities":{},"clientInfo":{"name":"test","version":"0"}}}"""
        val originalIn = System.`in`
        val originalOut = System.out
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        try {
            System.setIn(ByteArrayInputStream((request + "\n").toByteArray()))
            System.setOut(PrintStream(stdout, true))
            val server =
                Thread {
                    run(
                        listOf("mcp", "--db", db, "--mode", "read-only"),
                        PrintStream(stdout, true),
                        PrintStream(stderr, true),
                    )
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
    fun `an ambiguous category name is reported and exits non-zero`(
        @TempDir dir: Path,
    ) {
        val dbPath = createCliFixture(dir)
        // Add a second account also named "Карта" so --account "Карта" becomes ambiguous.
        val ops = listOf(Op.Insert(Table.Accounts, TempKey("card2"), mapOf("Name" to "Карта", "del" to false)))
        AtomicCommit.commit(
            File(dbPath),
            listOf(ChangeSet(UUID.randomUUID(), "fixture", null, Instant.EPOCH, "fixture", ops)),
        )

        val r =
            runCli(
                "op",
                "add",
                "--db",
                dbPath,
                "--type",
                "expense",
                "--amount",
                "350",
                "--category",
                "Кафе",
                "--account",
                "Карта",
                "--date",
                "2026-01-05",
                "--mode",
                "draft",
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
            )
        r.code shouldBe 1
        r.out shouldContain "ambiguous_or_not_found"
    }

    @Test
    fun `a nonexistent database exits 2`() {
        runCli("context", "--db", "/no/such/file.mdb", "--json").code shouldBe 2
    }

    @Test
    fun `--help prints real usage text, not the literal word null`() {
        val r = runCli("--help")
        r.code shouldBe 0
        r.out shouldContain "Usage: kalita"
        r.out shouldContain "mcp"
        r.out shouldNotContain "null"
    }

    @Test
    fun `--version, -V and version print the version number alone`() {
        withAppVersion("0.20.0") {
            for (args in listOf(listOf("--version"), listOf("-V"), listOf("version"))) {
                val r = runCli(*args.toTypedArray())
                r.code shouldBe 0
                r.out.trim() shouldBe "0.20.0"
                r.err shouldBe ""
            }
        }
        runCli("--help").out shouldContain "--version"
    }

    @Test
    fun `without a launcher version the CLI says dev, as the desktop's About does`() {
        withAppVersion(null) { runCli("--version").out.trim() shouldBe "dev" }
    }

    private fun withAppVersion(
        version: String?,
        block: () -> Unit,
    ) {
        val previous = System.getProperty("jpackage.app-version")
        try {
            if (version == null) {
                System.clearProperty("jpackage.app-version")
            } else {
                System.setProperty("jpackage.app-version", version)
            }
            block()
        } finally {
            if (previous == null) {
                System.clearProperty("jpackage.app-version")
            } else {
                System.setProperty("jpackage.app-version", previous)
            }
        }
    }

    @Test
    fun `no arguments also prints real usage text`() {
        val r = runCli()
        r.out shouldContain "Usage: kalita"
        r.out shouldNotContain "null"
    }
}
