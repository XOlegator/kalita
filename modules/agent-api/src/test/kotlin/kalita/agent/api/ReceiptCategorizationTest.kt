// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import io.kotest.matchers.shouldBe
import kalita.storage.api.ChangeSet
import kalita.storage.api.Op
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.mdb.AtomicCommit
import kalita.storage.mdb.CommitResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

class ReceiptCategorizationTest {
    private fun addExpenseRoot(
        file: File,
        budgetRootId: Long,
    ) {
        val cs =
            ChangeSet(
                UUID.randomUUID(),
                "fixture",
                null,
                Instant.EPOCH,
                "expense root",
                listOf(
                    Op.Insert(
                        Table.OperationTypes,
                        TempKey("rooted"),
                        mapOf(
                            "Name" to "Расходы",
                            "PlusMinus" to -1L,
                            "GroupBudget_ID" to budgetRootId,
                            "del" to false,
                        ),
                    ),
                ),
            )
        (AtomicCommit.commit(file, listOf(cs)) is CommitResult.Committed) shouldBe true
    }

    @Test
    fun `weak learning does not block dictionary in agent tools`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        addExpenseRoot(file, ids.budgetFood)
        AgentSession.open(file).use { session ->
            ReceiptCategorizationStore(
                session.dataDirectory,
            ).replaceDictionary(listOf(ReceiptDictionaryEntry("товар", ids.budgetFood)))
            val learning = ReceiptLearningStore(session.dataDirectory)
            listOf(ids.budgetCafe, ids.budgetTransport).forEach { id ->
                learning.append(
                    Json
                        .parseToJsonElement(
                            """{"status":"saved","lines":[{"text":"товар","finalItemId":$id}]}""",
                        ).jsonObject,
                )
            }
            learning.hints(listOf("товар"), null, session.dataset).single().confidence shouldBe 0.5
            val hint =
                GetReceiptHintsTool(
                    session,
                ).execute(listOf("товар"), null)["hints"]!!.jsonArray.single().jsonObject
            hint["basis"]!!.jsonPrimitive.content shouldBe "dictionary"
            hint["budgetItemId"]!!.jsonPrimitive.content.toLong() shouldBe ids.budgetFood
            val input =
                ReceiptProposalInput(
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    listOf(ReceiptLine("товар", BigDecimal.ONE, null)),
                )
            val result = ProposeReceiptTool(session).execute(input, WriteMode.Draft, "r", "d")
            ReceiptProposalStore(
                session.dataDirectory,
            ).find(result["proposalId"]!!.jsonPrimitive.content)!!.lines.single().budgetItemId shouldBe
                ids.budgetFood
        }
    }

    @Test
    fun `rules and dictionary preserve digits and single letter words`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        addExpenseRoot(file, ids.budgetFood)
        AgentSession.open(file).use { session ->
            val store = ReceiptCategorizationStore(session.dataDirectory)
            store.replaceRules(listOf(ReceiptCategoryRule("Магазин 1 А", "товар 2 б", ids.budgetFood)))
            store.rule("ТОВАР 2 Б", "МАГАЗИН 1 А", session.dataset) shouldBe ids.budgetFood
            store.rule("ТОВАР 2 Б", "МАГАЗИН 2 А", session.dataset) shouldBe null
            store.rule("ТОВАР 3 Б", "МАГАЗИН 1 А", session.dataset) shouldBe null
            store.rule("ТОВАР 2 В", "МАГАЗИН 1 А", session.dataset) shouldBe null
            store.replaceDictionary(listOf(ReceiptDictionaryEntry("2 б", ids.budgetFood)))
            store.dictionaryHint("товар 2 б", session.dataset) shouldBe ids.budgetFood
            store.dictionaryHint("товар 3 б", session.dataset) shouldBe null
            store.dictionaryHint("товар 2 в", session.dataset) shouldBe null
        }
    }

    @Test
    fun `rules and dictionary apply across agent paths and preserve explicit selections`(
        @TempDir dir: Path,
    ) {
        val file = dir.resolve("a.mdb").toFile()
        val ids = buildDemoFixture(file)
        addExpenseRoot(file, ids.budgetFood)
        AgentSession.open(file).use { session ->
            val settings = ReceiptCategorizationStore(session.dataDirectory)
            val rule = ReceiptCategoryRule("Пекара", "млеко", ids.budgetCafe)
            val entry = ReceiptDictionaryEntry("хлеб", ids.budgetFood)
            settings.replaceRules(listOf(rule))
            settings.replaceDictionary(listOf(entry))
            ReceiptCategorizationStore(session.dataDirectory).rules() shouldBe listOf(rule)
            settings.dictionary() shouldBe listOf(entry)
            ReceiptLearningStore(session.dataDirectory).append(
                Json
                    .parseToJsonElement(
                        """{"status":"saved","lines":[{"text":"MLEKO","finalItemId":${ids.budgetFood}}]}""",
                    ).jsonObject,
            )
            val hints = GetReceiptHintsTool(session).execute(listOf("MLEKO", "HLEB"), "Pekara")["hints"]!!.jsonArray
            hints.map { it.jsonObject["basis"]!!.jsonPrimitive.content } shouldBe listOf("rule", "dictionary")
            val input =
                ReceiptProposalInput(
                    "Pekara",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    listOf(
                        ReceiptLine("MLEKO", BigDecimal.ONE, null),
                        ReceiptLine("MLEKO", BigDecimal.ONE, ids.budgetTransport),
                        ReceiptLine("HLEB", BigDecimal.ONE, null),
                    ),
                )
            val result = ProposeReceiptTool(session).execute(input, WriteMode.Draft, "r", "d")
            val proposal =
                ReceiptProposalStore(
                    session.dataDirectory,
                ).find(result["proposalId"]!!.jsonPrimitive.content)!!
            proposal.lines.map { it.budgetItemId } shouldBe listOf(ids.budgetCafe, ids.budgetTransport, ids.budgetFood)
            val model = ReceiptRecognizer().importInput(input, session.dataset, session.dataDirectory, "d")
            model.lines.first().budgetItemId shouldBe ids.budgetCafe
            settings.replaceRules(listOf(rule.copy(budgetItemId = 999999)))
            categorizationHints(
                listOf("MLEKO"),
                "Pekara",
                session.dataset,
                session.dataDirectory,
            ).single().budgetItemId shouldBe
                ids.budgetFood
        }
    }

    // What a hint is worth (rules → the person's choices → the journal → a guess by name).

    private val hintRoot = kalita.core.BudgetItem(1, null, "Расход", null)
    private val hintDairy = kalita.core.BudgetItem(2, 1, "Молочные продукты", null)
    private val hintCafe = kalita.core.BudgetItem(3, 1, "Кафе", null)
    private val hintTransport = kalita.core.BudgetItem(4, 1, "Транспорт", null)

    private fun journalOf(vararg ops: kalita.core.Operation) =
        kalita.core.Dataset(
            operations = ops.toList(),
            dictionaries =
                kalita.core.Dictionaries(
                    operationTypes = listOf(kalita.core.OperationType(1, "Расход", 1, -1)),
                    budgetItems = listOf(hintRoot, hintDairy, hintCafe, hintTransport),
                ),
        )

    private fun journalRow(
        id: Long,
        item: kalita.core.BudgetItem,
        comment: String,
    ) = kalita.core.Operation(
        id,
        java.time.LocalDate.of(2026, 11, 20),
        BigDecimal.ONE,
        1,
        item.id,
        1,
        comment = comment,
        accountFrom = 1,
    )

    @Test
    fun `a guess by name is honest about its confidence`(
        @TempDir dir: Path,
    ) {
        // Nothing and nobody: the built-in vocabulary, which matches names, not habits — kept
        // below the 0.7 that lets a hint stand on its own.
        val byName =
            categorizationHints(
                listOf("Sv.mleko Moja Kravica XXL 1,75l"),
                null,
                journalOf(),
                dir.toFile(),
            ).single()
        byName.budgetItemId shouldBe hintDairy.id
        byName.basis shouldBe "dictionary"
        byName.evidence shouldBe 0
        byName.confidence shouldBe 0.6
    }

    @Test
    fun `what the journal files a product under is heard before the names`(
        @TempDir dir: Path,
    ) {
        val journal =
            journalOf(
                journalRow(1, hintTransport, "Idea: MLEKO SVEZE 2.8% 1.75L"),
                journalRow(2, hintTransport, "Lidl: Sv.mleko Moja Kravica XXL1,75l"),
            )
        val heard = categorizationHints(listOf("MLEKO SVEZE 2.8%"), null, journal, dir.toFile()).single()
        heard.budgetItemId shouldBe hintTransport.id
        heard.basis shouldBe "journal"
        heard.evidence shouldBe 2
        heard.confidence shouldBe 1.0
        // One row alone is not a habit: the name is all there is.
        val once =
            categorizationHints(
                listOf("MLEKO SVEZE 2.8%"),
                null,
                journalOf(journalRow(1, hintTransport, "Idea: MLEKO SVEZE 2.8% 1.75L")),
                dir.toFile(),
            ).single()
        once.budgetItemId shouldBe hintDairy.id
        once.confidence shouldBe 0.6
    }

    @Test
    fun `words that point two ways are settled by the journal when the habit is plain`(
        @TempDir dir: Path,
    ) {
        val pastry = kalita.core.BudgetItem(5, 1, "Булочки/пирожки", null)
        val journal =
            kalita.core.Dataset(
                operations =
                    listOf(
                        journalRow(1, pastry, "Lidl (Нови Сад): Burek meso (бурек с мясом)"),
                        journalRow(2, pastry, "Maxi (Нови Сад): Pita meso Maxi pekara 90g (пита с мясом)"),
                        journalRow(
                            3,
                            pastry,
                            "Lidl (Нови Сад): Rol hot dog (ролл хот-дог); Burek meso (бурек с мясом)",
                        ),
                    ),
                dictionaries =
                    kalita.core.Dictionaries(
                        operationTypes = listOf(kalita.core.OperationType(1, "Расход", 1, -1)),
                        budgetItems = listOf(hintRoot, hintDairy, hintCafe, hintTransport, pastry),
                    ),
            )
        // Pastry and meat in one line: the vocabulary alone gives up, the journal knows where such lines go.
        categorizationHints(listOf("Burek meso /KOM/0225627"), null, journal, dir.toFile()).single().let {
            it.budgetItemId shouldBe pastry.id
            it.basis shouldBe "journal"
            it.evidence shouldBe 3
        }
        categorizationHints(
            listOf("Burek meso /KOM/0225627"),
            null,
            journalOf(),
            dir.toFile(),
        ).single().budgetItemId shouldBe
            null
    }

    @Test
    fun `a rule and the person's own entry outrank the journal, and their earlier lines outrank a guess by name`(
        @TempDir dir: Path,
    ) {
        val directory = dir.toFile()
        val journal =
            journalOf(
                journalRow(1, hintTransport, "Idea: MLEKO SVEZE 2.8% 1.75L"),
                journalRow(2, hintTransport, "Idea: MLEKO 1L"),
            )
        ReceiptCategorizationStore(directory).replaceRules(listOf(ReceiptCategoryRule(null, "mleko", hintCafe.id)))
        categorizationHints(listOf("MLEKO"), null, journal, directory).single().let {
            it.budgetItemId shouldBe hintCafe.id
            it.basis shouldBe "rule"
            it.confidence shouldBe 1.0
        }
        ReceiptCategorizationStore(directory).replaceRules(emptyList())
        ReceiptCategorizationStore(directory).replaceDictionary(listOf(ReceiptDictionaryEntry("mleko", hintCafe.id)))
        categorizationHints(listOf("MLEKO"), null, journal, directory).single().let {
            it.budgetItemId shouldBe hintCafe.id
            it.basis shouldBe "dictionary"
            it.confidence shouldBe 0.9
        }
        ReceiptCategorizationStore(directory).replaceDictionary(emptyList())
        // Their decision for this very text, learned from a saved receipt.
        ReceiptLearningStore(directory).append(
            Json
                .parseToJsonElement(
                    """{"status":"saved","lines":[{"text":"MLEKO SVEZE 2.8%","finalItemId":${hintCafe.id}}]}""",
                ).jsonObject,
        )
        categorizationHints(listOf("MLEKO SVEZE 2.8%"), null, journal, directory).single().let {
            it.budgetItemId shouldBe hintCafe.id
            it.basis shouldBe "exact"
            it.evidence shouldBe 1
        }
    }

    @Test
    fun `a weak habit for the text beats a guess by name and gives way to an entry the person wrote`(
        @TempDir dir: Path,
    ) {
        ReceiptLearningStore(dir.toFile()).append(
            Json
                .parseToJsonElement(
                    """{"status":"saved","lines":[{"text":"JOGURT KLASIK","finalItemId":${hintCafe.id}},""" +
                        """{"text":"JOGURT VOĆNI","finalItemId":${hintTransport.id}},""" +
                        """{"text":"JOGURT MED","finalItemId":${hintCafe.id}}]}""",
                ).jsonObject,
        )
        val habit = categorizationHints(listOf("JOGURT"), null, journalOf(), dir.toFile()).single()
        habit.budgetItemId shouldBe hintCafe.id
        habit.basis shouldBe "similar"
        habit.evidence shouldBe 2
        habit.confidence shouldBe 2.0 / 3.0
        ReceiptCategorizationStore(
            dir.toFile(),
        ).replaceDictionary(listOf(ReceiptDictionaryEntry("jogurt", hintTransport.id)))
        categorizationHints(listOf("JOGURT"), null, journalOf(), dir.toFile()).single().let {
            it.budgetItemId shouldBe hintTransport.id
            it.basis shouldBe "dictionary"
            it.confidence shouldBe 0.9
        }
    }
}
