// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import io.modelcontextprotocol.kotlin.sdk.server.StdioServerTransport
import kalita.agent.api.AgentSession
import kalita.platform.NoopSecretStore
import kalita.platform.SecretStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import java.io.PrintStream

/**
 * `kalita mcp` (dev_plan.md §12.12, FR-AG2): the local MCP server over stdio, for desktop agents
 * (Claude Desktop, Claude Code, …) — `claude mcp add kalita -- kalita mcp`. Unlike every other
 * command in this module, this one does not exit after one call: it blocks for the whole lifetime
 * of the client connection, serving [buildMcpServer]'s tools until the client disconnects.
 */
internal class McpCommand(
    private val err: PrintStream,
    private val secretStore: SecretStore = NoopSecretStore,
) : CliktCommand(name = "mcp") {
    private val dbPath by option("--db").required()
    private val connection by option(
        "--connection",
        help =
            "Named agent connection (dev_plan.md §12.14/§12.15) set up in the desktop app's " +
                "Agents dialog or via `kalita agent add` — supplies mode and limits instead of " +
                "--mode/--max-amount/--max-daily.",
    )
    private val mode by option("--mode")
    private val maxAmount by option("--max-amount")
    private val maxDaily by option("--max-daily")
    private val device by option("--device").default("agent:mcp")

    override fun run() {
        // stdout is the JSON-RPC channel: any other text written there corrupts the stream for the
        // client. kotlin-logging prints its "initializing..." banner to System.out the first time a
        // logger is created (inside AgentSession.open below), so route System.out to stderr for the
        // whole command and give the transport the original stream.
        val protocolOut = System.out
        System.setOut(err)
        try {
            val file = requireDbFile(dbPath, err) ?: throw ProgramResult(2)
            AgentSession.open(file, secretStore = secretStore).use { session ->
                val access =
                    resolveAgentAccess(session.dataDirectory, connection, mode, maxAmount, maxDaily) ?: run {
                        err.println(agentAccessError(connection, mode))
                        throw ProgramResult(2)
                    }
                val server = buildMcpServer(session, access.mode, access.limits, device)
                val transport =
                    StdioServerTransport(
                        input = System.`in`.asSource().buffered(),
                        output = protocolOut.asSink().buffered(),
                    )
                runBlocking {
                    val mcpSession = server.createSession(transport)
                    val done = Job()
                    mcpSession.onClose { done.complete() }
                    done.join()
                }
            }
        } finally {
            System.setOut(protocolOut)
        }
    }
}
