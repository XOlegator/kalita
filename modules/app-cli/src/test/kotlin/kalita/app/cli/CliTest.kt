// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kalita.storage.api.ChangeSet
import kalita.storage.api.Op
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.mdb.AtomicCommit
import kalita.storage.mdb.CommitResult
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

/**
 * Drives the `kalita` CLI the same way `modules:cli`'s `CliTest` drives `devcli`: through `run`,
 * capturing stdout/stderr, never `exitProcess`. Calibrated to that test's thoroughness, not more.
 */
class CliTest {
    private fun cli(vararg args: String): CliRunResult = runCli(*args)

    private fun fixture(dir: Path): String = createCliFixture(dir)

    /** The shared fixture has no transfer type; add one with its own budget root. */
    private fun addTransferType(db: String) {
        val committed =
            AtomicCommit.commit(
                java.io.File(db),
                listOf(
                    ChangeSet(
                        UUID.randomUUID(),
                        "test",
                        null,
                        Instant.EPOCH,
                        "test",
                        listOf(
                            Op.Insert(
                                Table.BudgetItems,
                                TempKey("transfers"),
                                mapOf("Name" to "Переводы", "del" to false),
                            ),
                            Op.Insert(
                                Table.OperationTypes,
                                TempKey("transfer"),
                                mapOf(
                                    "Name" to "Перемещение",
                                    "PlusMinus" to 0L,
                                    "GroupBudget_ID" to TempKey("transfers"),
                                    "del" to false,
                                ),
                            ),
                        ),
                    ),
                ),
            )
        check(committed is CommitResult.Committed) { "transfer type setup failed: $committed" }
    }

    @Test
    fun `context --json reports today and dictionaries`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        val r = cli("context", "--json", "--db", db)
        r.code shouldBe 0
        r.out shouldContain "\"today\""
        r.out shouldContain "Карта"
    }

    @Test
    fun `op add --dry-run previews without writing`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        val r =
            cli(
                "op",
                "add",
                "--db",
                db,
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
                "--dry-run",
                "--mode",
                "write",
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
            )
        r.code shouldBe 0
        r.out shouldContain "\"dryRun\": true"
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 0"
    }

    @Test
    fun `op add accepts explicit currency and rejects unknown currency`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)

        fun add(
            currency: String,
            mode: String,
            vararg extra: String,
        ) = cli(
            "op",
            "add",
            "--db",
            db,
            "--type",
            "income",
            "--amount",
            "100",
            "--category",
            "Еда",
            "--account",
            "Карта",
            "--currency",
            currency,
            "--date",
            "2026-01-05",
            "--mode",
            mode,
            "--request-id",
            UUID.randomUUID().toString(),
            "--json",
            *extra,
        )
        add("unknown currency", "write").code shouldBe 1
        add("EUR", "write", "--dry-run").code shouldBe 0
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 0"
        add("EUR", "write").code shouldBe 0
        cli("op", "list", "--db", db, "--currency", "EUR", "--json").out shouldContain "\"totalCount\": 1"
    }

    @Test
    fun `batch add accepts currency per operation`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        val batch = dir.resolve("batch.json").toFile()
        batch.writeText(
            """[{"type":"income","amount":"100","category":"Еда","account":"Карта",""" +
                """"currency":"EUR","date":"2026-01-05"}]""",
        )
        cli(
            "op",
            "add",
            "--db",
            db,
            "--batch",
            batch.path,
            "--currency",
            "RUB",
            "--request-id",
            UUID.randomUUID().toString(),
        ).code shouldBe
            2
        val result =
            cli(
                "op",
                "add",
                "--db",
                db,
                "--batch",
                batch.path,
                "--mode",
                "write",
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
            )
        result.code shouldBe 0
        cli("op", "list", "--db", db, "--currency", "EUR", "--json").out shouldContain "\"totalCount\": 1"
    }

    @Test
    fun `op add in draft mode shows in inbox, then approve commits it`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        val add =
            cli(
                "op",
                "add",
                "--db",
                db,
                "--type",
                "expense",
                "--amount",
                "350",
                "--category",
                "Кафе",
                "--account",
                "Карта",
                "--currency",
                "EUR",
                "--date",
                "2026-01-05",
                "--mode",
                "draft",
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
            )
        add.code shouldBe 0

        val listed = cli("inbox", "list", "--db", db, "--json")
        listed.code shouldBe 0
        listed.out shouldContain "\"id\""
        val inboxId = Regex(""""id": "([-0-9a-f]+)"""").find(listed.out)!!.groupValues[1]

        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 0"

        val approved = cli("inbox", "approve", inboxId, "--db", db, "--json")
        approved.code shouldBe 0

        cli("inbox", "list", "--db", db, "--json").out shouldContain "\"entries\": []"
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 1"
        cli("op", "list", "--db", db, "--currency", "EUR", "--json").out shouldContain "\"totalCount\": 1"
    }

    @Test
    fun `op add in write mode commits directly`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        val r =
            cli(
                "op",
                "add",
                "--db",
                db,
                "--type",
                "income",
                "--amount",
                "1000",
                "--category",
                "Еда",
                "--account",
                "Карта",
                "--date",
                "2026-01-05",
                "--mode",
                "write",
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
            )
        r.code shouldBe 0
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 1"
        cli("balance", "--db", db, "--json").out shouldContain "1000.0000"
    }

    @Test
    fun `summary groups income and expense by budget item over an explicit range`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        cli(
            "op",
            "add",
            "--db",
            db,
            "--type",
            "income",
            "--amount",
            "1000",
            "--category",
            "Еда",
            "--account",
            "Карта",
            "--date",
            "2026-01-05",
            "--mode",
            "write",
            "--request-id",
            UUID.randomUUID().toString(),
            "--json",
        ).code shouldBe 0
        cli(
            "op",
            "add",
            "--db",
            db,
            "--type",
            "expense",
            "--amount",
            "350",
            "--category",
            "Кафе",
            "--account",
            "Карта",
            "--date",
            "2026-01-06",
            "--mode",
            "write",
            "--request-id",
            UUID.randomUUID().toString(),
            "--json",
        ).code shouldBe 0

        val r = cli("summary", "--db", db, "--from", "2026-01-01", "--to", "2026-01-31", "--json")
        r.code shouldBe 0
        r.out shouldContain """"budgetItem": "Еда""""
        r.out shouldContain """"budgetItem": "Кафе""""
        r.out shouldContain """"income": "1000.0000""""
        r.out shouldContain """"expense": "-350.0000""""

        // Outside the range, there is nothing to summarize.
        cli("summary", "--db", db, "--from", "2026-02-01", "--to", "2026-02-28", "--json").out shouldContain
            "\"byBudgetItem\": []"
    }

    @Test
    fun `op update changes an existing operation, op delete and op restore toggle it`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        cli(
            "op",
            "add",
            "--db",
            db,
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
            "write",
            "--request-id",
            UUID.randomUUID().toString(),
            "--json",
        ).code shouldBe 0
        val listed = cli("op", "list", "--db", db, "--json")
        val id = Regex(""""id": (\d+)""").find(listed.out)!!.groupValues[1]

        val updated =
            cli(
                "op",
                "update",
                id,
                "--db",
                db,
                "--type",
                "expense",
                "--amount",
                "500",
                "--category",
                "Кафе",
                "--account",
                "Карта",
                "--currency",
                "EUR",
                "--date",
                "2026-01-05",
                "--comment",
                "changed",
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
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
    fun `op update with only some flags keeps the rest of the operation intact`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        cli(
            "op",
            "add",
            "--db",
            db,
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
            "--comment",
            "coffee",
            "--mode",
            "write",
            "--request-id",
            UUID.randomUUID().toString(),
            "--json",
        ).code shouldBe 0
        val listed = cli("op", "list", "--db", db, "--json")
        val id = Regex(""""id": (\d+)""").find(listed.out)!!.groupValues[1]

        // Only the account changes; no --type/--amount/--category/--date/--comment passed.
        val updated =
            cli(
                "op",
                "update",
                id,
                "--db",
                db,
                "--account",
                "Кошелёк",
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
            )
        updated.code shouldBe 0

        val after = cli("op", "list", "--db", db, "--json")
        after.out shouldContain "Кошелёк"
        after.out shouldContain "coffee"
        after.out shouldContain "350"
        after.out shouldContain "2026-01-05"
        after.out shouldContain "Кафе"
    }

    @Test
    fun `op update clears accountTo with an empty --account-to when switching to expense`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        addTransferType(db)
        cli(
            "op",
            "add",
            "--db",
            db,
            "--type",
            "transfer",
            "--amount",
            "350",
            "--category",
            "Переводы",
            "--account",
            "Карта",
            "--account-to",
            "Кошелёк",
            "--date",
            "2026-01-05",
            "--mode",
            "write",
            "--request-id",
            UUID.randomUUID().toString(),
            "--json",
        ).code shouldBe 0
        val listed = cli("op", "list", "--db", db, "--json")
        val id = Regex(""""id": (\d+)""").find(listed.out)!!.groupValues[1]

        val updated =
            cli(
                "op",
                "update",
                id,
                "--db",
                db,
                "--type",
                "expense",
                "--account-to",
                "",
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
            )
        updated.code shouldBe 0

        val after = cli("op", "list", "--db", db, "--json")
        after.out shouldContain "\"accountTo\": null"
        after.out shouldContain "Карта"
    }

    @Test
    fun `undo reverses an op add by changeSetId, scoped to the device that made it`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        val added =
            cli(
                "op",
                "add",
                "--db",
                db,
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
                "write",
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
            )
        added.code shouldBe 0
        val changeSetId = Regex(""""changeSetId": "([-0-9a-f]+)"""").find(added.out)!!.groupValues[1]
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 1"

        val undone = cli("undo", changeSetId, "--db", db, "--request-id", UUID.randomUUID().toString(), "--json")
        undone.code shouldBe 0
        cli("op", "list", "--db", db, "--json").out shouldContain "\"totalCount\": 0"
    }

    @Test
    fun `undo with an unknown changeSetId exits non-zero`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        val r =
            cli(
                "undo",
                UUID.randomUUID().toString(),
                "--db",
                db,
                "--request-id",
                UUID.randomUUID().toString(),
                "--json",
            )
        r.code shouldBe 1
    }

    private fun addOp(
        db: String,
        date: String,
        comment: String,
    ) = cli(
        "op",
        "add",
        "--db",
        db,
        "--type",
        "expense",
        "--amount",
        "350",
        "--category",
        "Кафе",
        "--account",
        "Карта",
        "--date",
        date,
        "--comment",
        comment,
        "--mode",
        "write",
        "--request-id",
        UUID.randomUUID().toString(),
        "--json",
    )

    @Test
    fun `op list --csv prints header and quotes fields that need it`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        val r = addOp(db, "2026-01-05", "Кофе, с собой")
        r.code shouldBe 0
        val listed = cli("op", "list", "--db", db, "--csv")
        listed.code shouldBe 0
        val lines = listed.out.trim().lines()
        lines.first() shouldBe OP_LIST_CSV_HEADER
        lines.size shouldBe 2
        lines[1] shouldContain "2026-01-05"
        lines[1] shouldContain "\"Кофе, с собой\""
        // The currency column is the ISO code (CurrencyCatalog), not the dictionary name.
        lines[1] shouldContain ",RUB,"
    }

    @Test
    fun `op list --csv and --json are mutually exclusive`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        val r = cli("op", "list", "--db", db, "--csv", "--json")
        r.code shouldBe 2
        r.err shouldContain "mutually exclusive"
    }

    @Test
    fun `op list --all ignores offset and limit and returns everything`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        repeat(3) { i ->
            addOp(db, "2026-01-0${i + 1}", "Чай $i").code shouldBe 0
        }
        val paged = cli("op", "list", "--db", db, "--limit", "2", "--json")
        paged.out shouldContain "\"totalCount\": 3"
        paged.out shouldContain "\"limit\": 2"
        val all = cli("op", "list", "--db", db, "--all", "--csv")
        all.code shouldBe 0
        all.out
            .trim()
            .lines()
            .size shouldBe 4
    }

    @Test
    fun `op list --all with --offset exits with usage error`(
        @TempDir dir: Path,
    ) {
        val db = fixture(dir)
        val r = cli("op", "list", "--db", db, "--all", "--offset", "10")
        r.code shouldBe 2
        r.err shouldContain "--all cannot be combined"
    }
}
