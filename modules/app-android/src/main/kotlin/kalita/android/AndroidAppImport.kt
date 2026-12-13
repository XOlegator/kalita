// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.agent.api.removePendingStatementTransactions
import kalita.core.AuditStamp
import kalita.core.Dataset
import kalita.core.DuplicatePlan
import kalita.core.OperationRules
import kalita.plugin.reconcile.Decision
import kalita.plugin.reconcile.ImportGuard
import kalita.plugin.reconcile.ReconLinkStore
import kalita.plugin.reconcile.ReconcileWriter
import kalita.plugin.reconcile.inboxKey
import kalita.plugin.reconcile.key
import kalita.presentation.AndroidStatementStrings
import kalita.presentation.AppStrings
import kalita.presentation.DesktopStrings
import kalita.presentation.ImportUiStrings
import kalita.storage.api.ChangeSetBuilder
import kalita.storage.api.StorageSession
import kalita.storage.api.SubmitResult
import kalita.storage.api.SyncStatus
import kalita.storage.local.ChangeHistory
import kalita.storage.local.defaultDataDirectory
import java.io.File
import java.time.Instant
import java.time.LocalDateTime

fun AndroidAppController.applyImport(
    decisions: List<Decision>,
    accountId: Long,
    duplicates: DuplicatePlan = DuplicatePlan(),
): SubmitResult =
    synchronized(this) {
        val sess = session
        val dataset = (state.value as? AndroidAppState.Ready)?.dataset
        when {
            sess == null || dataset == null -> SubmitResult.Failed(AppStrings.NO_DATABASE_OPEN)
            sess.status is SyncStatus.ReadOnly -> SubmitResult.Failed(AppStrings.READ_ONLY_SESSION)
            decisions.isEmpty() -> SubmitResult.Applied(emptyMap())
            else -> runGuardedImport(sess, dataset, decisions, accountId, duplicates)
        }
    }

private fun AndroidAppController.runGuardedImport(
    sess: StorageSession,
    dataset: Dataset,
    decisions: List<Decision>,
    accountId: Long,
    duplicates: DuplicatePlan,
): SubmitResult {
    val directory = defaultDataDirectory(databaseFile)
    val guard = ImportGuard(directory)
    val failure = recoverPreviousImport(guard, sess, directory) ?: validateImportDecisions(dataset, decisions)
    if (failure != null) {
        guard.close()
        return SubmitResult.Failed(failure)
    }
    return try {
        submitGuardedImport(sess, guard, directory, ImportPayload(decisions, accountId, duplicates))
    } finally {
        guard.close()
    }
}

private data class ImportPayload(
    val decisions: List<Decision>,
    val accountId: Long,
    val duplicates: DuplicatePlan,
)

private fun recoverPreviousImport(
    guard: ImportGuard,
    sess: StorageSession,
    directory: File,
): String? =
    runCatching {
        val outcome =
            guard.recover { id ->
                if (sess.status != SyncStatus.Local) {
                    null
                } else {
                    ChangeHistory(File(directory, "history.jsonl"))
                        .read()
                        .singleOrNull { it.changeSet.id == id }
                        ?.tempKeys
                }
            }
        when (outcome) {
            ImportGuard.Recovery.RECOVERED -> DesktopStrings.IMPORT_PREV_RECOVERED
            ImportGuard.Recovery.BUSY, ImportGuard.Recovery.UNCONFIRMED -> DesktopStrings.IMPORT_PREV_INCOMPLETE
            ImportGuard.Recovery.NO_MARKER -> null
        }
    }.getOrElse { err ->
        ImportUiStrings.importRecoverFailed(err.message ?: err.toString())
    }

private fun validateImportDecisions(
    dataset: Dataset,
    decisions: List<Decision>,
): String? {
    val invalidCreate =
        decisions.filterIsInstance<Decision.Create>().any {
            OperationRules(dataset).validate(it.draft).isNotEmpty()
        }
    val rows =
        decisions.flatMap { decision ->
            when (decision) {
                is Decision.Link -> decision.rows.map { row -> row.id }
                is Decision.MoveToAccount -> listOf(decision.operation.id)
                else -> emptyList()
            }
        }
    return when {
        invalidCreate ->
            ImportUiStrings.importMissingRequired(
                decisions.filterIsInstance<Decision.Create>().count {
                    OperationRules(
                        dataset,
                    ).validate(it.draft).isNotEmpty()
                },
            )
        rows.size != rows.distinct().size -> AndroidStatementStrings.STATEMENT_DUPLICATE_ROW
        else -> null
    }
}

private data class PreparedImportBatch(
    val prepared: ReconcileWriter.Prepared,
    val hasChanges: Boolean,
    val changeSet: kalita.storage.api.ChangeSet?,
)

private data class ImportExecutionTarget(
    val sess: StorageSession,
    val guard: ImportGuard,
    val directory: File,
    val linkStore: ReconLinkStore,
)

private fun AndroidAppController.submitGuardedImport(
    sess: StorageSession,
    guard: ImportGuard,
    directory: File,
    payload: ImportPayload,
): SubmitResult {
    val (decisions, accountId, duplicates) = payload
    val batch = prepareImportChangeSet(sess, decisions, accountId, duplicates)
    val at = Instant.now()
    return runCatching {
        val keys = decisions.map { it.proposal.transaction.key }
        val linkStore = checkNotNull(reconLinks())
        when {
            !guard.begin(batch.prepared, batch.changeSet?.id, at, "android") ->
                SubmitResult.Failed(DesktopStrings.IMPORT_PREV_INCOMPLETE)
            keys.distinct().size != keys.size || keys.any { it in linkStore.linkedBankTransactions() } -> {
                guard.finish()
                SubmitResult.Failed(DesktopStrings.IMPORT_ALREADY_PROCESSED)
            }
            else ->
                submitAfterGuardCheck(
                    ImportExecutionTarget(sess, guard, directory, linkStore),
                    decisions,
                    batch,
                    at,
                )
        }
    }.getOrElse { err ->
        SubmitResult.Failed(ImportUiStrings.importInterrupted(err.message ?: err.toString()))
    }
}

private fun AndroidAppController.submitAfterGuardCheck(
    target: ImportExecutionTarget,
    decisions: List<Decision>,
    batch: PreparedImportBatch,
    at: Instant,
): SubmitResult {
    val result =
        if (batch.changeSet == null || !batch.hasChanges) {
            SubmitResult.Applied(emptyMap())
        } else {
            target.sess.submit(batch.changeSet)
        }
    return if (result is SubmitResult.Applied) {
        recordAppliedImport(target, decisions, batch.prepared, at, result)
    } else {
        SubmitResult.Failed(ImportUiStrings.importUnexpectedResult(result.toString()))
    }
}

private fun prepareImportChangeSet(
    sess: StorageSession,
    decisions: List<Decision>,
    accountId: Long,
    duplicates: DuplicatePlan,
): PreparedImportBatch {
    val builder =
        ChangeSetBuilder(
            sess.snapshot,
            AuditStamp(userId = sess.snapshot.auditUserId ?: 1, timestamp = LocalDateTime.now()),
            "android",
        )
    val prepared = ReconcileWriter.prepare(builder, decisions, accountId)
    // Rows the import itself moves are off limits for the enrichment — one column, one answer.
    val movedRows = decisions.filterIsInstance<Decision.MoveToAccount>().mapTo(HashSet()) { it.operation.id }
    val plan =
        DuplicatePlan(
            duplicates.inserts,
            duplicates.softDeletes,
            duplicates.updates.filterKeys { it !in movedRows },
        )
    applyDuplicatePlan(builder, plan)
    val hasChanges = !prepared.isEmpty || !plan.isEmpty
    val description =
        ImportUiStrings.importSummary(
            insertCount = 0,
            updateCount = 0,
            replacedCount = plan.softDeletes.size,
            supplementedCount = plan.updates.size,
        )
    return PreparedImportBatch(prepared, hasChanges, if (!hasChanges) null else builder.build(description))
}

private fun AndroidAppController.recordAppliedImport(
    target: ImportExecutionTarget,
    decisions: List<Decision>,
    prepared: ReconcileWriter.Prepared,
    at: Instant,
    result: SubmitResult.Applied,
): SubmitResult.Applied {
    val links = prepared.links(result.tempKeys, at, "android")
    check(links.size == decisions.size) { DesktopStrings.IMPORT_RESOLVE_LINKS_FAILED }
    target.linkStore.append(links)
    target.guard.finish()
    if (!prepared.isEmpty) publish(target.sess)
    val written = links.map { it.bankTx }.toSet()
    removePendingStatementTransactions(
        target.directory,
        decisions
            .map { it.proposal.transaction }
            .filter { it.key in written }
            .map { it.inboxKey() }
            .toSet(),
    )
    return result
}
