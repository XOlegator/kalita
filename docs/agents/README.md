<!--
SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
SPDX-License-Identifier: GPL-3.0-only
-->

# Connecting an AI agent to Kalita

Kalita's agent-facing tools (dev_plan.md §12.12-§12.16) are reachable two ways:

- **`kalita mcp`** — a local MCP server over stdio, for any client that can launch one. See
  [`mcp-clients.md`](mcp-clients.md) for ready configuration snippets (Claude Desktop, Cursor,
  VS Code, Codex CLI, Gemini CLI, LM Studio) and [`claude-code.md`](claude-code.md) for Claude Code
  specifically.
- **The `kalita` CLI** — for an agent with a terminal but no MCP client at all. See the
  [`kalita-bookkeeping` skill's cheat sheet](../../agent/skills/kalita-bookkeeping/reference/cli-cheatsheet.md).

Either way, pair the connection with the **[`kalita-bookkeeping` skill](../../agent/skills/kalita-bookkeeping/SKILL.md)**
(the Agent Skills open standard — supported by Claude, Codex, Gemini CLI, GitHub Copilot, Cursor,
and others) so the agent knows the workflow (resolve names → preview → confirm → write) and the
domain rules (operation types and signs, currency exchange, opening balances) before it touches a
real database. How to install the skill itself depends on the client — e.g. Claude Code reads it
straight from a project's checked-out `agent/skills/` directory or a `~/.claude/skills/` copy;
consult your client's own docs for where it expects a skill folder.

Every client below needs the full path to the Kalita database file (`Data.mdb`) and, ideally, a
named agent connection set up first (`kalita agent add --db <path> --name ... --mode ...`, or the
desktop app's «Агенты» settings dialog) so the write mode and limits are not re-typed into every
client's config — see dev_plan.md §12.14/§12.15.

`kalita --version` prints the installed version — the number alone, nothing is started — to confirm
the CLI is on `PATH` before a client is configured.

## Using agents alongside the desktop app

You can leave a local MCP connection running and open the same database in Kalita in either
order. CLI and MCP reads do not take the database write lock. While the desktop app has the
database open for writing, the agent sends changes through the local channel so they appear in
the app. With the app closed, the agent holds the write lock only for the duration of a commit.
If the app opens the database during that commit and reports it as read-only, reopen the database
after the commit finishes.

## Cloud receipts via Nextcloud (companion mode)

When the user connects Android and Desktop via Nextcloud and uses Android's «To cloud (PC)» receipt
mode, receipt photos are stored in `receipt-inbox/YYYY-MM-DD/` next to `Data.mdb` on Nextcloud.

- Point `--db` at the Nextcloud local cache's `server-copy.mdb` (created automatically when the
  desktop app opens the Nextcloud database, alongside `nextcloud-location.json`).
- The installed `kalita mcp` / `kalita` CLI reads the Nextcloud app password from the desktop OS
  keyring (`KALITA_NEXTCLOUD_PASSWORD` overrides/supplies it in headless environments).
- Available tools: `list_cloud_receipts`, `fetch_cloud_receipt` (downloads photos into local cache),
  `propose_receipt` (accepts `imagePath` + `cloudReceiptId`), `mark_cloud_receipt_processed`, and
  `cleanup_cloud_receipts` (`processed/` only), plus the `process_cloud_receipts` MCP prompt and
  `kalita cloud-receipts` CLI subcommands.

## Claude Desktop: `kalita.mcpb` (one-click, Linux)

Every [GitHub Release](https://github.com/XOlegator/kalita/releases) carries a `kalita.mcpb` —
double-click it (or drag it onto Claude Desktop) to install the `kalita mcp` server without
installing anything else first: it bundles its own self-contained runtime, the same way the
`.tar.gz`/AppImage desktop packages do. Claude Desktop will ask for the database file path and an
agent connection name (set one up first — see above) through its own install-time settings UI.

Linux-only for now — the bundled server binary is the Linux CLI app-image; Windows/macOS support
needs a `platform_overrides` entry in `modules/app-cli/packaging/mcpb/manifest.json` and a CLI
app-image built on those OSes, not yet done (dev_plan.md §12.16).

## Claude Code: the `kalita-bookkeeping` plugin

```
/plugin install kalita-bookkeeping --marketplace XOlegator/kalita
```

One command, from Claude Code itself: adds this repository as a plugin marketplace and installs
the plugin, which bundles the `kalita-bookkeeping` skill together with a `kalita mcp` server
connection — no manual `claude mcp add` or copying the skill folder by hand. You'll be prompted for
the database path and a connection name at install time (`/plugin configure kalita-bookkeeping`
to change them later). See [`claude-code.md`](claude-code.md) for details and a manual fallback.
