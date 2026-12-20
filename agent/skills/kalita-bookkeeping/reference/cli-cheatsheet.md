<!--
SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
SPDX-License-Identifier: GPL-3.0-only
-->

# `kalita` CLI cheat sheet

For an agent that has a terminal but no MCP connection. Every command below takes `--db <path to
Data.mdb>` (omitted from the examples for brevity) and `--json` for machine-readable output; without
`--json` it prints a short line for a human instead. Exit codes: `0` success, `1` a business-logic
failure (`"ok": false`, or any rejected draft), `2` a usage error (bad flags, missing file).

```bash
# Context: today's date, base currency, dictionaries.
kalita context --json --db Data.mdb

# Name lookup — --kind is account|budget-item|currency|counterparty|type (NOT the MCP spelling,
# see reference/fields.md).
kalita resolve "Кафе" --kind budget-item --json --db Data.mdb

# One operation, with a preview first.
kalita op add --type expense --amount 350 --category "Кафе" --account "Карта" --currency EUR \
  --date 2026-11-04 --dry-run --request-id <uuid> --json --db Data.mdb
# ...then for real, same --request-id, --mode draft (default) or --mode write:
kalita op add --type expense --amount 350 --category "Кафе" --account "Карта" --currency EUR \
  --date 2026-11-04 --mode write --request-id <uuid> --json --db Data.mdb

# A whole batch from a JSON array, e.g. [{"type":"income","amount":"100","category":"Salary",
# "account":"Card","currency":"EUR","date":"2026-11-04"}]. Currency is optional; when omitted,
# the default currency is used. Names are resolved in the same way as the single-operation flags.
kalita op add --batch items.json --mode draft --request-id <uuid> --json --db Data.mdb

# Search with an aggregate sum.
kalita op list --from 2026-11-01 --to 2026-11-30 --category "Кафе" --sum --json --db Data.mdb

# Balances per account/currency, plus ИТОГО.
kalita balance --json --db Data.mdb

# Income/expense totals by budget item for a period (omit --from/--to for the current month).
kalita summary --from 2026-11-01 --to 2026-11-30 --json --db Data.mdb

# Pending drafts (from draft-mode op add / propose_receipt) in unified «Входящие черновики»:
kalita inbox list --json --db Data.mdb
kalita inbox approve <inboxId> --json --db Data.mdb
kalita inbox reject <inboxId> --json --db Data.mdb

# Receipt review window (SKILL.md, «Itemizing a receipt»)
kalita receipt hints --text "Кофе капучино" --text "Хлеб" --merchant "Maxi" --json --db Data.mdb
kalita receipt propose --file receipt.json --request-id <uuid> --json --db Data.mdb   # {merchant,date,currencyId,accountFromId,total,imagePath,cloudReceiptId,lines:[{text,amount,budgetItemId}]}
kalita receipt get <proposalId> --wait 120 --json --db Data.mdb

# Nextcloud cloud receipts (companion mode — SKILL.md, «Reviewing Nextcloud cloud receipts»)
kalita cloud-receipts list --json --db Data.mdb
kalita cloud-receipts fetch <groupId> --json --db Data.mdb
kalita cloud-receipts mark-processed <groupId> --json --db Data.mdb
kalita cloud-receipts cleanup --older-than-days 30 --json --db Data.mdb

# Write-mode-only: edit/delete/restore one known operation by id, or add a dictionary item —
# never as a side effect of op add, only on explicit request.
kalita op update <id> --type expense --amount 400 --category "Кафе" --account "Карта" --currency EUR \
  --date 2026-11-04 --request-id <uuid> --json --db Data.mdb
kalita op delete <id> --request-id <uuid> --json --db Data.mdb
kalita op restore <id> --request-id <uuid> --json --db Data.mdb
kalita dict add --kind budget-item --name "Подарки" --parent "Расход" --request-id <uuid> --json --db Data.mdb

# Undo a change set this same device created (the changeSetId a write call returned).
kalita undo <changeSetId> --request-id <uuid> --json --db Data.mdb

# Every tool, as a structured list (useful for a one-off overview, not a substitute for this skill).
kalita schema --json
```

A fresh random `--request-id` per *new* write call, but the **same** one on a retry of a call that
may have already gone through (crash, timeout) — that is what makes the retry idempotent instead of
a duplicate.
