// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.storage.mdb.NewDatabaseTemplate
import kalita.storage.mdb.XCashCompat
import kalita.storage.mdb.XCashCompatReport
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.time.LocalDateTime

class AndroidFirstLaunchAndCreateTest {
    @Test
    fun `creating multiple local databases preserves previous database and supports safe switching`(
        @TempDir tempDir: Path,
    ) = runBlocking {
        val filesDir = tempDir.resolve("files").toFile().apply { mkdirs() }
        val controller = AndroidAppController(filesDir)

        val t1 = LocalDateTime.of(2026, 12, 19, 19, 5)
        controller.createLocalDatabase(NewDatabaseTemplate.CLEAN, "en", t1)
        val firstReady = controller.state.value.shouldBeInstanceOf<AndroidAppState.Ready>()
        firstReady.dataset.accounts shouldHaveSize 0
        val rootDb = File(filesDir, "Data.mdb")
        rootDb.isFile shouldBe true
        XCashCompat.check(rootDb) shouldBe XCashCompatReport.Compatible

        val t2 = LocalDateTime.of(2026, 12, 19, 19, 10)
        controller.createLocalDatabase(NewDatabaseTemplate.RECOMMENDED, "ru", t2)
        val secondReady = controller.state.value.shouldBeInstanceOf<AndroidAppState.Ready>()
        secondReady.dataset.accounts.map { it.name } shouldContain "Наличные"

        val localList = controller.listLocalDatabases()
        localList shouldHaveSize 2
        localList.first { it.isRoot }.isCurrent shouldBe false
        localList.first { !it.isRoot }.isCurrent shouldBe true
        localList.first { !it.isRoot }.relativePath shouldBe "2026-12-19_19-10/Data.mdb"

        // Re-launching opens the newly created database automatically
        controller.closeDatabase()
        val reopened = AndroidAppController(filesDir)
        reopened.openIfExists()
        val reopenedReady = reopened.state.value.shouldBeInstanceOf<AndroidAppState.Ready>()
        reopenedReady.dataset.accounts.map { it.name } shouldContain "Наличные"

        // Switching back to the original root database leaves it completely untouched
        reopened.switchLocalDatabase(rootDb)
        val switchedReady = reopened.state.value.shouldBeInstanceOf<AndroidAppState.Ready>()
        switchedReady.dataset.accounts shouldHaveSize 0
        reopened.listLocalDatabases().first { it.isRoot }.isCurrent shouldBe true
        reopened.closeDatabase()
    }

    @Test
    fun `recommended database adapts starter elements for Serbian Latin and falls back unknown to English`(
        @TempDir tempDir: Path,
    ) {
        val srDir = tempDir.resolve("sr-latn").toFile().apply { mkdirs() }
        val srController = AndroidAppController(srDir)
        srController.createLocalDatabase(NewDatabaseTemplate.RECOMMENDED, "sr-Latn")
        val srState = srController.state.value.shouldBeInstanceOf<AndroidAppState.Ready>()
        srState.dataset.accounts.map { it.name } shouldContain "Gotovina"
        srState.dataset.currencies.map { it.name } shouldContain "Srpski dinar"
        srController.closeDatabase()

        val unknownDir = tempDir.resolve("fr").toFile().apply { mkdirs() }
        val unknownController = AndroidAppController(unknownDir)
        unknownController.createLocalDatabase(NewDatabaseTemplate.RECOMMENDED, "fr")
        val enFallback = unknownController.state.value.shouldBeInstanceOf<AndroidAppState.Ready>()
        enFallback.dataset.accounts.map { it.name } shouldContain "Cash"
        enFallback.dataset.currencies.map { it.name } shouldContain "US Dollar"
        unknownController.closeDatabase()
    }
}
