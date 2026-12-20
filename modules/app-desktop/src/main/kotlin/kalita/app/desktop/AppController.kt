// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.core.Dataset
import kalita.core.FilterCondition
import kalita.core.JournalFilter
import kalita.platform.SecretStore
import kalita.plugin.api.DatabaseContext
import kalita.plugin.api.localizedName
import kalita.plugin.host.PluginRegistry
import kalita.plugin.host.PluginSettingsStore
import kalita.presentation.DictionaryPresenter
import kalita.presentation.FilterPresenter
import kalita.presentation.JournalPresenter
import kalita.presentation.OperationFormPresenter
import kalita.presentation.RatePresenter
import kalita.presentation.SaldoPresenter
import kalita.storage.api.ChangeSet
import kalita.storage.api.ChangeSetBuilder
import kalita.storage.api.DbLocation
import kalita.storage.api.Op
import kalita.storage.api.StorageSession
import kalita.storage.api.SubmitResult
import kalita.storage.api.SyncStatus
import kalita.storage.api.Table
import kalita.storage.local.AgentChannelServer
import kalita.storage.local.LocalStorageProvider
import kalita.storage.local.defaultDataDirectory
import kalita.storage.local.toDataset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

sealed interface AppState {
    data object NoDatabase : AppState

    data class Ready(
        val filePath: String,
        val readOnly: Boolean,
        val dataset: Dataset,
    ) : AppState

    data class Error(
        val message: String,
    ) : AppState
}

sealed interface OpenResult {
    data class Success(
        val readOnly: Boolean,
    ) : OpenResult

    data class Failure(
        val message: String,
    ) : OpenResult
}

/**
 * Application lifecycle manager (dev_plan.md §9.9): opens a database via [LocalStorageProvider],
 * converts its snapshot to a [Dataset], and feeds all presenters. Pure Kotlin — no Qt dependency.
 */
class AppController(
    internal val settings: AppSettings,
    internal val secretStore: SecretStore = DesktopSecretStore,
    /** External plugin jars (`plugins/`); `null` loads built-in plugins only (tests, `--self-test`). */
    externalPluginsDirectory: File? = settings.configDir.resolve("plugins").toFile(),
) {
    internal val mutableState = MutableStateFlow<AppState>(AppState.NoDatabase)
    val state: StateFlow<AppState> = mutableState.asStateFlow()

    val plugins: PluginRegistry =
        PluginRegistry.load(
            AppController::class.java.classLoader,
            externalPluginsDirectory,
            PluginSettingsStore(settings.configDir.resolve("plugins.json").toFile()),
            desktopPluginServices(secretStore) { databaseContext() },
        )

    private val warnings = ConcurrentLinkedQueue<String>()

    /** Non-fatal messages for the shell to show at its next opportunity (a plugin's failed before-close hook, …). */
    fun consumeWarnings(): List<String> = generateSequence { warnings.poll() }.toList()

    internal var session: StorageSession? = null
    internal var agentChannel: AgentChannelServer? = null
    internal var activeNextcloudLocation: DbLocation.Nextcloud? = null
    internal val remoteChangePending = AtomicBoolean(false)
    internal val remoteFocusOperationId = AtomicReference<Long?>(null)
    internal val cloudSummaryState = AtomicReference<CloudReceiptsDesktopSummary?>(null)
    internal val cloudSummaryDirty = AtomicBoolean(false)
    internal val lastCloudTaskThread = AtomicReference<Thread?>(null)
    internal var currentDataDirectory: File? = null

    val journal = JournalPresenter()
    val operationForm = OperationFormPresenter()
    val saldo = SaldoPresenter()
    val filter = FilterPresenter()
    val dictionary = DictionaryPresenter()
    val rate = RatePresenter()

    private var quickFilterConditions: List<FilterCondition> = emptyList()

    /**
     * Commits [newFilter] from the «Фильтр» panel (§6.3, FR-26) and re-applies it to [journal],
     * merged with the quick filter's own conditions (§6.2 "Быстрый фильтр").
     */
    fun applyFilter(newFilter: JournalFilter) {
        filter.setFilter(newFilter)
        recomputeEffectiveFilter(filter, quickFilterConditions, journal, saldo)
    }

    /** Replaces the quick filter's conditions, overriding any matching field from the main panel. */
    fun setQuickFilterConditions(conditions: List<FilterCondition>) {
        quickFilterConditions = conditions
        recomputeEffectiveFilter(filter, quickFilterConditions, journal, saldo)
    }

    @Synchronized
    fun openDatabase(file: File): OpenResult {
        closeDatabase()
        return try {
            val dataDir = defaultDataDirectory(file)
            val sess = LocalStorageProvider.open(DbLocation.Local(file, dataDir))
            session = sess
            currentDataDirectory = dataDir
            val readOnly = sess.status is SyncStatus.ReadOnly
            if (!readOnly) {
                agentChannel = AgentChannelServer.start(file) { changeSet -> applyRemoteChangeSet(changeSet) }
            }
            val dataset = sess.snapshot.toDataset(currentDataDirectory)
            feedPresenters(dataset)
            settings.lastDatabasePath = file.absolutePath
            settings.addRecent(file.absolutePath)
            settings.lastLocationIsNextcloud = false
            mutableState.value = AppState.Ready(file.absolutePath, readOnly, dataset)
            OpenResult.Success(readOnly)
        } catch (e: IOException) {
            recordOpenFailure(e)
        } catch (e: IllegalStateException) {
            recordOpenFailure(e)
        } catch (e: IllegalArgumentException) {
            recordOpenFailure(e)
        }
    }

    private fun recordOpenFailure(e: Throwable): OpenResult.Failure {
        val msg = e.message ?: e.toString()
        mutableState.value = AppState.Error(msg)
        return OpenResult.Failure(msg)
    }

    /** Runs every active plugin's `beforeClose` hook first, then closes the session. */
    @Synchronized
    fun closeDatabase() {
        databaseContext()?.let { db ->
            val failures = runBlocking { plugins.beforeClose(db) }
            for ((descriptor, failure) in failures) warnings += "${descriptor.localizedName()}: ${failure.message}"
        }
        agentChannel?.close()
        agentChannel = null
        session?.close()
        session = null
        activeNextcloudLocation = null
        cloudSummaryState.set(null)
        cloudSummaryDirty.set(true)
        lastCloudTaskThread.set(null)
        currentDataDirectory = null
        mutableState.value = AppState.NoDatabase
    }

    /** What plugins may know about the open database (real local file or Nextcloud local cache copy). */
    fun databaseContext(): DatabaseContext? {
        val ready = mutableState.value as? AppState.Ready
        val dir = currentDataDirectory
        return if (ready == null || dir == null) {
            null
        } else {
            val file =
                if (settings.lastLocationIsNextcloud && !File(ready.filePath).isFile) {
                    File(dir, "server-copy.mdb")
                } else {
                    File(ready.filePath)
                }
            DatabaseContext(File(ready.filePath).name, file, dir)
        }
    }

    @Synchronized
    fun refresh(): Boolean {
        val sess = session ?: return false
        val changed = sess.refresh()
        if (changed) {
            val dataset = sess.snapshot.toDataset(currentDataDirectory)
            feedPresenters(dataset)
            val readOnly = sess.status is SyncStatus.ReadOnly
            mutableState.value = AppState.Ready(settings.lastDatabasePath.orEmpty(), readOnly, dataset)
        }
        return changed
    }

    /** Applies a [ChangeSet] built by a CLI/`kalita mcp` process over the local socket channel. */
    @Synchronized
    fun applyRemoteChangeSet(changeSet: ChangeSet): SubmitResult {
        val sess = session ?: return SubmitResult.Failed("No database open")
        val result = sess.submit(changeSet)
        if (result is SubmitResult.Applied) {
            val addedOpId =
                changeSet.ops
                    .filterIsInstance<Op.Insert>()
                    .lastOrNull { it.table == Table.Operations }
                    ?.let { result.tempKeys[it.tempKey] }
            remoteFocusOperationId.set(addedOpId)
            val dataset = sess.snapshot.toDataset(currentDataDirectory)
            feedPresenters(dataset)
            val readOnly = sess.status is SyncStatus.ReadOnly
            mutableState.value = AppState.Ready(settings.lastDatabasePath.orEmpty(), readOnly, dataset)
            remoteChangePending.set(true)
        }
        return result
    }

    /** Polled by [MainWindow] (the Qt thread); true at most once per remotely-applied change set. */
    fun consumeRemoteChange(): Boolean = remoteChangePending.getAndSet(false)

    @Synchronized
    internal fun submitChange(
        description: String,
        block: (ChangeSetBuilder) -> Unit,
    ): SubmitResult = submitChangeWithId(description, block).first
}
