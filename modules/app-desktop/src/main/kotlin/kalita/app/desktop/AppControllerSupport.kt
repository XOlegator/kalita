// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.AgentConnectionStore
import kalita.agent.api.AgentSession
import kalita.core.AmountCondition
import kalita.core.AuditStamp
import kalita.core.Dataset
import kalita.core.DateCondition
import kalita.core.FilterCondition
import kalita.core.JournalFilter
import kalita.core.RefCondition
import kalita.core.TextCondition
import kalita.presentation.AppStrings
import kalita.presentation.FilterPresenter
import kalita.presentation.JournalPresenter
import kalita.presentation.SaldoPresenter
import kalita.storage.api.ChangeSet
import kalita.storage.api.ChangeSetBuilder
import kalita.storage.api.StorageSession
import kalita.storage.api.SubmitResult
import kalita.storage.api.SyncStatus
import kalita.storage.local.ChangeHistory
import kalita.storage.local.HistoryEntry
import kalita.storage.local.toDataset
import java.io.File
import java.time.LocalDateTime

internal fun FilterCondition.fieldKey(): String =
    when (this) {
        is DateCondition -> "date"
        is RefCondition -> "ref:$field"
        is AmountCondition -> "amount"
        is TextCondition -> "text:$field"
    }

internal fun recomputeEffectiveFilter(
    filter: FilterPresenter,
    quickFilterConditions: List<FilterCondition>,
    journal: JournalPresenter,
    saldo: SaldoPresenter,
) {
    val quickKeys = quickFilterConditions.map { it.fieldKey() }.toSet()
    val main =
        filter.state.value.filter.conditions
            .filter { it.fieldKey() !in quickKeys }
    val effective = JournalFilter(main + quickFilterConditions)
    journal.applyFilter(effective)
    saldo.setPeriodFilter(effective)
}

internal fun AppController.currentDataset(): Dataset? = (mutableState.value as? AppState.Ready)?.dataset

/** The open database's data, `null` when none is open. */
fun AppController.currentDatabase(): Dataset? = currentDataset()

internal fun AppController.feedPresenters(dataset: Dataset) {
    journal.load(dataset)
    operationForm.load(dataset)
    saldo.load(dataset)
    dictionary.load(dataset)
    rate.load(dataset)
}

internal fun AppController.submitChangeWithId(
    description: String,
    block: (ChangeSetBuilder) -> Unit,
): Pair<SubmitResult, String?> =
    synchronized(this) {
        val sess = session
        when {
            sess == null -> SubmitResult.Failed(AppStrings.NO_DATABASE_OPEN) to null
            sess.status is SyncStatus.ReadOnly -> SubmitResult.Failed(AppStrings.READ_ONLY_SESSION) to null
            else -> {
                val audit = AuditStamp(userId = sess.snapshot.auditUserId ?: 1, timestamp = LocalDateTime.now())
                val builder = ChangeSetBuilder(sess.snapshot, audit, "desktop")
                block(builder)
                val changeSet = builder.build(description)
                val result = sess.submit(changeSet)
                if (result is SubmitResult.Applied) {
                    val dataset = sess.snapshot.toDataset(currentDataDirectory)
                    feedPresenters(dataset)
                    val readOnly = sess.status is SyncStatus.ReadOnly
                    mutableState.value = AppState.Ready(settings.lastDatabasePath.orEmpty(), readOnly, dataset)
                }
                result to changeSet.id.toString()
            }
        }
    }

internal fun <T> AppController.withAgentSession(block: (AgentSession) -> T): T {
    val (sess, dir) =
        synchronized(this) {
            (session ?: error(AppStrings.NO_DATABASE_OPEN)) to
                (currentDataDirectory ?: error(AppStrings.NO_DATABASE_OPEN))
        }
    val guarded =
        object : StorageSession by sess {
            override val snapshot get() =
                synchronized(this@withAgentSession) {
                    check(session === sess) { AppStrings.DATABASE_CLOSED }
                    sess.snapshot
                }
            override val status get() =
                synchronized(this@withAgentSession) {
                    check(session === sess) { AppStrings.DATABASE_CLOSED }
                    sess.status
                }

            override fun submit(change: ChangeSet): SubmitResult =
                synchronized(this@withAgentSession) {
                    check(session === sess) { AppStrings.DATABASE_CLOSED }
                    sess.submit(change)
                }
        }
    return AgentSession
        .borrow(
            guarded,
            dir,
            secretStore = secretStore,
            cloudCacheRoot = AgentSession.defaultCloudCacheRoot(dir),
        ).use(block)
}

/** The currently-open database's agent connection settings, or `null` when no database is open. */
fun AppController.agentConnectionsStore(): AgentConnectionStore? = currentDataDirectory?.let(::AgentConnectionStore)

/** Read history entries from the data directory's history.jsonl (FR-7). */
fun AppController.readHistory(): List<HistoryEntry> {
    val dir = currentDataDirectory ?: return emptyList()
    return ChangeHistory(File(dir, "history.jsonl")).read()
}
