// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.PrintMessage
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.eagerOption
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.long
import kalita.agent.api.AddOperationsRequest
import kalita.agent.api.AddOperationsTool
import kalita.agent.api.AgentConnection
import kalita.agent.api.AgentConnectionStore
import kalita.agent.api.AgentSession
import kalita.agent.api.ApproveInboxTool
import kalita.agent.api.DeleteOperationTool
import kalita.agent.api.DictionaryKind
import kalita.agent.api.GetBalancesTool
import kalita.agent.api.GetContextTool
import kalita.agent.api.GetSpendingSummaryTool
import kalita.agent.api.ListInboxTool
import kalita.agent.api.ListOperationsQuery
import kalita.agent.api.ListOperationsTool
import kalita.agent.api.RejectInboxTool
import kalita.agent.api.ResolveKind
import kalita.agent.api.ResolveTool
import kalita.agent.api.RestoreOperationTool
import kalita.agent.api.ToolCatalog
import kalita.agent.api.UndoChangesTool
import kalita.agent.api.UpdateOperationRequest
import kalita.agent.api.UpdateOperationTool
import kalita.agent.api.WriteLimits
import kalita.agent.api.WriteMode
import kalita.core.CurrencyCatalog
import kalita.core.OperationKind
import kalita.platform.NoopSecretStore
import kalita.platform.SecretStore
import kalita.presentation.AgentHistoryStrings
import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.PrintStream
import java.math.BigDecimal
import java.time.LocalDate

private const val DEVICE = "agent:cli"

internal class RootCommand(
    private val err: PrintStream,
) : CliktCommand(name = "kalita") {
    init {
        // `kalita --version`: the number alone on its own line, nothing else — what a person, a
        // script or an agent that only wants to know what is installed compares. (The installed
        // `kalita` is the GUI launcher too, and used to open a second window for this.) Eager, so
        // that it runs before Clikt notices no subcommand was given — [run] is never reached then.
        eagerOption(
            "-V",
            "--version",
            help = "Show the version and exit",
        ) { throw PrintMessage(KalitaVersion.current()) }
    }

    override fun run() {
        if (currentContext.invokedSubcommand == null) {
            err.println(getFormattedHelp())
            throw ProgramResult(2)
        }
    }
}

/** `kalita version`: the same number as `--version`, for the person who types it as a command. */
internal class VersionCommand(
    private val out: PrintStream,
) : CliktCommand(name = "version") {
    override fun run() {
        out.println(KalitaVersion.current())
    }
}

/** `kalita context --json [--db <path>]` (dev_plan.md §12.17). */
internal class ContextCommand(
    private val out: PrintStream,
    private val err: PrintStream,
    private val secretStore: SecretStore = NoopSecretStore,
) : CliktCommand(name = "context") {
    private val dbPath by option("--db").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result =
            AgentSession.open(file, secretStore = secretStore).use { session ->
                GetContextTool.forSession(session).execute()
            }
        printResult(result, asJson, out) { r ->
            val base =
                r["baseCurrency"]
                    ?.jsonObject
                    ?.get("name")
                    ?.jsonPrimitive
                    ?.content
            "Today: ${r.getValue("today").jsonPrimitive.content}. Default currency: ${base ?: "—"}."
        }
        throw ProgramResult(exitCodeFor(result))
    }
}

/** `kalita resolve <query> --kind account|budget-item|currency|counterparty|type --json [--db <path>]`. */
internal class ResolveCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "resolve") {
    private val query by argument()
    private val kindArg by option("--kind").required()
    private val dbPath by option("--db").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val kind = resolveKindOrExit()
        val result = AgentSession.open(file).use { session -> ResolveTool(session.dataset).execute(query, setOf(kind)) }
        printResult(result, asJson, out) { r ->
            val candidates = r.getValue("candidates").jsonArray
            if (candidates.isEmpty()) {
                "No matches found for \"$query\"."
            } else {
                candidates.joinToString("\n") { c ->
                    val o = c.jsonObject
                    "${o.getValue(
                        "name",
                    ).jsonPrimitive.content} (id=${o.getValue(
                        "id",
                    ).jsonPrimitive.content}, confidence=${o.getValue("confidence").jsonPrimitive.content})"
                }
            }
        }
        throw ProgramResult(0)
    }

    private fun resolveKindOrExit(): ResolveKind =
        parseResolveKind(kindArg) ?: run {
            err.println("unknown --kind: $kindArg")
            throw ProgramResult(2)
        }
}

internal fun parseResolveKind(s: String): ResolveKind? =
    when (s) {
        "account" -> ResolveKind.Account
        "budget-item" -> ResolveKind.BudgetItem
        "currency" -> ResolveKind.Currency
        "counterparty" -> ResolveKind.Counterparty
        "type" -> ResolveKind.OperationType
        else -> null
    }

/** `kalita op` — parent of `list`/`add`. */
internal class OpCommand : CliktCommand(name = "op") {
    override fun run() = Unit
}

/** Page size used by `--all`; [ListOperationsTool] caps a single call at 500 rows. */
private const val LIST_PAGE_SIZE = 500

/** Mirrors the CLI's own `--limit` default, so `--all` can detect an explicit override. */
private const val DEFAULT_LIST_LIMIT = 50

private const val CSV_QUOTE = '"'

/**
 * One RFC 4180 field: quoted (and quote-doubled) only when the value itself demands it.
 * The delimiter is a comma; a semicolon-friendly Excel export can convert downstream, or filter
 * tools can pick fields by name — the header is always [OP_LIST_CSV_HEADER].
 */
internal fun csvField(value: String?): String {
    if (value.isNullOrEmpty()) return ""
    val quote = CSV_QUOTE.toString()
    val needsQuoting =
        value.any { it == ',' || it == CSV_QUOTE || it == '\n' || it == '\r' } ||
            value != value.trim()
    return if (needsQuoting) quote + value.replace(quote, quote + quote) + quote else value
}

/** Column order of `kalita op list --csv` — the keys of each row of `--json` output, except the
 * currency column: it carries the ISO code ([kalita.core.CurrencyCatalog]) when the name maps to
 * one, else the name itself. */
internal const val OP_LIST_CSV_HEADER =
    "id,date,operationType,amount,currency,convertedAmount," +
        "budgetItem,counterparty,accountFrom,accountTo,comment"

/** `kalita op list [--from DATE] [--to DATE] [--category NAME] [--account NAME] [--type NAME]
 * [--currency NAME] [--text SUBSTR] [--sum] [--offset N] [--limit N] [--all] --json|--csv
 * [--db <path>]`. */
internal class OpListCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "list") {
    private val dbPath by option("--db").required()
    private val from by option("--from")
    private val to by option("--to")
    private val category by option("--category")
    private val account by option("--account")
    private val type by option("--type")
    private val currency by option("--currency")
    private val text by option("--text")
    private val sum by option("--sum").flag()
    private val offset by option("--offset").int().default(0)
    private val limit by option("--limit").int().default(DEFAULT_LIST_LIMIT)
    private val all by option("--all").flag()
    private val asJson by option("--json").flag()
    private val asCsv by option("--csv").flag()

    override fun run() {
        validateOptions()
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        AgentSession.open(file).use { session ->
            val tool = ListOperationsTool(session.dataset)
            val result = fetchPages(tool, ResolveTool(session.dataset))
            if (asCsv) {
                out.println(OP_LIST_CSV_HEADER)
                result.getValue("rows").jsonArray.forEach { row ->
                    val o = row.jsonObject
                    out.println(
                        // The currency slot is the ISO code when one exists, else the name;
                        // every other slot prints its own value verbatim (null as an empty field).
                        listOf(
                            o["id"]?.jsonPrimitive?.contentOrNull,
                            o["date"]?.jsonPrimitive?.contentOrNull,
                            o["operationType"]?.jsonPrimitive?.contentOrNull,
                            o["amount"]?.jsonPrimitive?.contentOrNull,
                            o["currencyCode"]?.jsonPrimitive?.contentOrNull
                                ?: o["currency"]?.jsonPrimitive?.contentOrNull,
                            o["convertedAmount"]?.jsonPrimitive?.contentOrNull,
                            o["budgetItem"]?.jsonPrimitive?.contentOrNull,
                            o["counterparty"]?.jsonPrimitive?.contentOrNull,
                            o["accountFrom"]?.jsonPrimitive?.contentOrNull,
                            o["accountTo"]?.jsonPrimitive?.contentOrNull,
                            o["comment"]?.jsonPrimitive?.contentOrNull,
                        ).joinToString(",") { csvField(it) },
                    )
                }
            } else {
                printResult(result, asJson, out, ::formatListResult)
            }
            throw ProgramResult(exitCodeFor(result))
        }
    }

    /** Usage errors (exit 2) are checked before the database is even touched. */
    private fun validateOptions() {
        if (asJson && asCsv) {
            err.println("options --json and --csv are mutually exclusive")
            throw ProgramResult(2)
        }
        if (all && (offset != 0 || limit != DEFAULT_LIST_LIMIT)) {
            err.println("--all cannot be combined with --offset or --limit")
            throw ProgramResult(2)
        }
    }

    /**
     * One call, or — with `--all` — every page of the selection stitched into a single result,
     * so `--json`/`--csv` see the whole range in one document (the aggregate of the first call
     * already covers all matching rows, not just the page).
     */
    private fun fetchPages(
        tool: ListOperationsTool,
        resolveTool: ResolveTool,
    ): JsonObject {
        val first = tool.execute(buildQuery(resolveTool))
        if (!all) return first
        val totalCount = first.getValue("totalCount").jsonPrimitive.int
        val rows = ArrayList<JsonElement>()
        first.getValue("rows").jsonArray.forEach(rows::add)
        var nextOffset = rows.size
        while (nextOffset < totalCount) {
            val page =
                tool.execute(
                    buildQuery(resolveTool).copy(offset = nextOffset, limit = LIST_PAGE_SIZE),
                )
            val pageRows = page.getValue("rows").jsonArray
            if (pageRows.isEmpty()) break
            pageRows.forEach(rows::add)
            nextOffset += pageRows.size
        }
        return buildJsonObject {
            put("totalCount", totalCount)
            put("offset", 0)
            put("limit", rows.size)
            put("rows", JsonArray(rows))
            put("aggregate", first.getValue("aggregate").jsonObject)
        }
    }

    private fun buildQuery(resolveTool: ResolveTool): ListOperationsQuery {
        val output = CliOutput(asJson, out, err)
        return ListOperationsQuery(
            dateFrom = from?.let(LocalDate::parse),
            dateTo = to?.let(LocalDate::parse),
            budgetItemIds =
                category
                    ?.let { setOf(resolveIdOrExit(resolveTool, it, ResolveKind.BudgetItem, "category", output)) }
                    .orEmpty(),
            accountIds =
                account
                    ?.let { setOf(resolveIdOrExit(resolveTool, it, ResolveKind.Account, "account", output)) }
                    .orEmpty(),
            currencyIds =
                currency
                    ?.let { setOf(resolveIdOrExit(resolveTool, it, ResolveKind.Currency, "currency", output)) }
                    .orEmpty(),
            typeIds =
                type
                    ?.let {
                        setOf(resolveIdOrExit(resolveTool, it, ResolveKind.OperationType, "operation type", output))
                    }.orEmpty(),
            commentSubstring = text,
            offset = offset,
            limit = limit,
        )
    }

    private fun formatListResult(r: JsonObject): String =
        buildString {
            append("Operations found: ${r.getValue("totalCount").jsonPrimitive.content}\n")
            r.getValue("rows").jsonArray.forEach { row ->
                val o = row.jsonObject
                val dateVal = o["date"]?.jsonPrimitive?.content
                val amountVal = o["amount"]?.jsonPrimitive?.content
                val itemVal = o["budgetItem"]?.jsonPrimitive?.content.orEmpty()
                append("$dateVal $amountVal $itemVal\n")
            }
            if (sum) {
                append(
                    "Total: ${r.getValue("aggregate").jsonObject.getValue("sumAmount").jsonPrimitive.content}",
                )
            }
        }
}

/** `kalita op add ...` — a single operation from flags, or `--batch <file.json>` (dev_plan.md §12.17). */
internal class OpAddCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "add") {
    private val dbPath by option("--db").required()
    private val batch by option("--batch")
    private val type by option("--type")
    private val amount by option("--amount")
    private val category by option("--category")
    private val account by option("--account")
    private val accountTo by option("--account-to")
    private val currency by option("--currency")
    private val date by option("--date")
    private val comment by option("--comment")
    private val dryRun by option("--dry-run").flag()
    private val mode by option("--mode").default("draft")
    private val requestId by option("--request-id").required()
    private val maxAmount by option("--max-amount")
    private val maxDaily by option("--max-daily")
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val writeMode = validateArgsAndMode()
        val limits = WriteLimits(maxAmount?.let(::BigDecimal), maxDaily?.let(::BigDecimal))
        val output = CliOutput(asJson, out, err)

        AgentSession.open(file).use { session ->
            val dataset = session.dataset
            val resolveTool = ResolveTool(dataset)
            val today = LocalDate.now()
            val paramsList =
                if (batch != null) {
                    readBatch(File(requireNotNull(batch)))
                } else {
                    listOf(singleParams())
                }
            val drafts = paramsList.map { buildDraft(dataset, resolveTool, it, today, output) }

            val result =
                AddOperationsTool(session).execute(
                    AddOperationsRequest(
                        drafts = drafts,
                        mode = writeMode,
                        limits = limits,
                        dryRun = dryRun,
                        clientRequestId = requestId,
                        device = DEVICE,
                        today = today,
                    ),
                )
            printResult(result, asJson, out) { r -> humanOpAddSummary(r) }
            throw ProgramResult(exitCodeFor(result))
        }
    }

    private fun validateArgsAndMode(): WriteMode {
        if (batch != null && currency != null) {
            err.println("--currency cannot be used with --batch; specify currency in each batch item")
            throw ProgramResult(2)
        }
        return parseWriteMode(mode) ?: run {
            err.println("unknown --mode: $mode (expected read-only|draft|write)")
            throw ProgramResult(2)
        }
    }

    private fun singleParams(): OpAddParams =
        OpAddParams(
            type = requireFlag(type, "--type"),
            amount = BigDecimal(requireFlag(amount, "--amount")),
            category = requireFlag(category, "--category"),
            account = requireFlag(account, "--account"),
            accountTo = accountTo,
            date = requireFlag(date, "--date"),
            comment = comment,
            currency = currency,
        )

    private fun requireFlag(
        value: String?,
        name: String,
    ): String =
        value ?: run {
            err.println("missing required option: $name (or use --batch)")
            throw ProgramResult(2)
        }

    private fun readBatch(file: File): List<OpAddParams> {
        if (!file.isFile) {
            err.println("no such batch file: ${file.path}")
            throw ProgramResult(2)
        }
        val array = Json.parseToJsonElement(file.readText()).jsonArray
        return array.map { parseOpAddParams(it.jsonObject) }
    }
}

/** `kalita op update <id> [--type ...] [--amount ...] [--category ...] [--account ...]
 * [--account-to ...] [--date ...] [--comment ...] --request-id ... --json [--db <path>]`.
 * Write mode only (dev_plan.md §12.14: "только если включено пользователем") — unlike `op add`,
 * there is no `--mode` flag. Every field flag is optional: an omitted one keeps the operation's
 * current value (the flags are backfilled from the stored row before the tool validates), so
 * changing just the account needs only `--account`. `--account-to ""` clears the destination
 * account — the way to repair an expense that wrongly carries «На счёт». */
internal class OpUpdateCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "update") {
    private val id by argument().long()
    private val dbPath by option("--db").required()
    private val type by option("--type")
    private val amount by option("--amount")
    private val category by option("--category")
    private val account by option("--account")
    private val accountTo by option("--account-to")
    private val currency by option("--currency")
    private val date by option("--date")
    private val comment by option("--comment")
    private val requestId by option("--request-id").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        AgentSession.open(file).use { session ->
            val dataset = session.dataset
            val resolveTool = ResolveTool(dataset)
            val today = LocalDate.now()
            val current = requireEditableOperation(dataset)
            val params = completeParamsFromOperation(dataset, current)
            val draft = buildDraft(dataset, resolveTool, params, today, CliOutput(asJson, out, err))
            val result =
                UpdateOperationTool(session).execute(
                    UpdateOperationRequest(
                        id = id,
                        draft = draft,
                        mode = WriteMode.Write,
                        clientRequestId = requestId,
                        device = DEVICE,
                        // The draft is complete (omitted flags backfilled from the row), so replace —
                        // this also lets `--account-to ""` clear the destination account.
                        replace = true,
                    ),
                )
            printResult(
                result,
                asJson,
                out,
            ) { r -> if (r.ok()) "Updated: $id" else "Error: ${r["error"]?.jsonPrimitive?.content}" }
            throw ProgramResult(exitCodeFor(result))
        }
    }

    /** Both preconditions of the command: at least one field flag, and the id names a live row. */
    private fun requireEditableOperation(dataset: kalita.core.Dataset): kalita.core.Operation {
        val anyFieldGiven =
            listOf(type, amount, category, account, accountTo, currency, date, comment).any { it != null }
        if (!anyFieldGiven) {
            err.println("nothing to update: pass at least one field flag")
            throw ProgramResult(2)
        }
        val current = dataset.operations.firstOrNull { it.id == id && !it.deleted }
        if (current == null) {
            val notFound =
                buildJsonObject {
                    put("ok", false)
                    put("error", "no such operation: $id")
                }
            printResult(notFound, asJson, out) { r -> "Error: ${r["error"]?.jsonPrimitive?.content}" }
            throw ProgramResult(1)
        }
        return current
    }

    /**
     * The full parameter set the add path expects, with the omitted flags backfilled from the
     * operation being edited, so the same resolve-and-build code validates the result.
     */
    private fun completeParamsFromOperation(
        dataset: kalita.core.Dataset,
        current: kalita.core.Operation,
    ): OpAddParams =
        OpAddParams(
            type = type ?: currentTypeWord(dataset, current),
            amount = amount?.let(::BigDecimal) ?: requireCurrent(current.amount, "amount"),
            category = category ?: requireCurrent(dataset.budgetItem(current.budgetItemId)?.name, "category"),
            account = account ?: requireCurrent(dataset.account(current.accountFrom)?.name, "account"),
            accountTo = accountTo ?: dataset.account(current.accountTo)?.name,
            date = date ?: requireCurrent(current.date?.toString(), "date"),
            comment = comment ?: current.comment,
            currency = currency ?: dataset.currency(current.currencyId)?.name,
        )

    private fun currentTypeWord(
        dataset: kalita.core.Dataset,
        current: kalita.core.Operation,
    ): String =
        when (dataset.operationType(current.typeId)?.kind) {
            OperationKind.Income -> "income"
            OperationKind.Transfer -> "transfer"
            else -> "expense"
        }

    private fun <T> requireCurrent(
        value: T?,
        field: String,
    ): T = value ?: resolveFailure(field)

    private fun resolveFailure(field: String): Nothing {
        err.println("cannot resolve current $field of operation $id")
        throw ProgramResult(1)
    }
}

/** `kalita op delete <id> --request-id ... --json [--db <path>]`. Write mode only. */
internal class OpDeleteCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "delete") {
    private val id by argument().long()
    private val dbPath by option("--db").required()
    private val requestId by option("--request-id").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result =
            AgentSession.open(file).use { session ->
                DeleteOperationTool(session).execute(id, WriteMode.Write, requestId, DEVICE)
            }
        printResult(
            result,
            asJson,
            out,
        ) { r -> if (r.ok()) "Deleted: $id" else "Error: ${r["error"]?.jsonPrimitive?.content}" }
        throw ProgramResult(exitCodeFor(result))
    }
}

/** `kalita op restore <id> --request-id ... --json [--db <path>]`. Write mode only. */
internal class OpRestoreCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "restore") {
    private val id by argument().long()
    private val dbPath by option("--db").required()
    private val requestId by option("--request-id").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result =
            AgentSession.open(file).use { session ->
                RestoreOperationTool(session).execute(id, WriteMode.Write, requestId, DEVICE)
            }
        printResult(
            result,
            asJson,
            out,
        ) { r -> if (r.ok()) "Restored: $id" else "Error: ${r["error"]?.jsonPrimitive?.content}" }
        throw ProgramResult(exitCodeFor(result))
    }
}

/** `kalita undo <changeSetId> --request-id ... --json [--db <path>]`. Write mode only, no `draft`
 * fallback — reverses a changeSetId returned by an earlier write-mode call (`op add`/`update`/
 * `delete`/`restore`, `dict add` or `inbox approve`), scoped to this same device (dev_plan.md
 * §12.13's `undo_changes`: "rollback of batches created by this agent"). */
internal class UndoCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "undo") {
    private val changeSetId by argument()
    private val dbPath by option("--db").required()
    private val requestId by option("--request-id").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result =
            AgentSession.open(file).use { session ->
                UndoChangesTool(session).execute(changeSetId, WriteMode.Write, requestId, DEVICE)
            }
        printResult(
            result,
            asJson,
            out,
        ) { r -> if (r.ok()) "Undone: $changeSetId" else "Error: ${r["error"]?.jsonPrimitive?.content}" }
        throw ProgramResult(exitCodeFor(result))
    }
}

/** `kalita dict` — parent of `add`. */
internal class DictCommand : CliktCommand(name = "dict") {
    override fun run() = Unit
}

/** `kalita dict add --kind account|budget-item|counterparty|currency --name NAME [--parent NAME]
 * [--cb-id CODE] --request-id ... --json [--db <path>]` (dev_plan.md §12.13/§12.14: "только явным
 * вызовом, никогда 'заодно'"). Write mode only. */
internal class DictAddCommand(
    private val out: PrintStream,
    private val err: PrintStream,
    private val rateLookup: NewCurrencyRateLookup? = internetRateLookup,
) : CliktCommand(name = "add") {
    private val kindArg by option("--kind").required()
    private val name by option("--name").required()
    private val parent by option("--parent")
    private val cbId by option("--cb-id")
    private val rate by option("--rate").double()
    private val noRateLookup by option("--no-rate-lookup").flag()
    private val dbPath by option("--db").required()
    private val requestId by option("--request-id").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val kind = resolveKindOrExit()
        val output = CliOutput(asJson, out, err)
        AgentSession.open(file).use { session ->
            val parentId =
                if (kind == DictionaryKind.BudgetItem) {
                    parent?.let {
                        resolveIdOrExit(
                            ResolveTool(session.dataset),
                            it,
                            ResolveKind.BudgetItem,
                            "parent category",
                            output,
                        )
                    }
                } else {
                    null
                }
            val result =
                addDictionaryItemWithRate(
                    session,
                    NewDictionaryItemSpec(
                        kind = kind,
                        name = name,
                        parentId = parentId,
                        cbId = cbId,
                        explicitRate = rate,
                        date = LocalDate.now(),
                        clientRequestId = requestId,
                        device = DEVICE,
                    ),
                    rateLookup.takeUnless { noRateLookup },
                )
            printResult(result, asJson, out, ::formatDictAddResult)
            throw ProgramResult(exitCodeFor(result))
        }
    }

    private fun resolveKindOrExit(): DictionaryKind =
        parseDictionaryKind(kindArg) ?: run {
            err.println("unknown --kind: $kindArg")
            throw ProgramResult(2)
        }

    private fun formatDictAddResult(r: JsonObject): String {
        if (!r.ok()) return "Error: ${r["error"]?.jsonPrimitive?.content}"
        return buildString {
            append("Added: ${r["kind"]?.jsonPrimitive?.content} id=${r["id"]?.jsonPrimitive?.content}")
            r["cbId"]?.jsonPrimitive?.contentOrNull?.let { append(", code $it") }
            r["rate"]?.jsonObject?.let {
                append(", rate ${it["value"]?.jsonPrimitive?.content} on ${it["date"]?.jsonPrimitive?.content}")
            }
            r["rateNote"]?.jsonPrimitive?.contentOrNull?.let { append("\n$it") }
            if (r["rate"] == null && r["rateNote"] == null) {
                r["rateHint"]?.jsonPrimitive?.contentOrNull?.let { append("\n$it") }
            }
        }
    }
}

/**
 * `kalita dict set-code --currency NAME [--cb-id CODE] [--db <path>]` — sets a currency's code (`Currency.CB_ID`):
 * the ISO code or the Bank of Russia id a rate source finds it by. Without `--cb-id` the code is derived from the
 * currency's name.
 */
internal class DictSetCodeCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "set-code") {
    private val currencyName by option("--currency").required()
    private val cbId by option("--cb-id")
    private val dbPath by option("--db").required()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        AgentSession.open(file).use(::applyCodeChange)
    }

    private fun applyCodeChange(session: AgentSession) {
        val currency =
            session.dataset.currencies.firstOrNull {
                !it.deleted && it.name.equals(currencyName, ignoreCase = true)
            } ?: run {
                err.println("no such currency: $currencyName")
                throw ProgramResult(2)
            }
        val code =
            CurrencyCatalog.codeOrSuggestion(currency.name, cbId) ?: run {
                err.println("the name «${currency.name}» suggests no code — pass --cb-id")
                throw ProgramResult(2)
            }
        if (code == currency.cbId) {
            out.println("${currency.name}: code is already $code")
            return
        }
        val outcome =
            session.submit(
                AgentHistoryStrings.currencyCodeChanged(currency.name.orEmpty(), currency.cbId, code),
                DEVICE,
            ) { builder ->
                builder.update(Table.Currencies, currency.id, mapOf("CB_ID" to code))
            }
        reportCodeChange(outcome.result, currency.name, currency.cbId, code)
    }

    private fun reportCodeChange(
        result: SubmitResult,
        name: String?,
        oldCode: String?,
        code: String,
    ) {
        when (result) {
            is SubmitResult.Applied -> out.println("$name: code ${oldCode ?: "—"} → $code")
            is SubmitResult.Conflicts -> {
                err.println("Not saved: data changed externally, retry the command.")
                throw ProgramResult(1)
            }
            is SubmitResult.Failed -> {
                err.println("Not saved: ${result.reason}")
                throw ProgramResult(1)
            }
        }
    }
}

internal fun parseDictionaryKind(s: String): DictionaryKind? =
    when (s) {
        "account" -> DictionaryKind.Account
        "budget-item" -> DictionaryKind.BudgetItem
        "counterparty" -> DictionaryKind.Counterparty
        "currency" -> DictionaryKind.Currency
        else -> null
    }

private fun humanOpAddSummary(r: JsonObject): String {
    if (!r.ok()) return "Error: ${r["error"]?.jsonPrimitive?.content ?: r}"
    val accepted = r["accepted"]?.jsonArray?.size ?: 0
    val rejected = r["rejected"]?.jsonArray?.size ?: 0
    val mode = r["mode"]?.jsonPrimitive?.content ?: "?"
    val dry = if (r.boolOrFalse("dryRun")) " (dry-run)" else ""
    return "Mode $mode$dry: accepted $accepted, rejected $rejected."
}

internal fun parseWriteMode(s: String): WriteMode? =
    when (s) {
        "read-only" -> WriteMode.ReadOnly
        "draft" -> WriteMode.Draft
        "write" -> WriteMode.Write
        else -> null
    }

/** `kalita balance --json [--db <path>]`. */
internal class BalanceCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "balance") {
    private val dbPath by option("--db").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result = AgentSession.open(file).use { session -> GetBalancesTool(session.dataset).execute() }
        printResult(result, asJson, out) { r ->
            val total = r.getValue("total").jsonObject
            "TOTAL: received ${total.getValue(
                "received",
            ).jsonPrimitive.content}, spent ${total.getValue(
                "spent",
            ).jsonPrimitive.content}, balance ${total.getValue("balance").jsonPrimitive.content}."
        }
        throw ProgramResult(exitCodeFor(result))
    }
}

/** `kalita summary [--from DATE] [--to DATE] --json [--db <path>]` — defaults to the current month,
 * same as the journal's own default filter, when both `--from`/`--to` are omitted. */
internal class SummaryCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "summary") {
    private val dbPath by option("--db").required()
    private val from by option("--from")
    private val to by option("--to")
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result =
            AgentSession.open(file).use { session ->
                GetSpendingSummaryTool(
                    session.dataset,
                ).execute(dateFrom = from?.let(LocalDate::parse), dateTo = to?.let(LocalDate::parse))
            }
        printResult(result, asJson, out) { r ->
            buildString {
                r.getValue("byBudgetItem").jsonArray.forEach { line ->
                    val o = line.jsonObject
                    append(
                        "${o["budgetItem"]?.jsonPrimitive?.content ?: "—"}: ${o.getValue(
                            "net",
                        ).jsonPrimitive.content}\n",
                    )
                }
                val totals = r.getValue("totals").jsonObject
                append(
                    "TOTAL: income ${totals.getValue(
                        "income",
                    ).jsonPrimitive.content}, expense ${totals.getValue("expense").jsonPrimitive.content}",
                )
            }
        }
        throw ProgramResult(exitCodeFor(result))
    }
}

/** `kalita inbox` — parent of `list`/`approve`/`reject`. */
internal class InboxCommand : CliktCommand(name = "inbox") {
    override fun run() = Unit
}

internal class InboxListCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "list") {
    private val dbPath by option("--db").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result = AgentSession.open(file).use { session -> ListInboxTool(session).execute() }
        printResult(result, asJson, out) { r ->
            val entries = r.getValue("entries").jsonArray
            if (entries.isEmpty()) {
                "Inbox is empty."
            } else {
                entries.joinToString("\n") {
                    it.jsonObject
                        .getValue("id")
                        .jsonPrimitive.content
                }
            }
        }
        throw ProgramResult(0)
    }
}

internal class InboxApproveCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "approve") {
    private val inboxId by argument()
    private val dbPath by option("--db").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result = AgentSession.open(file).use { session -> ApproveInboxTool(session).execute(inboxId) }
        printResult(
            result,
            asJson,
            out,
        ) { r -> if (r.ok()) "Approved: $inboxId" else "Error: ${r["error"]?.jsonPrimitive?.content}" }
        throw ProgramResult(exitCodeFor(result))
    }
}

internal class InboxRejectCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "reject") {
    private val inboxId by argument()
    private val dbPath by option("--db").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val result = AgentSession.open(file).use { session -> RejectInboxTool(session).execute(inboxId) }
        printResult(
            result,
            asJson,
            out,
        ) { r -> if (r.ok()) "Rejected: $inboxId" else "Error: ${r["error"]?.jsonPrimitive?.content}" }
        throw ProgramResult(exitCodeFor(result))
    }
}

/** `kalita schema --json` (FR-AG1): a structured description of every tool, for an agent or a human skimming it. */
internal class SchemaCommand(
    private val out: PrintStream,
) : CliktCommand(name = "schema") {
    private val asJson by option("--json").flag()

    override fun run() {
        val json = buildJsonObject { put("tools", ToolCatalog.toJson()) }
        if (asJson) {
            out.println(prettyJson(json))
        } else {
            ToolCatalog.tools.forEach { out.println("${it.name} [${it.access}] — ${it.description}") }
        }
        throw ProgramResult(0)
    }
}

/** `kalita agent` — parent of `list`/`add`/`remove` (dev_plan.md §12.14/§12.15: named connections,
 * persisted per database, that `kalita mcp --connection NAME` reads mode/limits from — the same
 * list the desktop app's «Агенты» settings dialog manages). */
internal class AgentCommand : CliktCommand(name = "agent") {
    override fun run() = Unit
}

/** `kalita agent list --db <path> [--json]`. */
internal class AgentListCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "list") {
    private val dbPath by option("--db").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        AgentSession.open(file).use { session ->
            val connections = AgentConnectionStore(session.dataDirectory).list()
            val result =
                buildJsonObject {
                    put("ok", true)
                    put("connections", JsonArray(connections.map(::encodeConnection)))
                }
            printResult(result, asJson, out) { r ->
                val list = r.getValue("connections").jsonArray
                if (list.isEmpty()) {
                    "No agent connections."
                } else {
                    list.joinToString(
                        "\n",
                    ) { describeConnection(it.jsonObject) }
                }
            }
            throw ProgramResult(0)
        }
    }
}

/** `kalita agent add --db <path> --name NAME --mode read-only|draft|write [--max-amount N]
 * [--max-daily N] [--json]`: adds a connection, or replaces the one with the same `--name`. */
internal class AgentAddCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "add") {
    private val dbPath by option("--db").required()
    private val name by option("--name").required()
    private val mode by option("--mode").required()
    private val maxAmount by option("--max-amount")
    private val maxDaily by option("--max-daily")
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        val writeMode = resolveWriteModeOrExit()
        AgentSession.open(file).use { session ->
            val connection =
                AgentConnection(name, writeMode, WriteLimits(maxAmount?.let(::BigDecimal), maxDaily?.let(::BigDecimal)))
            AgentConnectionStore(session.dataDirectory).upsert(connection)
            val result =
                buildJsonObject {
                    put("ok", true)
                    put("connection", encodeConnection(connection))
                }
            printResult(
                result,
                asJson,
                out,
            ) { r -> "Saved: ${describeConnection(r.getValue("connection").jsonObject)}" }
            throw ProgramResult(0)
        }
    }

    private fun resolveWriteModeOrExit(): WriteMode =
        parseWriteMode(mode) ?: run {
            err.println("unknown --mode: $mode (expected read-only|draft|write)")
            throw ProgramResult(2)
        }
}

/** `kalita agent remove --db <path> --name NAME [--json]`. */
internal class AgentRemoveCommand(
    private val out: PrintStream,
    private val err: PrintStream,
) : CliktCommand(name = "remove") {
    private val dbPath by option("--db").required()
    private val name by option("--name").required()
    private val asJson by option("--json").flag()

    override fun run() {
        val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
        AgentSession.open(file).use { session ->
            AgentConnectionStore(session.dataDirectory).remove(name)
            printResult(buildJsonObject { put("ok", true) }, asJson, out) { "Removed: $name" }
            throw ProgramResult(0)
        }
    }
}

private fun encodeConnection(c: AgentConnection): JsonObject =
    buildJsonObject {
        put("name", c.name)
        put("mode", c.mode.name)
        c.limits.maxOperationAmount?.let { put("maxOperationAmount", it.toPlainString()) }
        c.limits.maxDailyAmount?.let { put("maxDailyAmount", it.toPlainString()) }
    }

private fun describeConnection(o: JsonObject): String {
    val name = o.getValue("name").jsonPrimitive.content
    val mode = o.getValue("mode").jsonPrimitive.content
    val limitsText =
        listOfNotNull(
            o["maxOperationAmount"]?.jsonPrimitive?.content?.let { "operation ≤ $it" },
            o["maxDailyAmount"]?.jsonPrimitive?.content?.let { "daily ≤ $it" },
        ).joinToString(", ")
    return "$name: $mode" + if (limitsText.isNotEmpty()) " ($limitsText)" else ""
}
