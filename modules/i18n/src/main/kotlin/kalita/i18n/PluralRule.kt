// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

/** Selects the Gettext plural slot index (`0 .. nplurals-1`) for a count `n`. */
fun interface PluralSelector {
    fun select(n: Int): Int
}

/** Parsed `Plural-Forms` specification. */
data class PluralRuleSpec(
    val nplurals: Int,
    val selector: PluralSelector,
)

/**
 * Parses and safely evaluates GNU Gettext `Plural-Forms` C expressions
 * (for example, `nplurals=3; plural=(n%10==1 && n%100!=11 ? 0 : ...);`)
 * without reflection or script engines, with CLDR defaults per language code.
 */
object PluralForms {
    private val NPLURALS_REGEX = Regex("""nplurals\s*=\s*(\d+)""")
    private val PLURAL_EXPR_REGEX = Regex("""plural\s*=\s*([^;]+)""")

    private const val THREE_PLURALS = 3
    private const val MOD_TEN = 10
    private const val MOD_HUNDRED = 100
    private const val ELEVEN = 11
    private const val PAUCAL_MAX = 4
    private const val TEEN_MIN = 12
    private const val TEEN_MAX = 14

    private val ONE_FORM_CODES = setOf("ja", "zh", "ko", "vi", "th", "id", "ms", "tr")
    private val FRENCH_LIKE_CODES = setOf("fr", "pt-br", "hy", "hi")
    private val EAST_SLAVIC_CODES = setOf("ru", "uk", "be", "sr", "sr-latn", "bs", "hr")
    private val WEST_SLAVIC_CODES = setOf("cs", "sk")

    /** Parses [header], falling back to [defaultForLanguage] if absent or malformed. */
    fun parseHeader(
        header: String?,
        languageCode: String? = null,
    ): PluralRuleSpec {
        val fallback = defaultForLanguage(languageCode)
        val raw = header?.trim()?.takeIf { it.isNotEmpty() } ?: return fallback
        val nplurals =
            NPLURALS_REGEX
                .find(raw)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
        val exprText =
            PLURAL_EXPR_REGEX
                .find(raw)
                ?.groupValues
                ?.get(1)
                ?.trim()
        return if (nplurals == null || nplurals < 1 || exprText == null) {
            fallback
        } else {
            runCatching {
                val compiled = PluralExprCompiler(exprText).compile()
                PluralRuleSpec(nplurals) { n ->
                    compiled.eval(n.coerceAtLeast(0)).coerceIn(0, nplurals - 1)
                }
            }.getOrElse { fallback }
        }
    }

    /** Returns standard CLDR plural selection rules for common language codes. */
    fun defaultForLanguage(languageCode: String?): PluralRuleSpec {
        val normalized =
            languageCode
                ?.trim()
                ?.lowercase()
                ?.replace('_', '-')
                .orEmpty()
        val base = normalized.substringBefore('-')
        return when {
            normalized in EAST_SLAVIC_CODES || base in EAST_SLAVIC_CODES -> slavicSpec()
            base == "pl" -> polishSpec()
            base in WEST_SLAVIC_CODES -> westSlavicSpec()
            normalized in FRENCH_LIKE_CODES || base in FRENCH_LIKE_CODES ->
                PluralRuleSpec(2) { n -> if (n > 1) 1 else 0 }
            base in ONE_FORM_CODES -> PluralRuleSpec(1) { 0 }
            else -> PluralRuleSpec(2) { n -> if (n != 1) 1 else 0 }
        }
    }

    private fun slavicSpec(): PluralRuleSpec =
        PluralRuleSpec(THREE_PLURALS) { n ->
            val abs = n.coerceAtLeast(0)
            val m10 = abs % MOD_TEN
            val m100 = abs % MOD_HUNDRED
            when {
                m10 == 1 && m100 != ELEVEN -> 0
                m10 in 2..PAUCAL_MAX && m100 !in TEEN_MIN..TEEN_MAX -> 1
                else -> 2
            }
        }

    private fun polishSpec(): PluralRuleSpec =
        PluralRuleSpec(THREE_PLURALS) { n ->
            val abs = n.coerceAtLeast(0)
            val m10 = abs % MOD_TEN
            val m100 = abs % MOD_HUNDRED
            when {
                abs == 1 -> 0
                m10 in 2..PAUCAL_MAX && m100 !in TEEN_MIN..TEEN_MAX -> 1
                else -> 2
            }
        }

    private fun westSlavicSpec(): PluralRuleSpec =
        PluralRuleSpec(THREE_PLURALS) { n ->
            when {
                n == 1 -> 0
                n in 2..PAUCAL_MAX -> 1
                else -> 2
            }
        }
}
