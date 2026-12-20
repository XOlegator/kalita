// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.int
import kalita.agent.api.AgentSession
import kalita.agent.api.CleanupCloudReceiptsTool
import kalita.agent.api.FetchCloudReceiptTool
import kalita.agent.api.ListCloudReceiptsTool
import kalita.agent.api.MarkCloudReceiptProcessedTool
import kalita.platform.NoopSecretStore
import kalita.platform.SecretStore
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.PrintStream

/** `kalita cloud-receipts` — inspect, fetch, mark processed, and clean up Nextcloud receipt photos. */
internal class CloudReceiptsCommand : CliktCommand(name = "cloud-receipts") {
    override fun run() = Unit
}

internal class CloudReceiptsListCommand(
    private val out: PrintStream,
    private val err: PrintStream,
    private val secretStore: SecretStore = NoopSecretStore,
) : CliktCommand(name = "list") {
    private val dbPath by option("--db").required()
    private val includeProcessed by option("--include-processed").flag()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result =
            AgentSession.open(file, secretStore = secretStore).use { session ->
                ListCloudReceiptsTool(session).execute(includeProcessed)
            }
        printResult(result, asJson, out) { r ->
            val pending = r["pending"]?.jsonArray.orEmpty()
            val processed = r["processed"]?.jsonArray.orEmpty()
            if (pending.isEmpty() && processed.isEmpty()) {
                "No cloud receipts."
            } else {
                buildString {
                    pending.forEach { el ->
                        val o = el.jsonObject
                        val id = o["groupId"]?.jsonPrimitive?.content.orEmpty()
                        val frames = o["pages"]?.jsonArray?.size ?: 0
                        appendLine("PENDING  $id ($frames frames)")
                    }
                    processed.forEach { el ->
                        val o = el.jsonObject
                        val id = o["groupId"]?.jsonPrimitive?.content.orEmpty()
                        appendLine("PROCESSED $id")
                    }
                }.trimEnd()
            }
        }
        throw ProgramResult(exitCodeFor(result))
    }
}

internal class CloudReceiptsFetchCommand(
    private val out: PrintStream,
    private val err: PrintStream,
    private val secretStore: SecretStore = NoopSecretStore,
) : CliktCommand(name = "fetch") {
    private val groupId by argument()
    private val dbPath by option("--db").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result =
            AgentSession.open(file, secretStore = secretStore).use { session ->
                FetchCloudReceiptTool(session).execute(groupId)
            }
        printResult(result, asJson, out) { r ->
            val paths = r["files"]?.jsonArray?.joinToString("\n") { it.jsonPrimitive.content }.orEmpty()
            if (paths.isBlank()) r["error"]?.jsonPrimitive?.content ?: "No files downloaded." else paths
        }
        throw ProgramResult(exitCodeFor(result))
    }
}

internal class CloudReceiptsMarkProcessedCommand(
    private val out: PrintStream,
    private val err: PrintStream,
    private val secretStore: SecretStore = NoopSecretStore,
) : CliktCommand(name = "mark-processed") {
    private val groupId by argument()
    private val dbPath by option("--db").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result =
            AgentSession.open(file, secretStore = secretStore).use { session ->
                MarkCloudReceiptProcessedTool(session).execute(groupId)
            }
        printResult(result, asJson, out) { r ->
            val ok = r.ok()
            val action = r["action"]?.jsonPrimitive?.content.orEmpty()
            val policy = r["retentionPolicy"]?.jsonPrimitive?.content.orEmpty()
            if (ok) "Processed $groupId ($action · $policy)." else r["error"]?.jsonPrimitive?.content ?: "Failed."
        }
        throw ProgramResult(exitCodeFor(result))
    }
}

internal class CloudReceiptsCleanupCommand(
    private val out: PrintStream,
    private val err: PrintStream,
    private val secretStore: SecretStore = NoopSecretStore,
) : CliktCommand(name = "cleanup") {
    private val dbPath by option("--db").required()
    private val olderThanDays by option("--older-than-days").int()
    private val all by option("--all").flag()
    private val keepFoldersAndCache by option("--keep-empty-and-cache").flag()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result =
            AgentSession.open(file, secretStore = secretStore).use { session ->
                CleanupCloudReceiptsTool(session).execute(
                    olderThanDays = olderThanDays,
                    deleteAll = all,
                    removeEmptyFoldersAndCache = !keepFoldersAndCache,
                )
            }
        printResult(result, asJson, out) { r ->
            val count = r["deletedGroups"]?.jsonPrimitive?.intOrNull ?: 0
            "Deleted $count processed receipt groups."
        }
        throw ProgramResult(exitCodeFor(result))
    }
}

internal fun buildCloudReceiptsCommand(
    out: PrintStream,
    err: PrintStream,
    secretStore: SecretStore,
): CloudReceiptsCommand =
    CloudReceiptsCommand().subcommands(
        CloudReceiptsListCommand(out, err, secretStore),
        CloudReceiptsFetchCommand(out, err, secretStore),
        CloudReceiptsMarkProcessedCommand(out, err, secretStore),
        CloudReceiptsCleanupCommand(out, err, secretStore),
    )
