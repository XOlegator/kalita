// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import com.github.ajalt.clikt.core.ProgramResult
import kalita.agent.api.AgentConnectionStore
import kalita.agent.api.ResolveKind
import kalita.agent.api.ResolveTool
import kalita.agent.api.WriteLimits
import kalita.agent.api.WriteMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.File
import java.io.PrintStream
import java.math.BigDecimal

private val PRETTY_JSON = Json { prettyPrint = true }

internal fun prettyJson(element: JsonElement): String = PRETTY_JSON.encodeToString(JsonElement.serializer(), element)

/** `--db <path>`: validated here, never by Clikt — a usage error (exit 2) either way. */
internal fun requireDbFile(
    path: String,
    err: PrintStream,
): File? {
    val file = File(path)
    if (!file.isFile) {
        err.println("no such database: $path")
        return null
    }
    return file
}

/**
 * Stable exit codes (per the CLI's own contract, not dev_plan.md's prose): `0` success, `1`
 * business-logic failure (an explicit `"ok": false`, or a non-empty `"rejected"` list from
 * `add_operations`'s per-draft limit check), `2` usage errors are thrown directly as
 * [ProgramResult] from option/file validation and never reach this function.
 */
internal fun exitCodeFor(result: JsonObject): Int {
    val ok = result["ok"]?.jsonPrimitive?.booleanOrNull ?: true
    val rejected = result["rejected"]?.jsonArray
    return if (!ok || !rejected.isNullOrEmpty()) 1 else 0
}

/** Prints [result] as pretty JSON, or [human]'s rendering of it — this CLI is primarily for
 * agents, so the non-JSON path only needs to be a short, honest summary, not a polished table. */
internal fun printResult(
    result: JsonObject,
    asJson: Boolean,
    out: PrintStream,
    human: (JsonObject) -> String,
) {
    if (asJson) out.println(prettyJson(result)) else out.println(human(result))
}

internal class CliOutput(
    val asJson: Boolean,
    val out: PrintStream,
    val err: PrintStream,
)

/**
 * Resolves one `NAME` argument to an id via [ResolveTool] (dev_plan.md §12.17's own worked
 * example): exact match wins outright; otherwise a lone candidate is accepted; anything else
 * (nothing found, or more than one candidate with no clear winner) prints the candidates and exits
 * non-zero rather than guessing (FR-AG-adjacent: "никаких догадок в справочниках", §12.14).
 */
internal fun resolveIdOrExit(
    resolveTool: ResolveTool,
    query: String,
    kind: ResolveKind,
    label: String,
    output: CliOutput,
): Long {
    val result = resolveTool.execute(query, setOf(kind))
    val candidates = result.getValue("candidates").jsonArray
    val unique = uniqueWinner(candidates)
    if (unique != null) {
        return unique.jsonObject
            .getValue("id")
            .jsonPrimitive.long
    }
    printResolveFailure(label, query, candidates, output)
    throw ProgramResult(1)
}

private fun uniqueWinner(candidates: JsonArray): JsonElement? =
    when {
        candidates.isEmpty() -> null
        candidates.size == 1 -> candidates[0]
        else -> {
            val top =
                candidates[0]
                    .jsonObject
                    .getValue("confidence")
                    .jsonPrimitive.double
            val second =
                candidates[1]
                    .jsonObject
                    .getValue("confidence")
                    .jsonPrimitive.double
            if (top == 1.0 && second < 1.0) candidates[0] else null
        }
    }

internal fun printResolveFailure(
    label: String,
    query: String,
    candidates: JsonArray,
    output: CliOutput,
) {
    if (output.asJson) {
        output.out.println(
            prettyJson(
                buildJsonObject {
                    put("ok", false)
                    put("error", "ambiguous_or_not_found")
                    put("field", label)
                    put("query", query)
                    put("candidates", candidates)
                },
            ),
        )
    } else {
        output.err.println("не удалось однозначно определить $label «$query»:")
        if (candidates.isEmpty()) output.err.println("  (нет совпадений)")
        candidates.forEach { c ->
            val o = c.jsonObject
            output.err.println(
                "  ${o.getValue(
                    "name",
                ).jsonPrimitive.content} (id=${o.getValue(
                    "id",
                ).jsonPrimitive.content}, confidence=${o.getValue("confidence").jsonPrimitive.content})",
            )
        }
    }
}

internal fun JsonObject.boolOrFalse(key: String): Boolean = this[key]?.jsonPrimitive?.booleanOrNull ?: false

internal fun JsonObject.ok(): Boolean = this["ok"]?.jsonPrimitive?.boolean ?: true

internal data class AgentAccess(
    val mode: WriteMode,
    val limits: WriteLimits,
)

/**
 * Resolves what `kalita mcp` runs with (dev_plan.md §12.14/§12.15): either a named
 * [kalita.agent.api.AgentConnection] — set up once, in the desktop app's «Агенты» dialog or via
 * `kalita agent add` — or the `--mode`/`--max-amount`/`--max-daily` flags, same as before
 * connections existed. `null` means neither resolved to something usable; the caller prints
 * [agentAccessError] and exits 2. A one-shot command like `op add` has no equivalent — one CLI
 * invocation is not a persistent connection (see [buildMcpServer]'s own KDoc), so there is nothing
 * for a `--connection` flag to mean there.
 */
internal fun resolveAgentAccess(
    dataDirectory: File,
    connectionName: String?,
    modeFlag: String?,
    maxAmount: String?,
    maxDaily: String?,
): AgentAccess? =
    if (connectionName != null) {
        AgentConnectionStore(dataDirectory).find(connectionName)?.let { AgentAccess(it.mode, it.limits) }
    } else {
        parseWriteMode(modeFlag ?: "draft")?.let { writeMode ->
            AgentAccess(writeMode, WriteLimits(maxAmount?.let(::BigDecimal), maxDaily?.let(::BigDecimal)))
        }
    }

internal fun agentAccessError(
    connectionName: String?,
    modeFlag: String?,
): String =
    if (connectionName != null) {
        "no such agent connection: $connectionName (configure it with `kalita agent add`, or in the desktop app's «Агенты» dialog)"
    } else {
        "unknown --mode: $modeFlag (expected read-only|draft|write)"
    }
