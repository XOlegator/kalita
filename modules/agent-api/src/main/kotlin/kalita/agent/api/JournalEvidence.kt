// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.Dataset

/**
 * The journal's answer for a product word: the item its rows favour, that item's share of the votes,
 * and how many rows.
 */
internal data class JournalAnswer(
    val itemId: Long,
    val share: Double,
    val rows: Int,
)

/**
 * What the journal itself says about a product word, built once per request from the live expense
 * rows that have a comment and a budget item. A comment names its lines — «Idea: PAVLAKA …;
 * JOGURT …» — and a word that opens one of them («MLEKO SVEZE 2.8%», «Sv.mleko Moja Kravica») is
 * the product itself: a whole vote. A word that is merely mentioned («KREKER TUC SIR») is worth a
 * quarter of one. Only a clear favourite counts ([answer]), so a handful of passing mentions never
 * outweighs the person's visible habit — and a word the journal has nothing to say about is left
 * to the dictionaries.
 */
internal class JournalEvidence(
    dataset: Dataset,
) {
    private class Line(
        val tokens: List<String>,
        val itemId: Long,
    )

    private class Hit(
        val line: Int,
        val position: Int,
    )

    private val lines = ArrayList<Line>()

    /** First word of every phrase → where it opens a line's tokens. */
    private val byWord = HashMap<String, ArrayList<Hit>>()

    init {
        val active =
            dataset.budgetItems
                .filter { activeExpenseItem(dataset, it.id) }
                .map { it.id }
                .toHashSet()
        for (op in dataset.operations) {
            val item = op.budgetItemId
            val comment = op.comment?.takeIf { it.isNotBlank() }
            val eligible = !op.deleted && item != null && item in active
            if (eligible && comment != null) {
                indexComment(comment, item)
            }
        }
    }

    private fun indexComment(
        comment: String,
        item: Long,
    ) {
        for (text in commentLines(comment)) {
            val tokens = SerbianReceiptDictionary.tokens(text)
            if (tokens.isEmpty()) continue
            val index = lines.size
            lines += Line(tokens, item)
            tokens.forEachIndexed { position, word ->
                byWord.getOrPut(word) { ArrayList() }.add(Hit(index, position))
            }
        }
    }

    /**
     * The item the journal files rows that name any of [phrases] under — when it clearly does:
     * at least [STRONG_WEIGHT] votes (two lines that are the product itself) and at least
     * [STRONG_SHARE] of them. `null` otherwise, also when a phrase does not occur at all.
     */
    fun answer(phrases: List<String>): JournalAnswer? {
        // One line, one vote — whichever of the phrases names the product best in it.
        val votes = HashMap<Int, Double>()
        for (phrase in phrases) {
            val parts = phrase.split(' ')
            for (hit in byWord[parts.first()].orEmpty()) {
                val tokens = lines[hit.line].tokens
                val tail = hit.position + parts.size
                if (tail > tokens.size || (0 until parts.size).any { tokens[hit.position + it] != parts[it] }) continue
                // A product word within the first two words of a line names the product; later, it is a detail.
                votes[hit.line] = maxOf(votes[hit.line] ?: 0.0, if (hit.position < HEAD) WHOLE_VOTE else MENTION)
            }
        }
        val weight = HashMap<Long, Double>()
        val rows = HashMap<Long, Int>()
        votes.forEach { (line, vote) ->
            val item = lines[line].itemId
            weight.merge(item, vote, Double::plus)
            rows.merge(item, 1, Int::plus)
        }
        if (weight.isEmpty()) return null
        val total = weight.values.sum()
        val best = weight.maxBy { it.value }
        val share = best.value / total
        return if (total >= STRONG_WEIGHT &&
            share >= STRONG_SHARE
        ) {
            JournalAnswer(best.key, share, rows.getValue(best.key))
        } else {
            null
        }
    }

    /**
     * The lines a comment names: the text after «Магазин:», split at «;», without the translation
     * in brackets («Burek meso (бурек с мясом)») — it is the same line said twice.
     */
    private fun commentLines(comment: String): List<String> =
        gloss
            .replace(comment.substringAfter(':', comment), " ")
            .split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private companion object {
        val gloss = Regex("\\([^)]*\\)")
        const val HEAD = 2
        const val WHOLE_VOTE = 1.0
        const val MENTION = 0.25
        const val STRONG_WEIGHT = 2.0
        const val STRONG_SHARE = 0.6
    }
}
