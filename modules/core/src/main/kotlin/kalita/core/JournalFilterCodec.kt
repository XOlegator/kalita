// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeParseException

// Missing keys and malformed numbers or dates surface as distinct runtime exceptions;
// normalize them to IllegalArgumentException.
internal inline fun <T> decodingFilterJson(block: () -> T): T =
    try {
        block()
    } catch (e: IllegalArgumentException) {
        throw e
    } catch (e: IllegalStateException) {
        throw IllegalArgumentException(e.message, e)
    } catch (e: NoSuchElementException) {
        throw IllegalArgumentException(e.message, e)
    } catch (e: DateTimeParseException) {
        throw IllegalArgumentException(e.message, e)
    }

internal fun encodeFilterCondition(c: FilterCondition): JsonObject =
    buildJsonObject {
        when (c) {
            is DateCondition -> {
                put("kind", "date")
                put("intervals", JsonArray(c.intervals.map(::encodeInterval)))
            }
            is RefCondition -> {
                put("kind", "ref")
                put("field", c.field.name)
                put("ids", JsonArray(c.ids.sorted().map(::JsonPrimitive)))
                if (c.withDescendants) put("withDescendants", true)
            }
            is AmountCondition -> {
                put("kind", "amount")
                put("min", c.min?.toPlainString())
                put("max", c.max?.toPlainString())
            }
            is TextCondition -> {
                put("kind", "text")
                put("field", c.field.name)
                put("substring", c.substring)
            }
        }
        if (c.includeEmpty) put("includeEmpty", true)
        if (c.inverted) put("inverted", true)
    }

internal fun decodeFilterCondition(o: JsonObject): FilterCondition {
    val empty = o.flag("includeEmpty")
    val inverted = o.flag("inverted")
    return when (val kind = o.str("kind")) {
        "date" -> DateCondition(o.req("intervals").jsonArray.map { decodeInterval(it.jsonObject) }, empty, inverted)
        "ref" ->
            RefCondition(
                RefField.valueOf(o.str("field")),
                o.req("ids").jsonArray.mapTo(LinkedHashSet()) { it.jsonPrimitive.long },
                o.flag("withDescendants"),
                empty,
                inverted,
            )
        "amount" ->
            AmountCondition(
                o.optStr("min")?.let(::BigDecimal),
                o.optStr("max")?.let(::BigDecimal),
                empty,
                inverted,
            )
        "text" -> TextCondition(TextField.valueOf(o.str("field")), o.str("substring"), empty, inverted)
        else -> throw IllegalArgumentException("unknown filter condition kind '$kind'")
    }
}

private fun encodeInterval(i: DateInterval): JsonObject =
    buildJsonObject {
        put("from", encodeBound(i.from))
        put("to", encodeBound(i.to))
    }

private fun decodeInterval(o: JsonObject) = DateInterval(decodeBound(o["from"]), decodeBound(o["to"]))

private fun encodeBound(b: DateBound?): JsonElement =
    when (b) {
        null -> JsonNull
        is DateBound.Fixed -> buildJsonObject { put("fixed", b.date.toString()) }
        is DateBound.Relative -> buildJsonObject { put("relative", b.anchor.name) }
    }

private fun decodeBound(e: JsonElement?): DateBound? =
    if (e == null || e is JsonNull) {
        null
    } else {
        val o = e.jsonObject
        o.optStr("fixed")?.let { DateBound.Fixed(LocalDate.parse(it)) }
            ?: o.optStr("relative")?.let { DateBound.Relative(DateAnchor.valueOf(it)) }
            ?: throw IllegalArgumentException("date bound needs 'fixed' or 'relative': $o")
    }

internal fun JsonObject.req(key: String): JsonElement =
    get(key) ?: throw IllegalArgumentException("missing '$key' in $this")

internal fun JsonObject.str(key: String): String = req(key).jsonPrimitive.content

internal fun JsonObject.optStr(key: String): String? = get(key)?.takeUnless { it is JsonNull }?.jsonPrimitive?.content

internal fun JsonObject.flag(key: String): Boolean = get(key)?.jsonPrimitive?.boolean ?: false
