// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.core

/**
 * ISO 4217 codes of the currencies a household is likely to meet, with the English, Russian, and
 * Serbian names people give them in the Currencies dictionary. Used to fill `Currency.CB_ID` when
 * a currency is added without a code — the code is what a rate source identifies the currency by
 * (FR-R12), so a currency without one silently gets no rates.
 *
 * Deliberately not exhaustive, and never authoritative: a name that is not here simply yields no
 * suggestion, and a three-letter Latin name is taken as a code of its own.
 */
object CurrencyCatalog {
    private val namesByCode: Map<String, List<String>> =
        mapOf(
            "RUB" to
                listOf("рубль", "российский рубль", "рубли", "ruble", "rouble", "russian ruble", "рубља", "руски рубљ"),
            "USD" to listOf("доллар", "доллар сша", "доллары", "dollar", "us dollar", "долар", "амерички долар"),
            "EUR" to listOf("евро", "euro", "evro"),
            "RSD" to listOf("сербский динар", "динар", "serbian dinar", "dinar", "српски динар"),
            "GBP" to listOf("фунт стерлингов", "фунт", "британский фунт", "pound", "british pound", "фунта"),
            "CHF" to listOf("швейцарский франк", "франк", "swiss franc", "franc", "швајцарски франак", "франак"),
            "CNY" to listOf("юань", "китайский юань", "yuan", "chinese yuan", "јуан"),
            "JPY" to listOf("иена", "йена", "японская иена", "японская йена", "yen", "japanese yen", "јен"),
            "UAH" to listOf("гривна", "украинская гривна", "hryvnia", "хривња"),
            "BYN" to listOf("белорусский рубль", "belarusian ruble", "белоруска рубља"),
            "KZT" to listOf("тенге", "казахстанский тенге", "tenge"),
            "TRY" to listOf("турецкая лира", "лира", "turkish lira", "lira", "турска лира"),
            "PLN" to listOf("злотый", "польский злотый", "zloty", "злот"),
            "CZK" to listOf("чешская крона", "czech koruna", "чешка круна"),
            "SEK" to listOf("шведская крона", "swedish krona", "шведска круна"),
            "NOK" to listOf("норвежская крона", "norwegian krone", "норвешка круна"),
            "DKK" to listOf("датская крона", "danish krone", "данска круна"),
            "HUF" to listOf("форинт", "венгерский форинт", "forint", "форинта"),
            "RON" to listOf("румынский лей", "romanian leu", "румунски леј"),
            "MDL" to listOf("молдавский лей", "moldovan leu", "молдавски леј"),
            "BGN" to listOf("лев", "болгарский лев", "bulgarian lev", "бугарски лев"),
            "GEL" to listOf("лари", "грузинский лари", "lari"),
            "AMD" to listOf("драм", "армянский драм", "dram"),
            "AZN" to listOf("манат", "азербайджанский манат", "manat"),
            "UZS" to listOf("сум", "узбекский сум", "som"),
            "KGS" to listOf("сом", "киргизский сом"),
            "AED" to listOf("дирхам", "дирхам оаэ", "dirham"),
            "THB" to listOf("бат", "тайский бат", "baht"),
            "VND" to listOf("донг", "вьетнамский донг", "dong"),
            "INR" to listOf("индийская рупия", "рупия", "rupee", "рупија"),
            "KRW" to listOf("вона", "южнокорейская вона", "won"),
            "CAD" to listOf("канадский доллар", "canadian dollar", "канадски долар"),
            "AUD" to listOf("австралийский доллар", "australian dollar", "аустралијски долар"),
            "ILS" to listOf("шекель", "израильский шекель", "shekel"),
            "EGP" to listOf("египетский фунт", "egyptian pound"),
            "BAM" to listOf("конвертируемая марка", "боснийская марка", "convertible mark", "конвертибилна марка"),
            "MKD" to listOf("македонский денар", "денар", "macedonian denar", "македонски денар"),
        )

    private val codeByName: Map<String, String> =
        namesByCode.flatMap { (code, names) -> names.map { it to code } }.toMap()

    private val ISO = Regex("[A-Za-z]{3}")

    private fun normalize(name: String): String =
        name
            .trim()
            .lowercase()
            .replace('ё', 'е')
            .replace(Regex("\\s+"), " ")

    /** The ISO code a currency called [name] most likely has, `null` when the name says nothing. */
    fun codeFor(name: String?): String? {
        val text = name?.trim().orEmpty()
        return when {
            text.isEmpty() -> null
            ISO.matches(text) -> text.uppercase()
            else -> codeByName[normalize(text)]
        }
    }

    /** [cbId] as entered, or the code suggested by [name] when it is blank. */
    fun codeOrSuggestion(
        name: String?,
        cbId: String?,
    ): String? = cbId?.trim()?.takeIf { it.isNotEmpty() } ?: codeFor(name)
}
