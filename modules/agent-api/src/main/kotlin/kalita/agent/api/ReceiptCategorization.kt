// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** A rule matches an exact merchant and/or contained line text. Both conditions must match when present. */
data class ReceiptCategoryRule(val merchant: String?, val contains: String?, val budgetItemId: Long)

/** A user dictionary entry matches contained line text, independently of the merchant. */
data class ReceiptDictionaryEntry(val text: String, val budgetItemId: Long)

/** A built-in phrase, its immutable default meaning, and its effective meaning (null means disabled). */
data class BuiltInReceiptDictionaryEntry(val text: String, val defaultMeaning: String, val meaning: String?)

/** UI management API. Replace each complete ordered list; data is stored outside Data.mdb.
 * Rules are evaluated in list order, before learning and model guesses. Dictionary entries are a fallback.
 * Invalid or no-longer-active targets are ignored at suggestion time.
 */
class ReceiptCategorizationStore(dataDirectory: File) {
    private val file = File(dataDirectory, "receipt-categorization.json")

    private fun read() = if (file.isFile) Json.parseToJsonElement(file.readText()).jsonObject else buildJsonObject { }

    fun rules(): List<ReceiptCategoryRule> = read()["rules"]?.jsonArray.orEmpty().map {
        val o = it.jsonObject
        ReceiptCategoryRule(o["merchant"]?.jsonPrimitive?.contentOrNull, o["contains"]?.jsonPrimitive?.contentOrNull, o.getValue("budgetItemId").jsonPrimitive.long)
    }

    fun dictionary(): List<ReceiptDictionaryEntry> = read()["dictionary"]?.jsonArray.orEmpty().map {
        val o = it.jsonObject
        ReceiptDictionaryEntry(o.getValue("text").jsonPrimitive.content, o.getValue("budgetItemId").jsonPrimitive.long)
    }

    fun builtInDictionary(): List<BuiltInReceiptDictionaryEntry> {
        val overrides = read()["builtInDictionary"]?.jsonObject.orEmpty()
        return SerbianReceiptDictionary.vocabulary.map { (text, meaning) ->
            BuiltInReceiptDictionaryEntry(text, meaning, if (text in overrides) overrides.getValue(text).jsonPrimitive.contentOrNull else meaning)
        }
    }

    /** Set a built-in phrase's meaning, or disable it with null. */
    fun setBuiltInDictionaryEntry(text: String, meaning: String?) {
        require(text in SerbianReceiptDictionary.vocabulary)
        require(meaning == null || meaning.isNotBlank())
        val current = read()
        val overrides = current["builtInDictionary"]?.jsonObject.orEmpty()
        writeObject(buildJsonObject {
            current.forEach { (key, value) -> if (key != "builtInDictionary") put(key, value) }
            put("builtInDictionary", buildJsonObject {
                overrides.forEach { (key, value) -> if (key != text) put(key, value) }
                put(text, meaning)
            })
        })
    }

    /** Restore the original meaning of a built-in phrase. */
    fun resetBuiltInDictionaryEntry(text: String) {
        require(text in SerbianReceiptDictionary.vocabulary)
        val current = read()
        val overrides = current["builtInDictionary"]?.jsonObject.orEmpty()
        writeObject(buildJsonObject {
            current.forEach { (key, value) -> if (key != "builtInDictionary") put(key, value) }
            put("builtInDictionary", buildJsonObject { overrides.forEach { (key, value) -> if (key != text) put(key, value) } })
        })
    }

    fun replaceRules(rules: List<ReceiptCategoryRule>) {
        require(rules.all { (it.merchant == null || key(it.merchant).isNotEmpty()) && (it.contains == null || key(it.contains).isNotEmpty()) && (it.merchant != null || it.contains != null) })
        write(rules, dictionary())
    }

    fun replaceDictionary(entries: List<ReceiptDictionaryEntry>) {
        require(entries.all { key(it.text).isNotEmpty() })
        write(rules(), entries)
    }

    private fun write(rules: List<ReceiptCategoryRule>, entries: List<ReceiptDictionaryEntry>) {
        val json = buildJsonObject {
            read().forEach { (key, value) -> if (key != "rules" && key != "dictionary") put(key, value) }
            put("rules", JsonArray(rules.map { r -> buildJsonObject { put("merchant", r.merchant); put("contains", r.contains); put("budgetItemId", r.budgetItemId) } }))
            put("dictionary", JsonArray(entries.map { e -> buildJsonObject { put("text", e.text); put("budgetItemId", e.budgetItemId) } }))
        }
        writeObject(json)
    }

    private fun writeObject(json: kotlinx.serialization.json.JsonObject) {
        check(file.parentFile.isDirectory || file.parentFile.mkdirs() || file.parentFile.isDirectory)
        val tmp = Files.createTempFile(file.parentFile.toPath(), "receipt-categorization-", ".tmp")
        try {
            Files.writeString(tmp, json.toString())
            Files.move(tmp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    internal fun rule(text: String, merchant: String?, dataset: Dataset): Long? = rules().firstOrNull {
        activeExpenseItem(dataset, it.budgetItemId) &&
            (it.merchant == null || key(it.merchant) == key(merchant.orEmpty())) &&
            (it.contains == null || key(text).contains(key(it.contains)))
    }?.budgetItemId

    internal fun dictionaryHint(text: String, dataset: Dataset): Long? = dictionaryGuess(text, dataset)?.budgetItemId

    /**
     * What the dictionaries alone suggest for [text] — no rules, no learning. The person's own
     * entry first; else the built-in vocabulary, and within it whatever the journal already says
     * about such a product ([basis] `journal`), else the group or the exact name the meaning
     * resolves to, and, last, the generic «Продукты». `null` when nothing applies, or two things do.
     */
    internal fun dictionaryGuess(text: String, dataset: Dataset, journal: JournalEvidence? = null): ReceiptGuess? {
        val mine = dictionary().filter { activeExpenseItem(dataset, it.budgetItemId) && key(text).contains(key(it.text)) }
            .map { it.budgetItemId }.distinct()
        if (mine.isNotEmpty()) return mine.singleOrNull()?.let { ReceiptGuess(it, "dictionary", OWN_ENTRY, 0) }
        val builtIn = builtInDictionary().mapNotNull { entry -> entry.meaning?.let { entry.text to it.trim().lowercase(java.util.Locale.ROOT) } }.toMap()
        val phrases = SerbianReceiptDictionary.phrases(text, builtIn)
        // The journal speaks first — and settles words that point two ways («Burek meso» is pastry
        // and meat) when the person plainly files such lines under one item.
        journal?.answer(phrases.map { it.first })?.let { return ReceiptGuess(it.itemId, "journal", it.share, it.rows) }
        val meaning = phrases.map { it.second }.toSet().singleOrNull() ?: return null
        // A meaning the person changed is theirs exactly: it does not fall back to the generic item.
        val overridden = phrases.any { (phrase, value) -> SerbianReceiptDictionary.vocabulary[phrase] != value }
        val item = SerbianReceiptDictionary.resolve(meaning, dataset, allowGeneric = meaning != "бытовая химия" && !overridden) ?: return null
        val generic = item.name?.trim()?.equals("продукты", ignoreCase = true) == true
        return ReceiptGuess(item.id, "dictionary", if (generic) GENERIC else BUILT_IN, 0)
    }

    private fun key(value: String) = SerbianReceiptDictionary.key(value)
}

/** A suggestion without evidence of its own for this very text: where it comes from and how far to trust it. */
internal data class ReceiptGuess(val budgetItemId: Long, val basis: String, val confidence: Double, val evidence: Int)

/*
 * How far a guess is trusted. The built-in vocabulary matches names, not the person's habits: it
 * is a starting point, kept under the 0.7 that lets a hint apply by itself. An entry the person
 * wrote is nearly a rule; the generic «Продукты» is only better than nothing.
 */
private const val OWN_ENTRY = 0.9
private const val BUILT_IN = 0.6
private const val GENERIC = 0.5

/**
 * One hint per receipt line: the person's rule; else what they chose before for this or a similar
 * line (the learning layer); else what the dictionaries say — [ReceiptGuess]. The learning layer
 * and the dictionaries are compared by confidence, so a weak learning (one line in two) gives way
 * to a dictionary entry the person wrote themselves, and a guess by name never silences a habit.
 */
internal fun categorizationHints(texts: List<String>, merchant: String?, dataset: Dataset, directory: File): List<ReceiptHint> {
    val store = ReceiptCategorizationStore(directory)
    val learned = ReceiptLearningStore(directory).hints(texts, merchant, dataset)
    val journal = JournalEvidence(dataset)
    return texts.mapIndexed { i, text ->
        val rule = store.rule(text, merchant, dataset)
        if (rule != null) {
            ReceiptHint(text, rule, dataset.budgetItem(rule)?.name, budgetPath(dataset, rule), 0, 1.0, "rule", null)
        } else {
            val learning = learned[i]
            val guess = store.dictionaryGuess(text, dataset, journal)
            val guessWins = guess != null && learning.budgetItemId != guess.budgetItemId && learning.confidence < guess.confidence
            if (guessWins) {
                ReceiptHint(
                    text, guess!!.budgetItemId, dataset.budgetItem(guess.budgetItemId)?.name, budgetPath(dataset, guess.budgetItemId),
                    guess.evidence, guess.confidence, guess.basis, learning.oftenCorrectedFrom,
                )
            } else {
                learning
            }
        }
    }
}