// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.removePendingStatementTransactions
import kalita.core.AuditStamp
import kalita.core.DuplicatePlan
import kalita.core.OperationRules
import kalita.plugin.reconcile.Decision
import kalita.plugin.reconcile.ImportGuard
import kalita.plugin.reconcile.ReconLinkStore
import kalita.plugin.reconcile.ReconcileWriter
import kalita.plugin.reconcile.ReconcileWriter.Prepared
import kalita.plugin.reconcile.inboxKey
import kalita.plugin.reconcile.key
import kalita.presentation.AppStrings
import kalita.presentation.DesktopStrings
import kalita.presentation.ImportUiStrings
import kalita.storage.api.ChangeSet
import kalita.storage.api.ChangeSetBuilder
import kalita.storage.api.StorageSession
import kalita.storage.api.SubmitResult
import kalita.storage.api.SyncStatus
import kalita.storage.local.ChangeHistory
import kalita.storage.local.toDataset
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime

private data class ImportEnv(
    val sess: StorageSession,
    val linkStore: ReconLinkStore,
    val directory: File,
)

private data class ImportCommitPayload(
    val decisions: List<Decision>,
    val prepared: Prepared,
    val changeSet: ChangeSet?,
)

/** Applies the user's [decisions] and duplicate [duplicates] plan as one change set and records bank links. */
fun AppController.applyImport(
    decisions: List<Decision>,
    accountId: Long,
    duplicates: DuplicatePlan = DuplicatePlan(),
): SubmitResult =
    synchronized(this) {
        val sess = session
        val linkStore = reconLinks()
        val directory = currentDataDirectory
        when {
            sess == null || linkStore == null || directory == null -> SubmitResult.Failed(AppStrings.NO_DATABASE_OPEN)
            decisions.isEmpty() -> SubmitResult.Applied(emptyMap())
            else -> runImportWithGuard(ImportEnv(sess, linkStore, directory), decisions, accountId, duplicates)
        }
    }

private fun AppController.runImportWithGuard(
    env: ImportEnv,
    decisions: List<Decision>,
    accountId: Long,
    duplicates: DuplicatePlan,
): SubmitResult {
    val guard = ImportGuard(env.directory)
    val failure = recoverPreviousImport(guard, env.sess, env.directory) ?: validateImportCreates(decisions)
    if (failure != null) return failure

    val audit = AuditStamp(userId = env.sess.snapshot.auditUserId ?: 1, timestamp = LocalDateTime.now())
    val builder = ChangeSetBuilder(env.sess.snapshot, audit, "desktop")
    val prepared = ReconcileWriter.prepare(builder, decisions, accountId)
    val movedRows = decisions.filterIsInstance<Decision.MoveToAccount>().mapTo(HashSet()) { it.operation.id }
    val plan =
        DuplicatePlan(
            duplicates.inserts,
            duplicates.softDeletes,
            duplicates.updates.filterKeys { it !in movedRows },
        )
    applyDuplicatePlan(builder, plan)
    val hasChanges = !prepared.isEmpty || !plan.isEmpty
    return if (hasChanges && env.sess.status is SyncStatus.ReadOnly) {
        SubmitResult.Failed(AppStrings.READ_ONLY_SESSION)
    } else {
        val changeSet = if (hasChanges) builder.build(buildImportDescription(prepared, plan)) else null
        commitGuardedImport(guard, env, ImportCommitPayload(decisions, prepared, changeSet))
    }
}

private fun recoverPreviousImport(
    guard: ImportGuard,
    sess: StorageSession,
    directory: File,
): SubmitResult.Failed? =
    try {
        when (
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
        ) {
            ImportGuard.Recovery.RECOVERED -> SubmitResult.Failed(DesktopStrings.IMPORT_PREV_RECOVERED)
            ImportGuard.Recovery.BUSY,
            ImportGuard.Recovery.UNCONFIRMED,
            -> SubmitResult.Failed(DesktopStrings.IMPORT_PREV_INCOMPLETE)
            ImportGuard.Recovery.NO_MARKER -> null
        }
    } catch (e: IOException) {
        SubmitResult.Failed(ImportUiStrings.importRecoverFailed(e.message ?: e.toString()))
    } catch (e: IllegalStateException) {
        SubmitResult.Failed(ImportUiStrings.importRecoverFailed(e.message ?: e.toString()))
    } catch (e: IllegalArgumentException) {
        SubmitResult.Failed(ImportUiStrings.importRecoverFailed(e.message ?: e.toString()))
    }

private fun AppController.validateImportCreates(decisions: List<Decision>): SubmitResult.Failed? {
    val dataset = currentDataset() ?: return null
    val rules = OperationRules(dataset)
    val invalidCount = decisions.filterIsInstance<Decision.Create>().count { rules.validate(it.draft).isNotEmpty() }
    return if (invalidCount > 0) {
        SubmitResult.Failed(ImportUiStrings.importMissingRequired(invalidCount))
    } else {
        null
    }
}

private fun buildImportDescription(
    prepared: Prepared,
    plan: DuplicatePlan,
): String =
    ImportUiStrings.importSummary(
        insertCount = prepared.insertCount,
        updateCount = prepared.updateCount,
        replacedCount = plan.softDeletes.size,
        supplementedCount = plan.updates.size,
    )

private fun AppController.commitGuardedImport(
    guard: ImportGuard,
    env: ImportEnv,
    payload: ImportCommitPayload,
): SubmitResult =
    try {
        val at = Instant.now()
        val changeSet = payload.changeSet
        if (!guard.begin(payload.prepared, changeSet?.id, at, "desktop")) {
            SubmitResult.Failed(DesktopStrings.IMPORT_PREV_INCOMPLETE)
        } else {
            val keys = payload.decisions.map { it.proposal.transaction.key }
            if (keys.distinct().size != keys.size || keys.any { it in env.linkStore.linkedBankTransactions() }) {
                guard.finish()
                SubmitResult.Failed(DesktopStrings.IMPORT_ALREADY_PROCESSED)
            } else {
                val result = if (changeSet == null) SubmitResult.Applied(emptyMap()) else env.sess.submit(changeSet)
                if (result is SubmitResult.Applied) {
                    finalizeAppliedImport(guard, env, payload, result, at)
                    result
                } else {
                    SubmitResult.Failed(ImportUiStrings.importUnexpectedResult(result.toString()))
                }
            }
        }
    } catch (e: IOException) {
        SubmitResult.Failed(ImportUiStrings.importInterrupted(e.message ?: e.toString()))
    } catch (e: IllegalStateException) {
        SubmitResult.Failed(ImportUiStrings.importInterrupted(e.message ?: e.toString()))
    } catch (e: IllegalArgumentException) {
        SubmitResult.Failed(ImportUiStrings.importInterrupted(e.message ?: e.toString()))
    } finally {
        guard.close()
    }

private fun AppController.finalizeAppliedImport(
    guard: ImportGuard,
    env: ImportEnv,
    payload: ImportCommitPayload,
    result: SubmitResult.Applied,
    at: Instant,
) {
    val links = payload.prepared.links(result.tempKeys, at, "desktop")
    check(links.size == payload.decisions.size) { DesktopStrings.IMPORT_RESOLVE_LINKS_FAILED }
    env.linkStore.append(links)
    guard.finish()
    if (!payload.prepared.isEmpty) {
        val dataset = env.sess.snapshot.toDataset(currentDataDirectory)
        feedPresenters(dataset)
        mutableState.value =
            AppState.Ready(settings.lastDatabasePath.orEmpty(), env.sess.status is SyncStatus.ReadOnly, dataset)
    }
    val written = links.mapTo(HashSet()) { it.bankTx }
    removePendingStatementTransactions(
        env.directory,
        payload.decisions
            .map { it.proposal.transaction }
            .filter { it.key in written }
            .mapTo(HashSet()) { it.inboxKey() },
    )
}
