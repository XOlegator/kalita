// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.storage.mdb

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import kalita.storage.api.Table
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.time.LocalDateTime

class NewDatabaseGeneratorTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `creates clean X-Cash compatible database with system roots and base currency only`() {
        val target = tempDir.resolve("clean/Data.mdb").toFile()
        val stamp = LocalDateTime.of(2026, 12, 19, 19, 5, 30)

        NewDatabaseGenerator.create(target, NewDatabaseTemplate.CLEAN, "ru", stamp)

        XCashCompat.check(target) shouldBe XCashCompatReport.Compatible
        val snap = MdbSnapshotReader.read(target)
        snap.rows(Table.Operations).shouldBeEmpty()
        snap.rows(Table.Accounts).shouldBeEmpty()
        snap.rows(Table.People).shouldBeEmpty()
        snap.rows(Table.Rates).shouldBeEmpty()
        snap.rows(Table.OperationTypes) shouldHaveSize 3
        snap.rows(Table.BudgetItems) shouldHaveSize 3
        snap.rows(Table.Currencies) shouldHaveSize 1
        snap.rows(Table.Currencies).single()["Name"] shouldBe "Рубль"
    }

    @Test
    fun `creates recommended localized database for ru, en, sr, sr-Latn and falls back unknown to en`() {
        val cases =
            listOf(
                Triple("ru", "Рубль", "Наличные"),
                Triple("en", "US Dollar", "Cash"),
                Triple("sr", "Српски динар", "Готовина"),
                Triple("sr-Latn", "Srpski dinar", "Gotovina"),
                Triple("de", "US Dollar", "Cash"),
            )

        for ((lang, expectedCurrency, expectedAccount) in cases) {
            val target = tempDir.resolve("$lang/Data.mdb").toFile()
            NewDatabaseGenerator.create(target, NewDatabaseTemplate.RECOMMENDED, lang)

            XCashCompat.check(target) shouldBe XCashCompatReport.Compatible
            val snap = MdbSnapshotReader.read(target)
            snap.rows(Table.Operations).shouldBeEmpty()
            snap.rows(Table.OperationTypes) shouldHaveSize 3
            snap.rows(Table.Currencies).map { it["Name"] } shouldContain expectedCurrency
            snap.rows(Table.Accounts).map { it["Name"] } shouldContain expectedAccount
            snap.rows(Table.BudgetItems).filter { it["Parent_ID"] != null }.shouldNotBeEmpty()
            val rootIds =
                snap
                    .rows(Table.BudgetItems)
                    .filter { it["Parent_ID"] == null }
                    .map { (it["id"] as Number).toLong() }
                    .toSet()
            snap.rows(Table.OperationTypes).forEach { opType ->
                rootIds shouldContain (opType["GroupBudget_ID"] as Number).toLong()
            }
        }
    }

    @Test
    fun `refuses to overwrite existing Data mdb`() {
        val target = tempDir.resolve("Data.mdb").toFile()
        NewDatabaseGenerator.create(target, NewDatabaseTemplate.CLEAN, "en")

        shouldThrow<IllegalArgumentException> {
            NewDatabaseGenerator.create(target, NewDatabaseTemplate.RECOMMENDED, "ru")
        }
    }

    @Test
    fun `proposes safe non-colliding local and remote timestamped folders`() {
        val stamp = LocalDateTime.of(2026, 12, 19, 19, 5)
        val root = tempDir.resolve("root").toFile().apply { mkdirs() }

        val first = NewDatabasePaths.proposeLocalDatabaseFile(root, preferSubfolder = false, now = stamp)
        first shouldBe File(root, "Data.mdb")

        first.writeText("existing")
        val second = NewDatabasePaths.resolveSafeTargetInDirectory(root, now = stamp)
        second shouldBe File(File(root, "2026-12-19_19-05"), "Data.mdb")

        second.parentFile.mkdirs()
        second.writeText("second")
        val third = NewDatabasePaths.proposeLocalDatabaseFile(root, preferSubfolder = true, now = stamp)
        third shouldBe File(File(root, "2026-12-19_19-05-01"), "Data.mdb")

        NewDatabasePaths.proposeRemoteDatabasePath("/Documents/kalita", listOf("archive"), stamp) shouldBe
            "/Documents/kalita/Data.mdb"
        NewDatabasePaths.proposeRemoteDatabasePath(
            "/Documents/kalita",
            listOf("Data.mdb", "2026-12-19_19-05"),
            stamp,
        ) shouldBe "/Documents/kalita/2026-12-19_19-05-01/Data.mdb"
    }

    @Test
    fun `starter templates expose previews for supported languages`() {
        StarterTemplates.supportedLanguages() shouldBe setOf("en", "ru", "sr", "sr-Latn")
        val ru = StarterTemplates.forLanguage("ru_RU")
        ru.languageCode shouldBe "ru"
        ru.topIncomeItems().shouldNotBeEmpty()
        ru.topExpenseItems().shouldNotBeEmpty()
        ru.transferTypeName() shouldBe "Перемещение"
    }
}
