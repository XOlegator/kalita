// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.AgentConnectionStore
import kalita.agent.api.AgentSession
import kalita.agent.api.ApproveInboxTool
import kalita.agent.api.InboxRecovery
import kalita.agent.api.ListInboxTool
import kalita.agent.api.RejectInboxTool
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptProposalStore
import kalita.agent.api.ReceiptReviewModel
import kalita.core.AmountCondition
import kalita.core.AuditStamp
import kalita.core.BudgetTreeService
import kalita.core.CurrencyCatalog
import kalita.core.Dataset
import kalita.core.DateCondition
import kalita.core.DuplicateCheckOptions
import kalita.core.DuplicateControl
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.FilterCondition
import kalita.core.JournalFilter
import kalita.core.MoveResult
import kalita.core.OperationDraft
import kalita.core.RefCondition
import kalita.core.TextCondition
import kalita.platform.SecretStore
import kalita.plugin.api.BankTransaction
import kalita.plugin.api.Categorizer
import kalita.plugin.api.DatabaseContext
import kalita.plugin.api.PluginDescriptor
import kalita.plugin.api.RateSource
import kalita.plugin.api.StatementImporter
import kalita.plugin.host.PluginRegistry
import kalita.plugin.host.PluginSettingsStore
import kalita.plugin.host.RateLoadResult
import kalita.plugin.host.RateLoader
import kalita.plugin.host.RateLookup
import kalita.plugin.reconcile.BankMappingStore
import kalita.plugin.reconcile.BankTransactionInbox
import kalita.plugin.reconcile.CategorizerChain
import kalita.plugin.reconcile.CategoryRuleStore
import kalita.plugin.reconcile.RuleCategorizer
import kalita.plugin.reconcile.Decision
import kalita.plugin.reconcile.HistoryCategorizer
import kalita.plugin.reconcile.ReconLinkStore
import kalita.plugin.reconcile.ReconcileConfig
import kalita.plugin.reconcile.ReconcileWriter
import kalita.plugin.reconcile.ReconciliationReport
import kalita.plugin.reconcile.Reconciler
import kalita.plugin.reconcile.inboxKey
import kalita.plugin.reconcile.key
import kalita.presentation.DictionaryPresenter
import kalita.presentation.FilterPresenter
import kalita.presentation.JournalPresenter
import kalita.presentation.OperationFormPresenter
import kalita.presentation.RatePresenter
import kalita.presentation.SaldoPresenter
import kalita.presentation.Strings
import kalita.storage.api.ChangeSet
import kalita.storage.api.ChangeSetBuilder
import kalita.storage.api.DbLocation
import kalita.storage.api.StorageSession
import kalita.storage.api.SubmitResult
import kalita.storage.api.SyncStatus
import kalita.storage.api.Table
import kalita.storage.api.toOperationColumns
import kalita.storage.local.AgentChannelServer
import kalita.storage.local.LocalStorageProvider
import kalita.storage.local.toDataset
import kalita.storage.local.DatabaseSettings
import kalita.sync.NextcloudCredentials
import kalita.sync.NextcloudStorageProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/** Identifies which journal field a [FilterCondition] belongs to — used to let one source of
 * conditions (the quick filter) override another (the filter panel) for the same field. */
internal fun FilterCondition.fieldKey(): String = when (this) {
    is DateCondition -> "date"
    is RefCondition -> "ref:$field"
    is AmountCondition -> "amount"
    is TextCondition -> "text:$field"
}

sealed interface AppState {
    data object NoDatabase : AppState
    data class Ready(val filePath: String, val readOnly: Boolean, val dataset: Dataset) : AppState
    data class Error(val message: String) : AppState
}

sealed interface OpenResult {
    data class Success(val readOnly: Boolean) : OpenResult
    data class Failure(val message: String) : OpenResult
}

/**
 * Application lifecycle manager (dev_plan.md §9.9): opens a database via [LocalStorageProvider],
 * converts its snapshot to a [Dataset], and feeds all presenters. Pure Kotlin — no Qt dependency.
 */
class AppController(
    private val settings: AppSettings,
    private val secretStore: SecretStore = DesktopSecretStore,
    /** External plugin jars (dev_plan.md §9.11 `plugins/`); `null` loads built-in plugins only (tests, `--self-test`). */
    externalPluginsDirectory: File? = settings.configDir.resolve("plugins").toFile(),
) {
    private val _state = MutableStateFlow<AppState>(AppState.NoDatabase)
    val state: StateFlow<AppState> = _state.asStateFlow()

    /**
     * Built-in plugins (`ServiceLoader` on this classloader: `plugins/backup`, `plugins/import-apibank`)
     * plus external jars (dev_plan.md §9.11, FR-P1). Settings live in the app's config directory,
     * not per database — a plugin is installed once for the user.
     */
    val plugins: PluginRegistry = PluginRegistry.load(
        AppController::class.java.classLoader,
        externalPluginsDirectory,
        PluginSettingsStore(settings.configDir.resolve("plugins.json").toFile()),
        desktopPluginServices(secretStore) { databaseContext() },
    )

    private val warnings = ConcurrentLinkedQueue<String>()

    /** Non-fatal messages for the shell to show at its next opportunity (a plugin's failed before-close hook, …). */
    fun consumeWarnings(): List<String> = generateSequence { warnings.poll() }.toList()

    private var session: StorageSession? = null
    private var agentChannel: AgentChannelServer? = null
    private val remoteChangePending = AtomicBoolean(false)

    /** The data directory the currently open [session] actually uses — a real local path for
     * [DbLocation.Local] (next to the `.mdb` file), [DbLocation.Nextcloud.dataDirectory] for a
     * Nextcloud session. Tracked explicitly rather than re-derived from [AppState.Ready.filePath]
     * (which holds the *remote* path for a Nextcloud session, not a real local path) — see
     * [agentConnectionsStore] and [readHistory], the two callers this used to break for Nextcloud. */
    private var currentDataDirectory: File? = null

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
        recomputeEffectiveFilter()
    }

    /**
     * Replaces the quick filter's conditions. A condition here overrides the main panel's for the
     * same field — there is no live X-Cash to check the original's exact precedence, so this is a
     * decided simplification (document and revisit at stage 0.6).
     */
    fun setQuickFilterConditions(conditions: List<FilterCondition>) {
        quickFilterConditions = conditions
        recomputeEffectiveFilter()
    }

    private fun recomputeEffectiveFilter() {
        val quickKeys = quickFilterConditions.map { it.fieldKey() }.toSet()
        val main = filter.state.value.filter.conditions.filter { it.fieldKey() !in quickKeys }
        val effective = JournalFilter(main + quickFilterConditions)
        journal.applyFilter(effective)
        saldo.setPeriodFilter(effective)
    }

    @Synchronized
    fun openDatabase(file: File): OpenResult {
        closeDatabase()
        return try {
            val dataDir = dataDirectory(file)
            val sess = LocalStorageProvider.open(DbLocation.Local(file, dataDir))
            session = sess
            currentDataDirectory = dataDir
            val readOnly = sess.status is SyncStatus.ReadOnly
            // Only the write-lock holder may answer the channel (dev_plan.md §12.15, FR-AG6) — a
            // read-only session here means another instance already owns it and is (or should be)
            // listening itself; starting our own would just fight it for the same socket path.
            if (!readOnly) agentChannel = AgentChannelServer.start(file) { changeSet -> applyRemoteChangeSet(changeSet) }
            val dataset = sess.snapshot.toDataset(currentDataDirectory)
            feedPresenters(dataset)
            settings.lastDatabasePath = file.absolutePath
            settings.addRecent(file.absolutePath)
            settings.lastLocationIsNextcloud = false
            _state.value = AppState.Ready(file.absolutePath, readOnly, dataset)
            OpenResult.Success(readOnly)
        } catch (e: Exception) {
            val msg = e.message ?: e.toString()
            _state.value = AppState.Error(msg)
            OpenResult.Failure(msg)
        }
    }

    /**
     * Runs every active plugin's `beforeClose` hook first (dev_plan.md §9.11 `LifecycleHook` — the
     * backup plugin copies the file here, while it is still consistent and locked by us), then
     * closes the session. A failing hook becomes a warning ([consumeWarnings]), never a reason
     * to keep the database open.
     */
    @Synchronized
    fun closeDatabase() {
        databaseContext()?.let { db ->
            val failures = runBlocking { plugins.beforeClose(db) }
            for ((descriptor, failure) in failures) warnings += "${descriptor.displayName}: ${failure.message}"
        }
        agentChannel?.close()
        agentChannel = null
        session?.close()
        session = null
        currentDataDirectory = null
        _state.value = AppState.NoDatabase
    }

    /**
     * What plugins may know about the open database ([kalita.plugin.api.PluginHost.database]):
     * the real file for a local session, the device-local server copy for a Nextcloud one — both
     * are complete `.mdb` files a backup can copy.
     */
    fun databaseContext(): DatabaseContext? {
        val ready = _state.value as? AppState.Ready ?: return null
        val dir = currentDataDirectory ?: return null
        val file = if (settings.lastLocationIsNextcloud && !File(ready.filePath).isFile) File(dir, "server-copy.mdb") else File(ready.filePath)
        return DatabaseContext(File(ready.filePath).name, file, dir)
    }

    /**
     * Device-local cache directory for one Nextcloud location (dev_plan.md §9.4: "для Nextcloud —
     * `oc:fileid` + адрес сервера"; simplified here to a hash of server+path — a stable `oc:fileid`
     * would need its own `PROPFIND` this doesn't bother with yet, and server+path is already unique
     * per database).
     */
    private fun nextcloudCacheDirectory(server: String, remotePath: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest("$server|$remotePath".toByteArray())
        val hash = digest.joinToString("") { "%02x".format(it) }.take(32)
        return settings.configDir.resolve("nextcloud-cache").resolve(hash).toFile()
    }

    /**
     * FR-S1 "Переместить базу в Nextcloud": uploads the currently open local database as the
     * initial server copy, then opens that same network location in its place. [credentials] are
     * remembered afterward ([rememberNextcloudLocation]) — [tryAutoOpenLastNextcloud] reopens the
     * same location without asking to log in again on a later restart.
     */
    @Synchronized
    fun moveToNextcloud(credentials: NextcloudCredentials, remotePath: String): OpenResult {
        val currentFile = (_state.value as? AppState.Ready)?.filePath?.let(::File)
            ?: return OpenResult.Failure("Нет открытой локальной базы")
        val location = DbLocation.Nextcloud(
            credentials.server, credentials.loginName, credentials.appPassword, remotePath,
            nextcloudCacheDirectory(credentials.server, remotePath),
        )
        return when (val move = NextcloudStorageProvider.moveLocalDatabaseToNextcloud(currentFile, location)) {
            is NextcloudStorageProvider.MoveResult.Moved -> openNextcloudLocation(location)
            is NextcloudStorageProvider.MoveResult.AlreadyExistsOnServer -> OpenResult.Failure("На сервере уже есть файл по этому пути")
            is NextcloudStorageProvider.MoveResult.Failed -> OpenResult.Failure(move.reason)
        }
    }

    /** FR-S2 "Открыть базу из Nextcloud" — on another device, or the first time this one sees this location. */
    @Synchronized
    fun openFromNextcloud(credentials: NextcloudCredentials, remotePath: String): OpenResult {
        val location = DbLocation.Nextcloud(
            credentials.server, credentials.loginName, credentials.appPassword, remotePath,
            nextcloudCacheDirectory(credentials.server, remotePath),
        )
        return openNextcloudLocation(location)
    }

    private fun openNextcloudLocation(location: DbLocation.Nextcloud): OpenResult {
        closeDatabase()
        return try {
            val sess = NextcloudStorageProvider.open(location)
            session = sess
            currentDataDirectory = location.dataDirectory
            val readOnly = sess.status is SyncStatus.ReadOnly
            val dataset = sess.snapshot.toDataset(currentDataDirectory)
            feedPresenters(dataset)
            _state.value = AppState.Ready(location.remotePath, readOnly, dataset)
            rememberNextcloudLocation(location)
            OpenResult.Success(readOnly)
        } catch (e: Exception) {
            val msg = e.message ?: e.toString()
            _state.value = AppState.Error(msg)
            OpenResult.Failure(msg)
        }
    }

    /** Called once a Nextcloud session actually opens — covers [moveToNextcloud], [openFromNextcloud]
     * and [tryAutoOpenLastNextcloud]'s own reuse of a previous one alike, so a later restart finds
     * it again (dev_plan.md NFR-8's fix: the app password no longer lives in memory only). */
    private fun rememberNextcloudLocation(location: DbLocation.Nextcloud) {
        secretStore.put(secretKey(location.server, location.loginName), location.appPassword)
        settings.nextcloudServer = location.server
        settings.nextcloudLoginName = location.loginName
        settings.nextcloudRemotePath = location.remotePath
        settings.lastLocationIsNextcloud = true
    }

    private fun secretKey(server: String, loginName: String) = "nextcloud|$server|$loginName"

    /**
     * FR-S2 at startup ([Main.kt][kalita.app.desktop.MainKt]): if the last-opened location was
     * Nextcloud and [secretStore] still has its password, reopens it without asking the user to
     * log in again. Returns `null` (not attempted, not failed) when no Nextcloud location was
     * remembered or no password is available — the caller falls back to the existing
     * [AppSettings.lastDatabasePath] logic exactly as if this method didn't exist.
     */
    @Synchronized
    fun tryAutoOpenLastNextcloud(): OpenResult? {
        if (!settings.lastLocationIsNextcloud) return null
        val server = settings.nextcloudServer ?: return null
        val loginName = settings.nextcloudLoginName ?: return null
        val remotePath = settings.nextcloudRemotePath ?: return null
        val password = secretStore.get(secretKey(server, loginName)) ?: return null
        return openNextcloudLocation(DbLocation.Nextcloud(server, loginName, password, remotePath, nextcloudCacheDirectory(server, remotePath)))
    }

    @Synchronized
    fun refresh(): Boolean {
        val sess = session ?: return false
        val changed = sess.refresh()
        if (changed) {
            val dataset = sess.snapshot.toDataset(currentDataDirectory)
            feedPresenters(dataset)
            val readOnly = sess.status is SyncStatus.ReadOnly
            _state.value = AppState.Ready(settings.lastDatabasePath ?: "", readOnly, dataset)
        }
        return changed
    }

    /**
     * Applies a [ChangeSet] built by a `kalita` CLI/`kalita mcp` process talking through the local
     * channel (dev_plan.md §12.15, FR-AG6: [kalita.storage.local.AgentChannelServer] calls this as
     * its handler). Runs on that process's own connection thread, not the Qt thread — only touches
     * plain Kotlin state here ([session], the presenters, [_state]), never a `QWidget` directly;
     * [MainWindow] notices [consumeRemoteChange] on its own poll timer (the Qt thread) and repaints
     * from there, the same way [onRefresh][kalita.app.desktop.MainWindow] already does after F5.
     */
    @Synchronized
    fun applyRemoteChangeSet(changeSet: ChangeSet): SubmitResult {
        val sess = session ?: return SubmitResult.Failed("No database open")
        val result = sess.submit(changeSet)
        if (result is SubmitResult.Applied) {
            val dataset = sess.snapshot.toDataset(currentDataDirectory)
            feedPresenters(dataset)
            val readOnly = sess.status is SyncStatus.ReadOnly
            _state.value = AppState.Ready(settings.lastDatabasePath ?: "", readOnly, dataset)
            remoteChangePending.set(true)
        }
        return result
    }

    /** Polled by [MainWindow] (the Qt thread); true at most once per remotely-applied change set. */
    fun consumeRemoteChange(): Boolean = remoteChangePending.getAndSet(false)

    /**
     * The currently-open database's agent connection settings (dev_plan.md §12.14/§12.15, FR-AG5,
     * backing [AgentConnectionsDialog]) — `null` when no database is open, same as every other
     * per-database accessor here.
     */
    fun agentConnectionsStore(): AgentConnectionStore? {
        val dir = currentDataDirectory ?: return null
        return AgentConnectionStore(dir)
    }

    private fun <T> withAgentSession(block: (AgentSession) -> T): T {
        val (sess, dir) = synchronized(this) {
            (session ?: error("Нет открытой базы")) to (currentDataDirectory ?: error("Нет открытой базы"))
        }
        val guarded = object : StorageSession by sess {
            override val snapshot get() = synchronized(this@AppController) {
                check(session === sess) { "База закрыта" }
                sess.snapshot
            }
            override val status get() = synchronized(this@AppController) {
                check(session === sess) { "База закрыта" }
                sess.status
            }
            override fun submit(change: ChangeSet): SubmitResult = synchronized(this@AppController) {
                check(session === sess) { "База закрыта" }
                sess.submit(change)
            }
        }
        return AgentSession.borrow(guarded, dir).use(block)
    }

    fun agentInbox(): JsonObject = withAgentSession { ListInboxTool(it).execute() }

    fun agentInboxRecovery(): JsonObject = withAgentSession { InboxRecovery(it).list() }

    fun resolveAgentInbox(id: String, committed: Boolean): JsonObject = withAgentSession {
        check(!it.readOnly) { "База открыта только для чтения" }
        InboxRecovery(it).resolve(id, committed)
    }

    /** The draft of the pending «Входящие» entry [id]; `null` when there is no such pending entry. */
    fun agentInboxDraft(id: String): OperationDraft? = withAgentSession { ApproveInboxTool(it).pendingDraft(id) }

    /** The drafts of the pending «Входящие» entries [ids] in order; `null` when any is missing or not pending. */
    fun agentInboxDrafts(ids: List<String>): List<OperationDraft>? = withAgentSession { ApproveInboxTool(it).pendingDrafts(ids) }

    /** What the duplicate control (dev_plan.md «Контроль дублей») asks about that draft before it is confirmed. */
    fun agentInboxDuplicateReport(id: String): DuplicateReport? = withAgentSession { ApproveInboxTool(it).duplicateReport(id) }

    /** What the duplicate control asks about [ids] before they are confirmed together. */
    fun agentInboxDuplicateReport(ids: List<String>): DuplicateReport? = withAgentSession { ApproveInboxTool(it).duplicateReport(ids) }

    /**
     * «Подтвердить»: commits the pending draft [id]. [plan] is the duplicate control's answer
     * ([kalita.core.DuplicateSession.plan]) — by default the draft as it is; a plan may instead
     * replace journal rows with it or leave them, filled in, in place of it.
     */
    fun approveAgentInbox(id: String, plan: DuplicatePlan = DuplicatePlan(inserts = setOf(0))): JsonObject =
        approveAgentInbox(listOf(id), plan)

    /** «Подтвердить»: commits all pending drafts [ids] in one change set using [plan]. */
    fun approveAgentInbox(ids: List<String>, plan: DuplicatePlan = DuplicatePlan(inserts = ids.indices.toSet())): JsonObject {
        return withAgentSession { agent ->
            check(!agent.readOnly) { "База открыта только для чтения" }
            try {
                ApproveInboxTool(agent).executeBatch(ids, plan)
            } finally {
                synchronized(this) {
                    val sess = session
                    val current = _state.value as? AppState.Ready
                    if (sess != null && current != null) {
                        val dataset = sess.snapshot.toDataset(currentDataDirectory)
                        feedPresenters(dataset)
                        _state.value = current.copy(readOnly = sess.status is SyncStatus.ReadOnly, dataset = dataset)
                    }
                }
            }
        }
    }

    fun rejectAgentInbox(id: String): JsonObject = withAgentSession { RejectInboxTool(it).execute(id) }

    fun rejectAgentInbox(ids: List<String>): JsonObject = withAgentSession { RejectInboxTool(it).executeBatch(ids) }

    // --- Dictionary CRUD (FR-10…FR-14) ---

    fun addAccount(name: String, closedOn: LocalDate? = null): SubmitResult {
        var key: kalita.storage.api.TempKey? = null
        val result = submitChange("Добавить счёт «$name»") { builder ->
            key = builder.nextTempKey()
            builder.insert(Table.Accounts, checkNotNull(key), mapOf("Name" to name))
        }
        if (result is SubmitResult.Applied && closedOn != null) {
            key?.let { result.tempKeys[it] }?.let { setAccountClosingDate(it, closedOn) }
        }
        return result
    }

    /** Sets or clears (`closedOn == null`) an account's closing date in per-database Kalita settings. */
    @Synchronized
    fun setAccountClosingDate(accountId: Long, closedOn: LocalDate?) {
        val sess = session ?: return
        val dir = currentDataDirectory ?: return
        DatabaseSettings(dir).setAccountClosingDate(accountId, closedOn)
        val current = _state.value as? AppState.Ready ?: return
        val dataset = sess.snapshot.toDataset(dir)
        feedPresenters(dataset)
        _state.value = current.copy(dataset = dataset)
    }

    fun updateAccount(id: Long, name: String): SubmitResult = submitChange("Изменить счёт") { builder ->
        builder.update(Table.Accounts, id, mapOf("Name" to name))
    }

    fun softDeleteAccount(id: Long): SubmitResult = submitChange("Удалить счёт") { builder ->
        builder.softDelete(Table.Accounts, id)
    }

    fun restoreAccount(id: Long): SubmitResult = submitChange("Восстановить счёт") { builder ->
        builder.restore(Table.Accounts, id)
    }

    fun addCounterparty(name: String): SubmitResult = submitChange("Добавить «$name»") { builder ->
        builder.insert(Table.People, builder.nextTempKey(), mapOf("Name" to name))
    }

    fun updateCounterparty(id: Long, name: String): SubmitResult = submitChange("Изменить кто/кому") { builder ->
        builder.update(Table.People, id, mapOf("Name" to name))
    }

    fun softDeleteCounterparty(id: Long): SubmitResult = submitChange("Удалить кто/кому") { builder ->
        builder.softDelete(Table.People, id)
    }

    fun restoreCounterparty(id: Long): SubmitResult = submitChange("Восстановить кто/кому") { builder ->
        builder.restore(Table.People, id)
    }

    /**
     * Adds a currency with everything it needs to be usable at once: a code ([CurrencyCatalog]
     * derives it from the name when [cbId] is blank — a rate source finds the currency by it) and,
     * when [rate] is given, its first `Course` row on [rateDate], in the same change set.
     */
    fun addCurrency(name: String, cbId: String?, rate: Double? = null, rateDate: LocalDate = LocalDate.now()): SubmitResult =
        submitChange("Добавить валюту «$name»") { builder ->
            val key = builder.nextTempKey()
            builder.insert(Table.Currencies, key, buildMap {
                put("Name", name)
                put("CB_ID", CurrencyCatalog.codeOrSuggestion(name, cbId))
            })
            if (rate != null && rate > 0.0) {
                builder.insert(Table.Rates, builder.nextTempKey(), mapOf("Currency_ID" to key, "Date" to rateDate.atStartOfDay(), "Course" to rate))
            }
        }

    /** The rate in force on [date] for a currency not added yet, from the first active rate source («Из Интернета» in the add form). */
    fun lookupNewCurrencyRate(name: String, cbId: String?, date: LocalDate = LocalDate.now()): RateLookup {
        val (descriptor, source) = rateSources().firstOrNull() ?: return RateLookup.Unavailable(Strings.RATE_LOAD_NO_SOURCE)
        val dataset = currentDataset() ?: return RateLookup.Unavailable("Нет открытой базы")
        return runBlocking { RateLoader.quoteForNewCurrency(source, plugins.hostFor(descriptor.id), dataset, name, cbId, date) }
    }

    fun updateCurrency(id: Long, name: String, cbId: String?): SubmitResult = submitChange("Изменить валюту") { builder ->
        builder.update(Table.Currencies, id, mapOf("Name" to name, "CB_ID" to cbId))
    }

    fun softDeleteCurrency(id: Long): SubmitResult = submitChange("Удалить валюту") { builder ->
        builder.softDelete(Table.Currencies, id)
    }

    fun restoreCurrency(id: Long): SubmitResult = submitChange("Восстановить валюту") { builder ->
        builder.restore(Table.Currencies, id)
    }

    // --- Budget items (FR-11, §5.4) ---

    fun addBudgetItem(parentId: Long?, name: String): SubmitResult = submitChange("Добавить статью «$name»") { builder ->
        builder.insert(Table.BudgetItems, builder.nextTempKey(), buildMap {
            put("Name", name)
            put("Parent_ID", parentId)
        })
    }

    fun updateBudgetItem(id: Long, name: String): SubmitResult = submitChange("Изменить статью") { builder ->
        builder.update(Table.BudgetItems, id, mapOf("Name" to name))
    }

    fun softDeleteBudgetItem(id: Long): SubmitResult = submitChange("Удалить статью") { builder ->
        builder.softDelete(Table.BudgetItems, id)
    }

    fun restoreBudgetItem(id: Long): SubmitResult = submitChange("Восстановить статью") { builder ->
        builder.restore(Table.BudgetItems, id)
    }

    fun moveBudgetItemUp(id: Long): SubmitResult {
        val dataset = currentDataset() ?: return SubmitResult.Failed("Нет открытой базы")
        val service = BudgetTreeService(dataset)
        return when (val result = service.moveUp(id)) {
            is MoveResult.Ok -> submitChange("Переместить статью вверх") { builder ->
                builder.applyTreeChanges(result.changes)
            }
            MoveResult.AlreadyAtBound -> SubmitResult.Failed("Элемент уже вверху")
            MoveResult.Protected -> SubmitResult.Failed("Корневая статья типа операции защищена")
            MoveResult.ItemNotFound -> SubmitResult.Failed("Элемент не найден")
            else -> SubmitResult.Failed("Операция невозможна")
        }
    }

    fun moveBudgetItemDown(id: Long): SubmitResult {
        val dataset = currentDataset() ?: return SubmitResult.Failed("Нет открытой базы")
        val service = BudgetTreeService(dataset)
        return when (val result = service.moveDown(id)) {
            is MoveResult.Ok -> submitChange("Переместить статью вниз") { builder ->
                builder.applyTreeChanges(result.changes)
            }
            MoveResult.AlreadyAtBound -> SubmitResult.Failed("Элемент уже внизу")
            MoveResult.Protected -> SubmitResult.Failed("Корневая статья типа операции защищена")
            MoveResult.ItemNotFound -> SubmitResult.Failed("Элемент не найден")
            else -> SubmitResult.Failed("Операция невозможна")
        }
    }

    fun moveBudgetItem(id: Long, newParentId: Long?): SubmitResult {
        val dataset = currentDataset() ?: return SubmitResult.Failed("Нет открытой базы")
        val service = BudgetTreeService(dataset)
        return when (val result = service.move(id, newParentId)) {
            is MoveResult.Ok -> submitChange("Переместить статью") { builder ->
                builder.applyTreeChanges(result.changes)
            }
            MoveResult.WouldCycle -> SubmitResult.Failed("Нельзя переместить в собственное поддерево")
            MoveResult.SameParent -> SubmitResult.Failed("Элемент уже в этом узле")
            MoveResult.Protected -> SubmitResult.Failed("Корневая статья типа операции защищена")
            MoveResult.ItemNotFound -> SubmitResult.Failed("Элемент не найден")
            else -> SubmitResult.Failed("Операция невозможна")
        }
    }

    // --- Exchange rates (FR-12, §5.5) ---

    fun addRate(currencyId: Long, date: LocalDate, value: Double): SubmitResult =
        submitChange("Добавить курс") { builder ->
            builder.insert(Table.Rates, builder.nextTempKey(), mapOf(
                "Currency_ID" to currencyId,
                "Date" to date.atStartOfDay(),
                "Course" to value,
            ))
        }

    fun updateRate(id: Long, currencyId: Long, date: LocalDate, value: Double): SubmitResult =
        submitChange("Изменить курс") { builder ->
            builder.update(Table.Rates, id, mapOf(
                "Currency_ID" to currencyId,
                "Date" to date.atStartOfDay(),
                "Course" to value,
            ))
        }

    fun hardDeleteRate(id: Long): SubmitResult = submitChange("Удалить курс") { builder ->
        builder.hardDelete(Table.Rates, id)
    }

    // --- Operations (FR-20…FR-22) ---

    /**
     * Adds a new operation; [duplicates] is the duplicate control's plan ([kalita.core.DuplicateSession.plan])
     * — rows to soft-delete (a replacement) and fields to fill in (an enrichment) go into the same
     * change set, so the whole answer is undoable as one. [plan.inserts] names the drafts to write;
     * an empty plan with insert 0 absent means the draft was merged into existing rows instead.
     */
    fun addOperation(draft: OperationDraft, plan: DuplicatePlan = DuplicatePlan(inserts = setOf(0))): SubmitResult =
        submitChange(if (plan.updates.isEmpty() && plan.softDeletes.isEmpty()) "Добавить операцию" else "Добавить операцию (контроль дублей)") { builder ->
            if (0 in plan.inserts || plan.isEmpty) builder.insert(Table.Operations, builder.nextTempKey(), draft.toOperationColumns())
            applyDuplicatePlan(builder, plan)
        }

    fun updateOperation(id: Long, draft: OperationDraft, plan: DuplicatePlan = DuplicatePlan()): SubmitResult =
        submitChange(if (plan.updates.isEmpty() && plan.softDeletes.isEmpty()) "Изменить операцию" else "Изменить операцию (контроль дублей)") { builder ->
            builder.update(Table.Operations, id, draft.toOperationColumns())
            applyDuplicatePlan(builder, plan)
        }

    private fun applyDuplicatePlan(builder: ChangeSetBuilder, plan: DuplicatePlan) {
        for (row in plan.softDeletes) builder.softDelete(Table.Operations, row)
        for ((row, fields) in plan.updates) builder.update(Table.Operations, row, fields.mapKeys { it.key.column })
    }

    fun softDeleteOperations(ids: List<Long>): SubmitResult =
        submitChange("Удалить операции (${ids.size})") { builder ->
            for (id in ids) builder.softDelete(Table.Operations, id)
        }

    fun restoreOperations(ids: List<Long>): SubmitResult =
        submitChange("Восстановить операции (${ids.size})") { builder ->
            for (id in ids) builder.restore(Table.Operations, id)
        }

    // --- Base currency (kept outside the database, see DatabaseSettings) ---

    /** The base currency in effect, and whether the user set it (`true`) or it was detected. */
    fun baseCurrency(): Pair<Long?, Boolean> {
        val dataset = currentDataset() ?: return null to false
        return dataset.detectBaseCurrency() to (dataset.explicitBaseCurrency() != null)
    }

    /** Sets the base currency for this database ([currencyId]) or returns it to automatic detection (`null`). */
    @Synchronized
    fun setBaseCurrency(currencyId: Long?) {
        val sess = session ?: return
        val dir = currentDataDirectory ?: return
        DatabaseSettings(dir).baseCurrencyId = currencyId
        val current = _state.value as? AppState.Ready ?: return
        val dataset = sess.snapshot.toDataset(dir)
        feedPresenters(dataset)
        _state.value = current.copy(dataset = dataset)
    }

    // --- Duplicate control (dev_plan.md «Контроль дублей») ---

    /** The open database's duplicate control options, or the defaults when none is open. */
    fun duplicateOptions(): DuplicateCheckOptions =
        currentDataDirectory?.let { DatabaseSettings(it).duplicateOptions() } ?: DuplicateCheckOptions.DEFAULT

    @Synchronized
    fun setDuplicateOptions(options: DuplicateCheckOptions) {
        val dir = currentDataDirectory ?: return
        DatabaseSettings(dir).setDuplicateOptions(options)
    }

    /** Every purchase in [from]..[to] that looks like it was entered more than once (dev_plan.md «Проверка периода»). */
    fun scanDuplicates(from: java.time.LocalDate, to: java.time.LocalDate): kalita.core.DuplicateScan =
        currentDataset()?.let { DuplicateControl.scan(it, from, to, duplicateOptions()) } ?: kalita.core.DuplicateScan(emptyList(), false)

    // --- Rates from the Internet (dev_plan.md FR-R12) ---

    /** Rate sources among the active plugins, for «Курсы из Интернета…». */
    fun rateSources(): List<Pair<PluginDescriptor, RateSource>> = plugins.extensions<RateSource>()

    /** Asks [sourceId] for rates of the period and compares them with the database; nothing is written yet. */
    fun planRateLoad(sourceId: String, from: LocalDate, to: LocalDate): RateLoadResult {
        val source = rateSources().firstOrNull { it.first.id == sourceId }?.second
            ?: return RateLoadResult.Refused(Strings.RATE_LOAD_NO_SOURCE)
        val dataset = currentDataset() ?: return RateLoadResult.Refused("Нет открытой базы")
        return try {
            runBlocking { RateLoader.plan(source, plugins.hostFor(sourceId), dataset, from, to) }
        } catch (e: Exception) {
            RateLoadResult.Refused(Strings.rateLoadFailed(source.sourceName, e.message ?: e.toString()))
        }
    }

    /** Writes a [planRateLoad] result as one change set — one entry in the history, undoable as one. */
    fun applyRateLoad(plan: RateLoadResult.Plan): SubmitResult =
        submitChange("Загрузка курсов валют") { plan.applyTo(it) }

    // --- Bank statement import (dev_plan.md §11, FR-B1…FR-B6) ---

    /** Statement importers among the active plugins, for the «Плагины» menu and the file-type filter. */
    fun statementImporters(): List<Pair<PluginDescriptor, StatementImporter>> = plugins.extensions<StatementImporter>()

    /** Runs [importerId]'s importer over [file]; a parse problem comes back as a message, not an exception. */
    fun readStatement(importerId: String, file: File): Result<List<BankTransaction>> {
        val importer = statementImporters().firstOrNull { it.first.id == importerId }?.second
            ?: return Result.failure(IllegalStateException("Плагин импорта «$importerId» не активен"))
        return runCatching { runBlocking { importer.import(file.readBytes(), file.name) } }
    }

    fun bankMappings(): BankMappingStore? = currentDataDirectory?.let(::BankMappingStore)

    fun reconLinks(): ReconLinkStore? = currentDataDirectory?.let(::ReconLinkStore)

    fun bankInbox(): BankTransactionInbox? = currentDataDirectory?.let(::BankTransactionInbox)

    @Synchronized
    fun enqueueStatement(transactions: List<BankTransaction>) {
        val inbox = bankInbox() ?: error("Нет открытой базы")
        val linked = reconLinks()?.linkedBankTransactions().orEmpty()
        inbox.add(transactions.filterNot { it.key in linked })
    }

    @Synchronized
    fun pendingStatements(): List<BankTransaction> {
        val inbox = bankInbox() ?: error("Нет открытой базы")
        val linked = reconLinks()?.linkedBankTransactions().orEmpty()
        return inbox.read().filterNot { it.key in linked }
    }

    /** The user's categorization rules (§11.3 step 5), stored next to the database. */
    fun categoryRules(): CategoryRuleStore? = currentDataDirectory?.let(::CategoryRuleStore)

    /**
     * §11.3 over the current dataset for one (bank account → [accountId], currency → [currencyId])
     * pair, skipping what earlier imports already linked (FR-B6). New drafts are categorized by
     * the user's own rules first, then plugin [Categorizer]s, then the journal's own history.
     */
    fun reconcile(transactions: List<BankTransaction>, accountId: Long, currencyId: Long, config: ReconcileConfig = ReconcileConfig()): ReconciliationReport {
        val dataset = currentDataset() ?: return ReconciliationReport(emptyList(), emptyList(), 0, 0, null)
        val links = reconLinks()
        val userRules = RuleCategorizer(categoryRules()?.read().orEmpty(), dataset)
        val categorizer = CategorizerChain(listOf(userRules) + plugins.extensions<Categorizer>().map { it.second } + HistoryCategorizer(dataset))
        return runBlocking {
            Reconciler(dataset, config = config, categorizer = categorizer).reconcile(
                transactions, accountId, currencyId,
                links?.linkedBankTransactions().orEmpty(), links?.linkedRows().orEmpty(),
            )
        }
    }

    /**
     * Applies the user's [decisions] as **one** change set (new operations, explicit account moves,
     * the duplicate control's [duplicates] plan: replaced rows and enrichment) and records the
     * links — created rows' ids come from the commit result. Link-only decisions need no commit at
     * all. Returns the change set's result, or `Applied(empty)` when nothing had to be written.
     */
    @Synchronized
    fun applyImport(decisions: List<Decision>, accountId: Long, duplicates: DuplicatePlan = DuplicatePlan()): SubmitResult {
        val sess = session ?: return SubmitResult.Failed("Нет открытой базы")
        val linkStore = reconLinks() ?: return SubmitResult.Failed("Нет открытой базы")
        if (decisions.isEmpty()) return SubmitResult.Applied(emptyMap())
        val directory = currentDataDirectory ?: return SubmitResult.Failed("Нет открытой базы")
        val guard = kalita.plugin.reconcile.ImportGuard(directory)
        try {
            when (guard.recover { id ->
                if (sess.status != SyncStatus.Local) null else
                    kalita.storage.local.ChangeHistory(File(directory, "history.jsonl")).read()
                        .singleOrNull { it.changeSet.id == id }?.tempKeys
            }) {
                kalita.plugin.reconcile.ImportGuard.Recovery.RECOVERED -> return SubmitResult.Failed("Предыдущий импорт восстановлен. Обновите сверку.")
                kalita.plugin.reconcile.ImportGuard.Recovery.BUSY, kalita.plugin.reconcile.ImportGuard.Recovery.UNCONFIRMED ->
                    return SubmitResult.Failed("Предыдущий импорт не завершён или выполняется. Проверьте журнал и банковские связи перед восстановлением.")
                kalita.plugin.reconcile.ImportGuard.Recovery.NO_MARKER -> Unit
            }
        } catch (e: Exception) {
            return SubmitResult.Failed("Не удалось восстановить импорт; проверьте журнал и банковские связи: ${e.message ?: e}")
        }
        currentDataset()?.let { dataset ->
            val rules = kalita.core.OperationRules(dataset)
            val invalid = decisions.filterIsInstance<Decision.Create>().filter { rules.validate(it.draft).isNotEmpty() }
            if (invalid.isNotEmpty()) return SubmitResult.Failed("Не заполнены обязательные поля у ${invalid.size} новых операций")
        }
        val audit = AuditStamp(userId = sess.snapshot.auditUserId ?: 1, timestamp = LocalDateTime.now())
        val builder = ChangeSetBuilder(sess.snapshot, audit, "desktop")
        val prepared = ReconcileWriter.prepare(builder, decisions, accountId)
        // Rows the import itself moves are off limits for the enrichment — one column, one answer.
        val movedRows = decisions.filterIsInstance<Decision.MoveToAccount>().mapTo(HashSet()) { it.operation.id }
        val plan = DuplicatePlan(duplicates.inserts, duplicates.softDeletes, duplicates.updates.filterKeys { it !in movedRows })
        applyDuplicatePlan(builder, plan)
        val hasChanges = !prepared.isEmpty || !plan.isEmpty
        if (hasChanges && sess.status is SyncStatus.ReadOnly) return SubmitResult.Failed("База открыта только для чтения")
        val description = buildString {
            append("Импорт выписки")
            if (prepared.insertCount > 0) append(": новых операций ${prepared.insertCount}")
            if (prepared.updateCount > 0) append(if (prepared.insertCount > 0) ", " else ": ").append("перенесено на счёт ${prepared.updateCount}")
            if (plan.softDeletes.isNotEmpty()) append(if (prepared.insertCount + prepared.updateCount > 0) ", " else ": ").append("заменено дублей ${plan.softDeletes.size}")
            if (plan.updates.isNotEmpty()) append(if (prepared.insertCount + prepared.updateCount + plan.softDeletes.size > 0) ", " else ": ").append("дополнено записей ${plan.updates.size}")
        }
        val changeSet = if (!hasChanges) null else builder.build(description)
        val at = Instant.now()
        try {
            if (!guard.begin(prepared, changeSet?.id, at, "desktop")) return SubmitResult.Failed("Предыдущий импорт не завершён или выполняется. Проверьте журнал и банковские связи перед восстановлением.")
            val keys = decisions.map { it.proposal.transaction.key }
            if (keys.distinct().size != keys.size || keys.any { it in linkStore.linkedBankTransactions() }) {
                guard.finish()
                return SubmitResult.Failed("Строки выписки уже обработаны или повторяются. Обновите сверку.")
            }
            val result = if (!hasChanges) {
                SubmitResult.Applied(emptyMap())
            } else {
                sess.submit(checkNotNull(changeSet))
            }
            if (result is SubmitResult.Applied) {
                val links = prepared.links(result.tempKeys, at, "desktop")
                check(links.size == decisions.size) { "Не удалось определить все созданные операции" }
                linkStore.append(links)
                guard.finish()
                if (!prepared.isEmpty) {
                    val dataset = sess.snapshot.toDataset(currentDataDirectory)
                    feedPresenters(dataset)
                    _state.value = AppState.Ready(settings.lastDatabasePath ?: "", sess.status is SyncStatus.ReadOnly, dataset)
                }
                val written = links.mapTo(HashSet()) { it.bankTx }
                bankInbox()?.remove(decisions.map { it.proposal.transaction }.filter { it.key in written }.mapTo(HashSet()) { it.inboxKey() })
                return result
            }
            return SubmitResult.Failed("Результат импорта: $result. Проверьте журнал и банковские связи перед восстановлением.")
        } catch (e: Exception) {
            return SubmitResult.Failed("Импорт прерван; проверьте журнал и банковские связи: ${e.message ?: e}")
        } finally {
            guard.close()
        }
    }

    /** Read history entries from the data directory's history.jsonl (FR-7). Nextcloud sessions
     * have no `history.jsonl` yet (dev_plan.md §10 doesn't give `sync` its own `ChangeHistory` —
     * a separate, later gap) — [currentDataDirectory] still points at the right folder for one,
     * `ChangeHistory.read()` on a file that doesn't exist there just answers an empty list. */
    fun readHistory(): List<kalita.storage.local.HistoryEntry> {
        val dir = currentDataDirectory ?: return emptyList()
        val historyFile = File(dir, "history.jsonl")
        return kalita.storage.local.ChangeHistory(historyFile).read()
    }

    // --- Internal ---

    private fun currentDataset(): Dataset? = (_state.value as? AppState.Ready)?.dataset

    @Synchronized
    private fun submitChange(description: String, block: (ChangeSetBuilder) -> Unit): SubmitResult = submitChangeWithId(description, block).first

    /** [submitChange], also returning the id the change set is recorded under in the history. */
    @Synchronized
    private fun submitChangeWithId(description: String, block: (ChangeSetBuilder) -> Unit): Pair<SubmitResult, String?> {
        val sess = session ?: return SubmitResult.Failed("Нет открытой базы") to null
        if (sess.status is SyncStatus.ReadOnly) return SubmitResult.Failed("База открыта только для чтения") to null
        val audit = AuditStamp(userId = sess.snapshot.auditUserId ?: 1, timestamp = LocalDateTime.now())
        val builder = ChangeSetBuilder(sess.snapshot, audit, "desktop")
        block(builder)
        val changeSet = builder.build(description)
        val result = sess.submit(changeSet)
        if (result is SubmitResult.Applied) {
            val dataset = sess.snapshot.toDataset(currentDataDirectory)
            feedPresenters(dataset)
            val readOnly = sess.status is SyncStatus.ReadOnly
            _state.value = AppState.Ready(settings.lastDatabasePath ?: "", readOnly, dataset)
        }
        return result to changeSet.id.toString()
    }

    // --- Receipts proposed by agents (dev_plan.md §12.19) ---

    /** The open database's data, `null` when none is open. */
    fun currentDatabase(): Dataset? = currentDataset()

    /** Receipts agents sent for review that nobody has decided yet, oldest first. */
    fun pendingReceipts(): List<ReceiptProposal> = currentDataDirectory?.let { ReceiptProposalStore(it).pending() }.orEmpty()

    @Synchronized
    fun saveReceiptReviewDraft(model: ReceiptReviewModel) {
        val dir = checkNotNull(currentDataDirectory) { "Нет открытой базы" }
        ReceiptProposalStore(dir).saveReviewDraft(model.proposal.id, model.reviewDraft())
    }

    /**
     * «Сохранить» in the receipt window: writes [model]'s operations as **one** change set — the
     * drafts named by [plan]'s inserts (an undecided or «записать обе» answer; a draft answered
     * «оставить старую» is left out) plus the plan's row deletions and enrichment updates — then
     * records the decision (and what it teaches, [ReceiptLearningStore]) next to the database.
     */
    @Synchronized
    fun saveReceipt(model: ReceiptReviewModel, plan: DuplicatePlan = DuplicatePlan()): SubmitResult {
        val dir = currentDataDirectory ?: return SubmitResult.Failed("Нет открытой базы")
        val problems = model.problems()
        if (problems.isNotEmpty()) return SubmitResult.Failed(problems.joinToString("\n"))
        val drafts = model.drafts()
        val toInsert = plan.inserts.filter { it in drafts.indices }.map { drafts[it] }.ifEmpty { if (plan.isEmpty) drafts else emptyList() }
        val title = model.merchant?.trim()?.takeIf { it.isNotEmpty() } ?: "без названия"
        val note = if (plan.updates.isEmpty() && plan.softDeletes.isEmpty()) "" else " (контроль дублей)"
        val (result, changeSetId) = submitChangeWithId("Чек: $title (${toInsert.size})$note") { builder ->
            for (draft in toInsert) builder.insert(Table.Operations, builder.nextTempKey(), draft.toOperationColumns())
            applyDuplicatePlan(builder, plan)
        }
        if (result is SubmitResult.Applied) {
            ReceiptProposalStore(dir).complete(model.proposal.copy(reviewDraft = model.reviewDraft()), model.resolution(changeSetId, toInsert.size), currentDataset() ?: Dataset.EMPTY)
        }
        return result
    }

    /** «Отклонить» in the receipt window: nothing is written to the database, the agent is told why. */
    @Synchronized
    fun rejectReceipt(proposal: ReceiptProposal, reason: String?) {
        val dir = currentDataDirectory ?: return
        ReceiptProposalStore(dir).reject(proposal, reason?.trim()?.ifEmpty { null }, currentDataset() ?: Dataset.EMPTY)
    }

    private fun feedPresenters(dataset: Dataset) {
        journal.load(dataset)
        operationForm.load(dataset)
        saldo.load(dataset)
        dictionary.load(dataset)
        rate.load(dataset)
    }

    private fun dataDirectory(dbFile: File): File = kalita.storage.local.defaultDataDirectory(dbFile)
}
