// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.storage.local

import kalita.core.Dataset
import kalita.core.DuplicateCheckMode
import kalita.core.DuplicateCheckOptions
import kalita.core.DuplicateSearch
import kalita.storage.api.DbSnapshot
import kalita.storage.api.toDataset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/**
 * Kalita's own per-database settings, in `database-settings.json` of the database's data directory
 * (dev_plan.md §9.4) — never in the `.mdb`, whose format must stay exactly what the original X-Cash
 * expects. The directory is local to the device, so a setting made on the computer is made again on
 * the phone.
 *
 * Two settings so far: the base currency, for a database where the rule «the currency without
 * rates» does not single one out ([Dataset.detectBaseCurrency]), and the duplicate control's
 * options ([DuplicateCheckOptions]) — whether every save is checked and how far amounts may drift.
 */
class DatabaseSettings(
    private val dataDirectory: File,
) {
    private val file get() = File(dataDirectory, FILE_NAME)

    private fun read(): JsonObject =
        runCatching { Json.parseToJsonElement(file.readText()).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    /** The `Currency.id` chosen as the base currency, `null` when it is left to be detected. */
    var baseCurrencyId: Long?
        get() = read()[BASE_CURRENCY]?.jsonPrimitive?.longOrNull
        set(value) {
            val next =
                JsonObject(
                    if (value == null) read() - BASE_CURRENCY else read() + (BASE_CURRENCY to JsonPrimitive(value)),
                )
            write(next)
        }

    /** The duplicate control's options; unknown stored values fall back to the defaults. */
    fun duplicateOptions(): DuplicateCheckOptions {
        val o = read()
        val mode =
            o[DUPLICATE_MODE]
                ?.jsonPrimitive
                ?.contentOrNull
                ?.let { name -> DuplicateCheckMode.entries.firstOrNull { it.name == name } }
                ?: DuplicateCheckOptions.DEFAULT.mode
        // Bounded the way the search is: a larger tolerance would make every check throw.
        val tolerance =
            o[DUPLICATE_TOLERANCE]
                ?.jsonPrimitive
                ?.contentOrNull
                ?.let { runCatching { BigDecimal(it) }.getOrNull() }
                ?.takeIf { it.signum() >= 0 && it <= DuplicateSearch.MAX_AMOUNT_TOLERANCE }
                ?: DuplicateCheckOptions.DEFAULT.amountTolerance
        val days =
            o[DUPLICATE_DAYS]
                ?.jsonPrimitive
                ?.longOrNull
                ?.toInt()
                ?.takeIf { it in 0..31 }
                ?: DuplicateCheckOptions.DEFAULT.daysWindow
        return DuplicateCheckOptions(mode, tolerance, days)
    }

    fun setDuplicateOptions(options: DuplicateCheckOptions) {
        write(
            JsonObject(
                read() +
                    (DUPLICATE_MODE to JsonPrimitive(options.mode.name)) +
                    (DUPLICATE_TOLERANCE to JsonPrimitive(options.amountTolerance.toPlainString())) +
                    (DUPLICATE_DAYS to JsonPrimitive(options.daysWindow)),
            ),
        )
    }

    /** Per-account inclusive last active dates, keyed by `Account.id` (empty when none set). */
    fun accountClosingDates(): Map<Long, LocalDate> {
        val obj = runCatching { read()[ACCOUNT_CLOSING_DATES]?.jsonObject }.getOrNull() ?: return emptyMap()
        return buildMap {
            for ((key, value) in obj) {
                parseClosingEntry(key, value.jsonPrimitive.contentOrNull)?.let { (id, date) -> put(id, date) }
            }
        }
    }

    private fun parseClosingEntry(
        key: String,
        dateStr: String?,
    ): Pair<Long, LocalDate>? =
        key.toLongOrNull()?.let { id ->
            dateStr?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { id to it }
        }

    /** Sets or clears (`closedOn == null`) the inclusive closing date for [accountId]. */
    fun setAccountClosingDate(
        accountId: Long,
        closedOn: LocalDate?,
    ) {
        val current = accountClosingDates().toMutableMap()
        if (closedOn == null) current.remove(accountId) else current[accountId] = closedOn
        val root = read()
        val next =
            if (current.isEmpty()) {
                JsonObject(root - ACCOUNT_CLOSING_DATES)
            } else {
                val encoded =
                    JsonObject(
                        current.entries.associate { (id, date) ->
                            id.toString() to
                                JsonPrimitive(date.toString())
                        },
                    )
                JsonObject(root + (ACCOUNT_CLOSING_DATES to encoded))
            }
        write(next)
    }

    private fun write(next: JsonObject) {
        dataDirectory.mkdirs()
        val temp = File(dataDirectory, "$FILE_NAME.tmp")
        temp.writeText(next.toString())
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        const val FILE_NAME = "database-settings.json"
        const val BASE_CURRENCY = "baseCurrencyId"
        const val DUPLICATE_MODE = "duplicateCheckMode"
        const val DUPLICATE_TOLERANCE = "duplicateAmountTolerance"
        const val DUPLICATE_DAYS = "duplicateDaysWindow"
        const val ACCOUNT_CLOSING_DATES = "accountClosingDates"
    }
}

/** [toDataset] with this database's own settings applied — what every shell shows and computes from. */
fun DbSnapshot.toDataset(dataDirectory: File?): Dataset =
    toDataset().let { dataset ->
        if (dataDirectory == null) {
            dataset
        } else {
            val settings = DatabaseSettings(dataDirectory)
            dataset
                .withBaseCurrency(settings.baseCurrencyId)
                .withAccountClosingDates(settings.accountClosingDates())
        }
    }
