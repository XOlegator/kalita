// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.OperationDraft
import kalita.plugin.api.BankTransaction
import kalita.plugin.reconcile.BankMappingStore
import kalita.plugin.reconcile.BankTransactionInbox
import kalita.plugin.reconcile.ReconLinkStore
import kalita.plugin.reconcile.key
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.UUID

/**
 * One-way migration from legacy `<dataDirectory>/receipt-proposals/` JSON files and
 * `bank-inbox.json` into the unified `inbox.jsonl`. Caller holds `InboxStore.locked` and persists the updated
 * snapshot before calling [markLegacyFilesMigrated] so a crash between steps never drops data and
 * re-running remains idempotent.
 */
internal fun migrateLegacyInbox(
    directory: File,
    entries: MutableList<InboxEntry>,
    groups: MutableList<ReceiptGroupMeta>,
): LegacyMigrationResult {
    val archived = ArrayList<File>()
    val migratedReceipts = migrateReceiptFiles(directory, entries, groups, archived)
    val migratedBank = migrateBankFile(directory, entries, archived)
    return LegacyMigrationResult(changed = migratedReceipts || migratedBank, migratedFiles = archived)
}

internal fun markLegacyFilesMigrated(files: List<File>) {
    for (file in files) {
        if (!file.exists()) continue
        val target = File(file.parentFile, "${file.name}.migrated")
        try {
            Files.move(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.io.IOException) {
            // Best-effort archive; idempotency checks skip already-migrated entries if move fails.
        }
    }
}

private fun migrateReceiptFiles(
    directory: File,
    entries: MutableList<InboxEntry>,
    groups: MutableList<ReceiptGroupMeta>,
    archived: MutableList<File>,
): Boolean {
    val dir = File(directory, "receipt-proposals")
    val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return false
    var changed = false
    val existingGroupIds = groups.mapTo(HashSet()) { it.groupId }
    for (file in files.sortedBy { it.name }) {
        val proposal =
            runCatching {
                ReceiptProposalCodec.decodeProposal(Json.parseToJsonElement(file.readText()).jsonObject)
            }.getOrNull() ?: continue
        if (existingGroupIds.add(proposal.id)) {
            val meta = proposal.toGroupMeta()
            groups += meta
            if (proposal.status == RECEIPT_STATUS_PENDING) {
                entries += meta.toPendingEntries(proposal.reviewDraft)
            }
            changed = true
        }
        archived += file
    }
    return changed
}

private fun migrateBankFile(
    directory: File,
    entries: MutableList<InboxEntry>,
    archived: MutableList<File>,
): Boolean {
    val bankFile = File(directory, "bank-inbox.json")
    if (!bankFile.isFile) return false
    val txs = BankTransactionInbox(directory).read()
    val linked = runCatching { ReconLinkStore(directory).linkedBankTransactions() }.getOrElse { emptySet() }
    val mappings = runCatching { BankMappingStore(directory).read() }.getOrNull()
    val existingKeys = entries.mapNotNullTo(HashSet()) { it.bankTx?.key }
    val now = Instant.now()
    var changed = false
    for (tx in txs) {
        if (tx.key in linked || !existingKeys.add(tx.key)) continue
        entries +=
            InboxEntry(
                id = UUID.randomUUID().toString(),
                createdAt = now,
                device = "import:${tx.source}",
                clientRequestId = "bank:${tx.source}:${tx.externalId}",
                draft = partialBankDraft(tx, mappings),
                status = INBOX_STATUS_PENDING,
                bankTx = BankTxMeta.from(tx),
            )
        changed = true
    }
    archived += bankFile
    return changed
}

private fun partialBankDraft(
    tx: BankTransaction,
    mappings: BankMappingStore.Mappings?,
): OperationDraft {
    val accountId = mappings?.accounts?.get(tx.bankAccount)
    val currencyId = mappings?.currencies?.get(tx.currency.uppercase())
    return OperationDraft(
        date = tx.postedAt,
        amount = tx.amount.abs(),
        currencyId = currencyId,
        comment = bankDescription(tx),
        accountFrom = if (tx.amount.signum() < 0) accountId else null,
        accountTo = if (tx.amount.signum() > 0) accountId else null,
    )
}

internal fun bankDescription(tx: BankTransaction): String? =
    listOfNotNull(
        tx.merchant?.trim()?.takeIf { it.isNotEmpty() },
        tx.description.trim().takeIf { it.isNotEmpty() },
    ).distinct().joinToString(" — ").ifEmpty { null }
