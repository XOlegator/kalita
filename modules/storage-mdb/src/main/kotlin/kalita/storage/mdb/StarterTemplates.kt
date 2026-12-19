// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.storage.mdb

/** Starter content mode when creating a brand-new `Data.mdb`. */
enum class NewDatabaseTemplate {
    /** System operation types, root budget branches, and base currency only (no sample accounts or items). */
    CLEAN,

    /** Starter currencies, accounts, and a localized budget tree modeled on X-Cash. */
    RECOMMENDED,
}

/** One currency definition inside a localized starter template. */
data class StarterCurrency(
    val name: String,
    val code: String?,
    val isBase: Boolean,
)

/** One starter budget item path (`parentName == null` means direct child of the branch root). */
data class StarterBudgetItem(
    val branchSign: Long,
    val name: String,
    val parentName: String?,
)

/** Full localized starter dataset parsed from `starter-templates.tsv`. */
data class StarterTemplatePack(
    val languageCode: String,
    val typeNames: Map<Long, String>,
    val currencies: List<StarterCurrency>,
    val accounts: List<String>,
    val budgetItems: List<StarterBudgetItem>,
) {
    /** Top-level income item names for UI preview. */
    fun topIncomeItems(): List<String> =
        budgetItems.filter { it.branchSign == 1L && it.parentName == null }.map { it.name }

    /** Top-level expense item names for UI preview. */
    fun topExpenseItems(): List<String> =
        budgetItems.filter { it.branchSign == -1L && it.parentName == null }.map { it.name }

    /** Localized name of the transfer branch (`PlusMinus == 0`). */
    fun transferTypeName(): String = typeNames[0L].orEmpty()
}

/** Loads and resolves localized starter packs from classpath `starter-templates.tsv` (fallback: `en`). */
object StarterTemplates {
    private const val RESOURCE_NAME = "starter-templates.tsv"
    private const val FALLBACK_LANGUAGE = "en"
    private const val CURRENCY_PARTS = 4
    private const val ITEM_PARTS = 3

    private val packs: Map<String, StarterTemplatePack> by lazy { loadPacks() }

    /** Returns the starter pack matching [languageCode], or English for unknown/external languages. */
    fun forLanguage(languageCode: String): StarterTemplatePack {
        val normalized = normalizeCode(languageCode)
        val exact = packs[normalized]
        val base = normalized.substringBefore('-')
        return exact ?: packs[base] ?: packs.getValue(FALLBACK_LANGUAGE)
    }

    /** Returns all built-in starter pack language codes. */
    fun supportedLanguages(): Set<String> = packs.keys

    private fun normalizeCode(raw: String): String {
        val cleaned = raw.trim().replace('_', '-')
        val parts = cleaned.split('-').filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> FALLBACK_LANGUAGE
            parts.size >= 2 && parts[0].equals("sr", ignoreCase = true) && parts[1].equals("latn", ignoreCase = true) ->
                "sr-Latn"
            else -> parts[0].lowercase()
        }
    }

    private fun loadPacks(): Map<String, StarterTemplatePack> {
        val stream =
            StarterTemplates::class.java.getResourceAsStream(RESOURCE_NAME)
                ?: error("$RESOURCE_NAME is missing from classpath")
        val builders = LinkedHashMap<String, PackBuilder>()
        var current: PackBuilder? = null
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (line.isBlank() || line.startsWith("#")) continue
                val parts = line.split('\t')
                when (parts[0]) {
                    "LANG" -> current = builders.getOrPut(parts[1]) { PackBuilder(parts[1]) }
                    "TYPE" -> current?.typeNames?.put(parts[1].toLong(), parts[2])
                    "CURRENCY" -> parseCurrency(parts, current)
                    "ACCOUNT" -> current?.accounts?.add(parts[1])
                    "ITEM" -> parseItem(parts, current)
                }
            }
        }
        return builders.mapValues { it.value.build() }
    }

    private fun parseCurrency(
        parts: List<String>,
        target: PackBuilder?,
    ) {
        if (target == null || parts.size < CURRENCY_PARTS) return
        val isBase = parts[1] == "1"
        val code = parts[3].trim().takeIf { it.isNotEmpty() }
        target.currencies += StarterCurrency(name = parts[2], code = code, isBase = isBase)
    }

    private fun parseItem(
        parts: List<String>,
        target: PackBuilder?,
    ) {
        if (target == null || parts.size < ITEM_PARTS) return
        val sign = parts[1].toLong()
        val rawPath = parts[2]
        val slash = rawPath.indexOf('/')
        val item =
            if (slash < 0) {
                StarterBudgetItem(branchSign = sign, name = rawPath, parentName = null)
            } else {
                StarterBudgetItem(
                    branchSign = sign,
                    name = rawPath.substring(slash + 1),
                    parentName = rawPath.substring(0, slash),
                )
            }
        target.budgetItems += item
    }

    private class PackBuilder(
        val code: String,
    ) {
        val typeNames = LinkedHashMap<Long, String>()
        val currencies = mutableListOf<StarterCurrency>()
        val accounts = mutableListOf<String>()
        val budgetItems = mutableListOf<StarterBudgetItem>()

        fun build(): StarterTemplatePack =
            StarterTemplatePack(
                languageCode = code,
                typeNames = typeNames.toMap(),
                currencies = currencies.toList(),
                accounts = accounts.toList(),
                budgetItems = budgetItems.toList(),
            )
    }
}
