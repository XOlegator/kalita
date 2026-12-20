// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.agent.api.HttpVisionTransport
import kalita.agent.api.VisionTransport
import kalita.core.AuditStamp
import kalita.core.Dataset
import kalita.i18n.I18n
import kalita.platform.NoopSecretStore
import kalita.platform.SecretStore
import kalita.plugin.api.PluginHttpClient
import kalita.plugin.ratescbr.CbrRatesPlugin
import kalita.presentation.AppStrings
import kalita.presentation.DictionaryPresenter
import kalita.presentation.JournalPresenter
import kalita.presentation.OperationFormPresenter
import kalita.presentation.SaldoPresenter
import kalita.storage.api.ChangeSet
import kalita.storage.api.ChangeSetBuilder
import kalita.storage.api.StorageSession
import kalita.storage.api.SubmitResult
import kalita.storage.api.SyncStatus
import kalita.storage.local.DatabaseSettings
import kalita.storage.local.defaultDataDirectory
import kalita.storage.local.toDataset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.LocalDateTime

sealed interface AndroidAppState {
    data object Loading : AndroidAppState

    data object NoDatabase : AndroidAppState

    data class Ready(
        val readOnly: Boolean,
        val dataset: Dataset,
    ) : AndroidAppState

    data class Error(
        val message: String,
    ) : AndroidAppState
}

/**
 * FR-A1's local half (dev_plan.md Этап 10): "local database in app storage, import/export an
 * `.mdb` from anywhere via the system file picker" — scoped storage gives a picked SAF `Uri` no
 * stable [File] path of its own, and storage-local's locking/backups/history
 * ([kalita.storage.local.DataDirectory]) all assume a real one, so the picked file is copied into
 * [filesDir] once and opened from there — the same [kalita.storage.local.LocalStorageProvider] the
 * desktop app ([kalita.app.desktop.AppController]) uses, so a database either one touches sees the
 * same lock, backups and history as the other. [kalita.storage.local.LocalDatabase] reports
 * [SyncStatus.ReadOnly] by itself whenever a write lock is already held elsewhere, same as the
 * desktop app — every write method (FR-A3/A4) refuses on that status instead of needing its own check.
 *
 * FR-A1 also asks for export back out and for "the last database opens at launch" — there is
 * only ever one local copy ([databaseFile], fixed at `filesDir/Data.mdb`), so "last database"
 * needs no separate bookkeeping (no `SharedPreferences`, unlike the desktop app's
 * `AppSettings.lastDatabasePath`): launch just has to check whether that one file is already
 * there. Reopening it is safe across process restarts — [kalita.storage.local.DatabaseLock]
 * releases its OS [java.nio.channels.FileLock] on close but deliberately leaves the lock file
 * itself on disk, so a fresh process can re-acquire it without issue.
 */
class AndroidAppController(
    internal val filesDir: File,
    internal val secretStore: SecretStore = NoopSecretStore,
    /** Network for the rate source (FR-R12); tests pass a canned one. */
    internal val rateHttpClient: PluginHttpClient = AndroidPluginHttpClient(),
    internal val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /** The one built-in rate source. Android has no plugin registry yet — nothing here can be switched off. */
    internal val rateSource = CbrRatesPlugin()

    /** The name of the rate source, for the load dialog's caption. */
    val rateSourceName: String get() = rateSource.sourceName

    internal var databaseFile: File = resolveActiveLocalDatabaseFile(filesDir)

    private val _state =
        MutableStateFlow(
            if (hasSavedDatabase()) AndroidAppState.Loading else AndroidAppState.NoDatabase,
        )
    val state: StateFlow<AndroidAppState> = _state.asStateFlow()

    /** FR-A7: where the open database stands against the server; `null` while none is open. Only the
     * Nextcloud states ([SyncStatus.Synced]/[SyncStatus.Pending]/[SyncStatus.Offline]/[SyncStatus.Conflicted])
     * are worth showing, see [syncStatusText]. */
    private val _syncStatus = MutableStateFlow<SyncStatus?>(null)
    val syncStatus: StateFlow<SyncStatus?> = _syncStatus.asStateFlow()

    val journal = JournalPresenter()
    val operationForm = OperationFormPresenter()
    val saldo = SaldoPresenter()
    val dictionary = DictionaryPresenter()

    internal var session: StorageSession? = null
    internal var agentDataDirectory: File? = null
    internal var activeNextcloudLocation: kalita.storage.api.DbLocation.Nextcloud? = null

    /** Network seam of [recognizeReceipt]; tests replace it. */
    internal var visionTransport: VisionTransport = HttpVisionTransport
    internal var beforeReceiptPublication: () -> Unit = {}

    init {
        initAndroidLocalization(filesDir)
    }

    /** Persists [choice] (`"system"` or a built-in language tag), updates [I18n], and refreshes open presenters. */
    fun setLanguageChoice(choice: String) {
        AndroidLanguageStore(filesDir).writeChoice(choice)
        I18n.setLanguage(choice)
        session?.let(::publish)
    }

    /** Feeds every presenter from [sess]'s snapshot and publishes a fresh [AndroidAppState.Ready] and [syncStatus]. */
    internal fun publish(sess: StorageSession) {
        val dataset = sess.snapshot.toDataset(defaultDataDirectory(databaseFile))
        journal.load(dataset)
        operationForm.load(dataset)
        saldo.load(dataset)
        dictionary.load(dataset)
        _syncStatus.value = sess.status
        _state.value = AndroidAppState.Ready(sess.status is SyncStatus.ReadOnly, dataset)
    }

    /** Returns whether a previously opened local or Nextcloud database exists for auto-reopening on launch. */
    internal fun hasSavedDatabase(): Boolean =
        rememberedNextcloudLocation() != null || databaseFile.isFile || listLocalDatabases().isNotEmpty()

    internal fun setStateError(message: String) {
        _state.value = AndroidAppState.Error(message)
    }

    internal fun setStateNoDatabase() {
        _state.value = AndroidAppState.NoDatabase
    }

    internal fun setSyncStatus(status: SyncStatus?) {
        _syncStatus.value = status
    }

    /** Sets the base currency for this database ([currencyId]) or returns it to automatic detection (`null`). */
    fun setBaseCurrency(currencyId: Long?) {
        val sess = session ?: return
        DatabaseSettings(defaultDataDirectory(databaseFile)).baseCurrencyId = currencyId
        publish(sess)
    }

    fun closeDatabase() = resetSession(AndroidAppState.NoDatabase)

    @Synchronized
    internal fun resetSession(nextState: AndroidAppState) {
        session?.close()
        session = null
        agentDataDirectory = null
        activeNextcloudLocation = null
        _syncStatus.value = null
        _state.value = nextState
    }

    internal fun submitChange(
        description: String,
        onBuilt: (ChangeSet) -> Unit = {},
        block: (ChangeSetBuilder) -> Unit,
    ): SubmitResult {
        val sess = session
        return when {
            sess == null -> SubmitResult.Failed(AppStrings.NO_DATABASE_OPEN)
            sess.status is SyncStatus.ReadOnly -> SubmitResult.Failed(AppStrings.READ_ONLY_SESSION)
            else -> {
                val audit = AuditStamp(userId = sess.snapshot.auditUserId ?: 1, timestamp = LocalDateTime.now())
                val builder = ChangeSetBuilder(sess.snapshot, audit, "android")
                block(builder)
                val changeSet = builder.build(description)
                onBuilt(changeSet)
                val result = sess.submit(changeSet)
                if (result is SubmitResult.Applied) publish(sess)
                result
            }
        }
    }
}
