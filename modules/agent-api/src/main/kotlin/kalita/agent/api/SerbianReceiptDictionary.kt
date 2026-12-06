// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.BudgetItem
import kalita.core.Dataset
import kalita.core.OperationKind
import java.text.Normalizer
import java.util.Locale

/** An independent, deliberately small vocabulary; a hint never modifies the dataset. */
internal object SerbianReceiptDictionary {
    val vocabulary =
        mapOf(
            "mleko" to "молоко",
            "hleb" to "хлеб",
            "hljeb" to "хлеб",
            "sir" to "сыр",
            "jaja" to "яйца",
            "brašno" to "мука",
            "šećer" to "сахар",
            "pirinač" to "рис",
            "krompir" to "картофель",
            "jabuka" to "яблоки",
            "jabuke" to "яблоки",
            "banana" to "бананы",
            "banane" to "бананы",
            "piletina" to "курица",
            "svinjetina" to "свинина",
            "junetina" to "говядина",
            "meso" to "мясо",
            "voće" to "фрукты",
            "povrće" to "овощи",
            "paradajz" to "помидоры",
            "krastavac" to "огурцы",
            "krastavci" to "огурцы",
            "jogurt" to "йогурт",
            "puter" to "масло",
            "testenina" to "макароны",
            "deterdžent" to "бытовая химия",
            "omekšivač" to "бытовая химия",
            "izbeljivač" to "бытовая химия",
            "sredstvo za čišćenje" to "бытовая химия",
            // What shop receipts name most, after the first real ones: with and without diacritics.
            "pavlaka" to "сметана",
            "pavl" to "сметана",
            "pav" to "сметана",
            "maslac" to "масло",
            "teletina" to "говядина",
            "pileći" to "курица",
            "pileci" to "курица",
            "pileće" to "курица",
            "pilece" to "курица",
            "pileća" to "курица",
            "pileca" to "курица",
            "borovnica" to "черника",
            "malina" to "малина",
            "čips" to "чипсы",
            "cips" to "чипсы",
            "kroasan" to "выпечка",
            "kroasani" to "выпечка",
            "kroazan" to "выпечка",
            "kroazani" to "выпечка",
            "burek" to "выпечка",
            "keks" to "печенье",
            "čokolada" to "шоколад",
            "čokolado" to "шоколад",
            "cokolada" to "шоколад",
        )
    private val words = Regex("""[\p{L}\p{M}\p{N}]+""")
    private val cyrillic =
        mapOf(
            'а' to "a",
            'б' to "b",
            'в' to "v",
            'г' to "g",
            'д' to "d",
            'ђ' to "đ",
            'е' to "e",
            'ж' to "ž",
            'з' to "z",
            'и' to "i",
            'ј' to "j",
            'к' to "k",
            'л' to "l",
            'љ' to "lj",
            'м' to "m",
            'н' to "n",
            'њ' to "nj",
            'о' to "o",
            'п' to "p",
            'р' to "r",
            'с' to "s",
            'т' to "t",
            'ћ' to "ć",
            'у' to "u",
            'ф' to "f",
            'х' to "h",
            'ц' to "c",
            'ч' to "č",
            'џ' to "dž",
            'ш' to "š",
        )

    /**
     * Where the person files such a product in a usual tree, tried before an item named exactly
     * like the meaning: that exact name is often a narrower thing — in the tree X-Cash ships,
     * «Молоко» is a baby-food leaf under «Детское питание», while milk from a shop goes to
     * «Молочные продукты».
     */
    private val groups =
        mapOf(
            "молоко" to "Молочные продукты",
            "йогурт" to "Молочные продукты",
            "сметана" to "Молочные продукты",
            "хлеб" to "Хлебные изделия",
            "сыр" to "Сырные изделия",
            "рис" to "Крупы",
            "картофель" to "Овощи",
            "помидоры" to "Овощи",
            "огурцы" to "Овощи",
            "овощи" to "Овощи",
            "яблоки" to "Фрукты",
            "бананы" to "Фрукты",
            "фрукты" to "Фрукты",
            "черника" to "Фрукты",
            "малина" to "Фрукты",
            "курица" to "Мясные продукты",
            "свинина" to "Мясные продукты",
            "говядина" to "Мясные продукты",
            "мясо" to "Мясные продукты",
            "макароны" to "Макаронные изделия",
            "выпечка" to "Булочки/пирожки",
            "печенье" to "Печенья, вафли, пирожные и сушки",
            "шоколад" to "Сладости",
            "бытовая химия" to "Хозтовары",
        )

    /** Returns the sole matching active expense item, or null if either meaning or item is ambiguous. */
    fun suggest(
        text: String,
        dataset: Dataset,
        entries: Map<String, String> = vocabulary,
    ): BudgetItem? {
        val matches = phrases(text, entries)
        val meaning = matches.map { it.second }.toSet().singleOrNull() ?: return null
        // A meaning the person changed is theirs exactly: it does not fall back to the generic item.
        val overridden = matches.any { (phrase, value) -> vocabulary[phrase] != value }
        return resolve(meaning, dataset, allowGeneric = meaning != "бытовая химия" && !overridden)
    }

    /**
     * The item a [meaning] names: the group the product is filed under in a usual tree, else an
     * item named exactly so, else — when [allowGeneric] — the one active «Продукты». `null` when
     * nothing is named so, or two things are.
     */
    fun resolve(
        meaning: String,
        dataset: Dataset,
        allowGeneric: Boolean,
    ): BudgetItem? {
        val grouped = groups[meaning]?.let { group -> named(dataset, group) }
        val resolved =
            when {
                grouped != null -> grouped
                else -> named(dataset, meaning) ?: if (allowGeneric) named(dataset, "продукты") else null
            }
        return resolved?.singleOrNull()
    }

    /** The entries of [entries] whose phrase occurs in [text] as whole words, in either script. */
    fun phrases(
        text: String,
        entries: Map<String, String> = vocabulary,
    ): List<Pair<String, String>> = entries.filter { (phrase, _) -> containsPhrase(tokens(text), phrase) }.toList()

    /** True when the words of [phrase] follow each other in [tokens]. */
    fun containsPhrase(
        tokens: List<String>,
        phrase: String,
    ): Boolean {
        val parts = phrase.split(' ')
        return tokens.windowed(parts.size).any { it == parts }
    }

    /** The words of [text] in lower-case Serbian Latin: digits kept, punctuation dropped. */
    fun tokens(text: String): List<String> = words.findAll(transliterate(text)).map { it.value }.toList()

    /** The active expense items named exactly [name]; `null` when there are none. */
    private fun named(
        dataset: Dataset,
        name: String,
    ): List<BudgetItem>? {
        val wanted = name.trim().lowercase(Locale.ROOT)
        return dataset.budgetItems
            .filter {
                it.name?.trim()?.lowercase(Locale.ROOT) == wanted &&
                    activeExpenseItem(dataset, it.id)
            }.takeIf { it.isNotEmpty() }
    }

    fun key(text: String): String = words.findAll(transliterate(text)).joinToString(" ") { it.value }

    private fun transliterate(text: String): String =
        buildString {
            for (char in Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(Locale.ROOT)) {
                append(cyrillic[char] ?: char.toString())
            }
        }
}

internal fun activeExpenseItem(
    dataset: Dataset,
    id: Long,
): Boolean {
    val expenseRoots =
        dataset.operationTypes
            .filter { !it.deleted && it.kind == OperationKind.Expense }
            .mapNotNull { it.budgetRootId }
            .toSet()
    val otherRoots =
        dataset.operationTypes
            .filter { !it.deleted && it.kind != OperationKind.Expense }
            .mapNotNull { it.budgetRootId }
            .toSet()
    val item = dataset.budgetItem(id)
    return if (expenseRoots.isEmpty() || item == null) {
        false
    } else {
        isEligibleExpenseItem(dataset, item, expenseRoots, otherRoots)
    }
}

private fun isEligibleExpenseItem(
    dataset: Dataset,
    item: BudgetItem,
    expenseRoots: Set<Long>,
    otherRoots: Set<Long>,
): Boolean {
    val visited = mutableSetOf<Long>()
    var current: BudgetItem? = item
    var expense = false
    var other = false
    var valid = true
    while (current != null && valid) {
        if (current.deleted || !visited.add(current.id)) {
            valid = false
        } else {
            if (current.id in expenseRoots) expense = true
            if (current.id in otherRoots) other = true
            current =
                current.parentId?.let { parent ->
                    val resolved = dataset.budgetItem(parent)
                    if (resolved == null) valid = false
                    resolved
                }
        }
    }
    return valid && expense && !other
}
