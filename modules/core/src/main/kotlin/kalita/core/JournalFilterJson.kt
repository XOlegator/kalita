// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * JSON form of a [JournalFilter] and a journal sort — what saved filters (FR-28) and the journal's
 * remembered state (FR-42) store in Kalita's settings. Enum values are written by name, amounts as
 * decimal strings, dates as ISO `yyyy-MM-dd`; flags left at `false` are omitted.
 *
 * Decoding throws [IllegalArgumentException] on anything it does not recognise, including a newer
 * [VERSION] — the caller decides whether to drop such a setting or keep it untouched.
 */
object JournalFilterJson {
    const val VERSION = 1

    fun encode(filter: JournalFilter): JsonObject =
        buildJsonObject {
            put("version", VERSION)
            put("conditions", JsonArray(filter.conditions.map(::encodeFilterCondition)))
        }

    fun decode(o: JsonObject): JournalFilter =
        decodingFilterJson {
            val version = o.req("version").jsonPrimitive.int
            require(version == VERSION) { "unsupported filter version $version" }
            JournalFilter(o.req("conditions").jsonArray.map { decodeFilterCondition(it.jsonObject) })
        }

    fun encodeToString(filter: JournalFilter): String = encode(filter).toString()

    fun decodeFromString(text: String): JournalFilter = decode(Json.parseToJsonElement(text).jsonObject)

    fun encodeSort(sort: List<SortKey>): JsonArray =
        JsonArray(
            sort.map { key ->
                buildJsonObject {
                    put("column", key.column.name)
                    if (key.descending) put("descending", true)
                }
            },
        )

    fun decodeSort(a: JsonArray): List<SortKey> =
        decodingFilterJson {
            a.map {
                val o = it.jsonObject
                SortKey(JournalColumn.valueOf(o.str("column")), o.flag("descending"))
            }
        }
}
