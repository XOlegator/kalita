// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.agent.api.AgentSession
import kalita.storage.api.ChangeSet
import kalita.storage.api.Op
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.local.AgentChannel
import kalita.storage.local.AgentChannelClient
import kalita.storage.mdb.createDemoFixture
import kalita.storage.mdb.createXCashSchemaFixture
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

/**
 * [AppController]'s side of the local channel (dev_plan.md §12.15, FR-AG6): it owns the
 * [kalita.storage.local.AgentChannelServer] for as long as it holds the database open with the
 * write lock, and [AppController.applyRemoteChangeSet] is the handler wired to it.
 */
class AppControllerAgentChannelTest {
    @TempDir
    lateinit var tempDir: Path

    private fun fixture(): File = createXCashSchemaFixture(tempDir.resolve("Data.mdb").toFile())

    private fun controller(): AppController = AppController(AppSettings(tempDir.resolve("config")))

    private fun cs(vararg ops: Op) = ChangeSet(UUID.randomUUID(), "test", null, Instant.EPOCH, "t", ops.toList())

    @Test
    fun `agent opened first can write through the desktop and keep running after it closes`() {
        val ctrl = controller()
        val db = fixture()
        AgentSession.open(db).use { agent ->
            db.resolveSibling("Data.kalita.lock").exists() shouldBe false
            agent
                .submit("Direct write", "agent:mcp") {
                    it.insert(Table.Accounts, TempKey("cash"), mapOf("Name" to "Cash", "del" to false))
                }.result
                .shouldBeInstanceOf<SubmitResult.Applied>()

            try {
                ctrl.openDatabase(db).shouldBeInstanceOf<OpenResult.Success>().readOnly shouldBe false
                agent
                    .submit("Forwarded write", "agent:mcp") {
                        it.insert(Table.Accounts, TempKey("card"), mapOf("Name" to "Card", "del" to false))
                    }.result
                    .shouldBeInstanceOf<SubmitResult.Applied>()
                (ctrl.state.value as AppState.Ready).dataset.accounts.any { it.name == "Card" } shouldBe true
            } finally {
                ctrl.closeDatabase()
            }

            agent
                .submit("Direct write after desktop closes", "agent:mcp") {
                    it.insert(Table.Accounts, TempKey("savings"), mapOf("Name" to "Savings", "del" to false))
                }.result
                .shouldBeInstanceOf<SubmitResult.Applied>()
        }
    }

    @Test
    fun `opening a database starts the channel, a remote submit reaches it and updates the dataset`() {
        val ctrl = controller()
        val db = fixture()
        ctrl.openDatabase(db)

        val result =
            AgentChannelClient.trySubmit(
                db,
                cs(
                    Op.Insert(
                        Table.Accounts,
                        TempKey("a"),
                        mapOf(
                            "Name" to "Вклад",
                            "del" to false,
                        ),
                    ),
                ),
            )
        result.shouldBeInstanceOf<SubmitResult.Applied>()

        val dataset = (ctrl.state.value as AppState.Ready).dataset
        dataset.accounts.any { it.name == "Вклад" } shouldBe true
    }

    @Test
    fun `a remote submit sets the pending flag MainWindow polls, consuming it clears it`() {
        val ctrl = controller()
        ctrl.openDatabase(fixture())
        ctrl.consumeRemoteChange() shouldBe false // nothing yet

        val result =
            ctrl.applyRemoteChangeSet(
                cs(
                    Op.Insert(
                        Table.Accounts,
                        TempKey("a"),
                        mapOf(
                            "Name" to "Вклад",
                            "del" to false,
                        ),
                    ),
                ),
            )
        result.shouldBeInstanceOf<SubmitResult.Applied>()

        ctrl.consumeRemoteChange() shouldBe true
        ctrl.consumeRemoteChange() shouldBe false // consumed, not sticky
        ctrl.remoteFocusOperationId.get() shouldBe null
    }

    @Test
    fun `a remote operation insert records its id in remoteFocusOperationId`() {
        val ctrl = controller()
        ctrl.openDatabase(createDemoFixture(tempDir.resolve("Demo.mdb").toFile(), operationCount = 0))
        ctrl.addCurrency("RUB", "RUB")
        ctrl.addAccount("Наличные")
        ctrl.addBudgetItem(null, "Расход")
        val ds = (ctrl.state.value as AppState.Ready).dataset
        val result =
            ctrl.applyRemoteChangeSet(
                cs(
                    Op.Insert(
                        Table.Operations,
                        TempKey("op"),
                        mapOf(
                            "Date" to java.time.LocalDateTime.of(2026, 2, 1, 0, 0),
                            "Summa" to java.math.BigDecimal("42.00"),
                            "Currency_ID" to ds.currencies.first().id,
                            "GroupBudget_ID" to ds.budgetItems.first().id,
                            "TypeOper_ID" to ds.operationTypes.first().id,
                            "AccountFrom" to ds.accounts.first().id,
                            "del" to false,
                        ),
                    ),
                ),
            )
        val applied = result.shouldBeInstanceOf<SubmitResult.Applied>()
        ctrl.remoteFocusOperationId.getAndSet(null) shouldBe applied.tempKeys.values.single()
        ctrl.remoteFocusOperationId.get() shouldBe null
    }

    @Test
    fun `closeDatabase stops the channel, a remote submit then comes back null`() {
        val ctrl = controller()
        val db = fixture()
        ctrl.openDatabase(db)
        ctrl.closeDatabase()

        AgentChannelClient.trySubmit(db, cs()) shouldBe null
    }

    @Test
    fun `a second instance opening the same database read-only does not start its own channel`() {
        val ctrl1 = controller()
        val db = fixture()
        ctrl1.openDatabase(db)

        val ctrl2 = AppController(AppSettings(tempDir.resolve("config2")))
        val openResult = ctrl2.openDatabase(db)
        (openResult as OpenResult.Success).readOnly shouldBe true

        // Only ctrl1's channel exists; a client talking to it still reaches ctrl1, not ctrl2.
        val result =
            AgentChannelClient.trySubmit(
                db,
                cs(
                    Op.Insert(
                        Table.Accounts,
                        TempKey("a"),
                        mapOf(
                            "Name" to "Вклад",
                            "del" to false,
                        ),
                    ),
                ),
            )
        result.shouldBeInstanceOf<SubmitResult.Applied>()
        (ctrl1.state.value as AppState.Ready).dataset.accounts.any { it.name == "Вклад" } shouldBe true
        (ctrl2.state.value as AppState.Ready).dataset.accounts.any { it.name == "Вклад" } shouldBe false

        ctrl1.closeDatabase()
        ctrl2.closeDatabase()
    }

    @Test
    fun `applyRemoteChangeSet with no database open is a clean error`() {
        val ctrl = controller()
        ctrl.applyRemoteChangeSet(cs()).shouldBeInstanceOf<SubmitResult.Failed>()
    }

    @Test
    fun `the socket file exists only while the database is open`() {
        val ctrl = controller()
        val db = fixture()
        File(AgentChannel.socketPath(db).toString()).exists() shouldBe false
        ctrl.openDatabase(db)
        File(AgentChannel.socketPath(db).toString()).exists() shouldBe true
        ctrl.closeDatabase()
        File(AgentChannel.socketPath(db).toString()).exists() shouldBe false
    }
}
