// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.i18n.I18n
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/**
 * A filter saved under a name from the «Фильтр» panel (dev_plan.md §6.3, FR-28) — settings only,
 * never in `Data.mdb`.
 */
data class SavedFilter(
    val name: String,
    val filterJson: String,
    val favorite: Boolean = false,
    val quickFilter: Boolean = false,
    val showInJournal: Boolean = true,
    val iconId: String = DEFAULT_FILTER_ICON_ID,
) {
    companion object {
        const val DEFAULT_FILTER_ICON_ID = "filter_alt"
    }
}

/**
 * A named journal layout (dev_plan.md §6.2 "«Вид»", FR-43): column order/width/visibility (as a
 * hex-encoded `QHeaderView.saveState()` blob), pinned columns, sort, reduction currency and filter.
 */
data class SavedView(
    val name: String,
    val headerStateHex: String,
    val pinnedColumns: List<String>,
    val sortEncoded: String,
    val reductionCurrencyId: Long?,
    val filterJson: String,
)

/**
 * Persistent application settings (dev_plan.md §9.9, FR-2, FR-3). Stored as a properties file in
 * [configDir] (`~/.config/kalita` on Linux, `%APPDATA%/kalita` on Windows). Qt-specific state
 * (window geometry, dock layout) is handled separately by [QSettings][io.qt.core.QSettings].
 */
class AppSettings(
    val configDir: Path,
) {
    private val file: Path = configDir.resolve("settings.properties")
    private val props = Properties()

    init {
        if (Files.exists(file)) {
            Files.newBufferedReader(file).use { props.load(it) }
        }
    }

    val translationsDir: Path
        get() = configDir.resolve("translations")

    var language: String
        get() = props.getProperty("language")?.trim()?.takeIf { it.isNotEmpty() } ?: I18n.SYSTEM_LANGUAGE
        set(value) {
            props.setProperty("language", value.trim().ifEmpty { I18n.SYSTEM_LANGUAGE })
            save()
        }

    var lastDatabasePath: String?
        get() = props.getProperty("lastDatabasePath")
        set(value) {
            if (value != null) {
                props.setProperty("lastDatabasePath", value)
            } else {
                props.remove("lastDatabasePath")
            }
            save()
        }

    var recentDatabases: List<String>
        get() {
            val count = props.getProperty("recent.count")?.toIntOrNull() ?: 0
            return (0 until count).mapNotNull { props.getProperty("recent.$it") }
        }
        set(value) {
            val old = recentDatabases
            old.indices.forEach { props.remove("recent.$it") }
            val trimmed = value.take(MAX_RECENT)
            props.setProperty("recent.count", trimmed.size.toString())
            trimmed.forEachIndexed { i, path -> props.setProperty("recent.$i", path) }
            save()
        }

    var backupCount: Int
        get() = props.getProperty("backupCount")?.toIntOrNull() ?: DEFAULT_BACKUP_COUNT
        set(value) {
            props.setProperty("backupCount", value.toString())
            save()
        }

    /** The last-opened location's own server/account/path — not secret, so these live here
     * rather than in `SecretStore` (dev_plan.md §9.4: "Пароли, токены — хранилище ОС", nothing
     * else needs to). [lastLocationIsNextcloud] decides which of this or [lastDatabasePath] wins
     * at startup — both can be non-null at once (switching back to local never clears these three,
     * same as switching to Nextcloud never clears [lastDatabasePath]), only the flag matters. */
    var nextcloudServer: String?
        get() = props.getProperty("nextcloud.server")
        set(value) = setOrRemove("nextcloud.server", value)

    var nextcloudLoginName: String?
        get() = props.getProperty("nextcloud.loginName")
        set(value) = setOrRemove("nextcloud.loginName", value)

    var nextcloudRemotePath: String?
        get() = props.getProperty("nextcloud.remotePath")
        set(value) = setOrRemove("nextcloud.remotePath", value)

    var lastLocationIsNextcloud: Boolean
        get() = props.getProperty("lastLocationIsNextcloud")?.toBoolean() ?: false
        set(value) {
            props.setProperty("lastLocationIsNextcloud", value.toString())
            save()
        }

    private fun setOrRemove(
        key: String,
        value: String?,
    ) {
        if (value != null) props.setProperty(key, value) else props.remove(key)
        save()
    }

    fun addRecent(path: String) {
        val current = recentDatabases.toMutableList()
        current.remove(path)
        current.add(0, path)
        recentDatabases = current
    }

    var savedFilters: List<SavedFilter>
        get() {
            val count = props.getProperty("filter.count")?.toIntOrNull() ?: 0
            return (0 until count).mapNotNull { i ->
                val name = props.getProperty("filter.$i.name") ?: return@mapNotNull null
                val json = props.getProperty("filter.$i.json") ?: return@mapNotNull null
                val favorite = props.getProperty("filter.$i.favorite")?.toBoolean() ?: false
                val quickFilter = props.getProperty("filter.$i.quick")?.toBoolean() ?: false
                val showInJournal = props.getProperty("filter.$i.showInJournal")?.toBoolean() ?: true
                val iconId = props.getProperty("filter.$i.iconId") ?: SavedFilter.DEFAULT_FILTER_ICON_ID
                SavedFilter(name, json, favorite, quickFilter, showInJournal, iconId)
            }
        }
        set(value) {
            val old = savedFilters
            old.indices.forEach { i ->
                props.remove("filter.$i.name")
                props.remove("filter.$i.json")
                props.remove("filter.$i.favorite")
                props.remove("filter.$i.quick")
                props.remove("filter.$i.showInJournal")
                props.remove("filter.$i.iconId")
            }
            props.setProperty("filter.count", value.size.toString())
            value.forEachIndexed { i, f ->
                props.setProperty("filter.$i.name", f.name)
                props.setProperty("filter.$i.json", f.filterJson)
                props.setProperty("filter.$i.favorite", f.favorite.toString())
                props.setProperty("filter.$i.quick", f.quickFilter.toString())
                props.setProperty("filter.$i.showInJournal", f.showInJournal.toString())
                props.setProperty("filter.$i.iconId", f.iconId)
            }
            save()
        }

    fun addOrReplaceSavedFilter(filter: SavedFilter) {
        val existing = savedFilters.firstOrNull { it.name == filter.name }
        val merged =
            if (existing != null) {
                filter.copy(
                    favorite = existing.favorite || filter.favorite,
                    quickFilter = existing.quickFilter || filter.quickFilter,
                    showInJournal = if (existing.quickFilter) existing.showInJournal else filter.showInJournal,
                    iconId = if (existing.quickFilter) existing.iconId else filter.iconId,
                )
            } else {
                filter
            }
        savedFilters = savedFilters.filter { it.name != filter.name } + merged
    }

    fun removeSavedFilter(name: String) {
        savedFilters = savedFilters.filter { it.name != name }
    }

    fun setSavedFilterFavorite(
        name: String,
        favorite: Boolean,
    ) {
        updateSavedFilter(name) { it.copy(favorite = favorite) }
    }

    fun updateSavedFilter(
        name: String,
        transform: (SavedFilter) -> SavedFilter,
    ) {
        savedFilters = savedFilters.map { if (it.name == name) transform(it) else it }
    }

    var savedViews: List<SavedView>
        get() {
            val count = props.getProperty("view.count")?.toIntOrNull() ?: 0
            return (0 until count).mapNotNull { i ->
                val name = props.getProperty("view.$i.name") ?: return@mapNotNull null
                val headerStateHex = props.getProperty("view.$i.header") ?: return@mapNotNull null
                val pinned =
                    props
                        .getProperty("view.$i.pinned")
                        ?.split(',')
                        ?.filter { it.isNotEmpty() }
                        .orEmpty()
                val sortEncoded = props.getProperty("view.$i.sort") ?: ""
                val reductionCurrencyId = props.getProperty("view.$i.reductionCurrencyId")?.toLongOrNull()
                val filterJson = props.getProperty("view.$i.filter") ?: return@mapNotNull null
                SavedView(name, headerStateHex, pinned, sortEncoded, reductionCurrencyId, filterJson)
            }
        }
        set(value) {
            val old = savedViews
            old.indices.forEach { i ->
                props.remove("view.$i.name")
                props.remove("view.$i.header")
                props.remove("view.$i.pinned")
                props.remove("view.$i.sort")
                props.remove("view.$i.reductionCurrencyId")
                props.remove("view.$i.filter")
            }
            props.setProperty("view.count", value.size.toString())
            value.forEachIndexed { i, v ->
                props.setProperty("view.$i.name", v.name)
                props.setProperty("view.$i.header", v.headerStateHex)
                props.setProperty("view.$i.pinned", v.pinnedColumns.joinToString(","))
                props.setProperty("view.$i.sort", v.sortEncoded)
                if (v.reductionCurrencyId !=
                    null
                ) {
                    props.setProperty("view.$i.reductionCurrencyId", v.reductionCurrencyId.toString())
                }
                props.setProperty("view.$i.filter", v.filterJson)
            }
            save()
        }

    fun addOrReplaceSavedView(view: SavedView) {
        savedViews = savedViews.filter { it.name != view.name } + view
    }

    fun removeSavedView(name: String) {
        savedViews = savedViews.filter { it.name != name }
    }

    private fun save() {
        Files.createDirectories(configDir)
        Files.newBufferedWriter(file).use { props.store(it, "Kalita settings") }
    }

    companion object {
        const val MAX_RECENT = 10
        const val DEFAULT_BACKUP_COUNT = 10

        fun default(): AppSettings {
            val os = System.getProperty("os.name", "")
            val dir =
                when {
                    os.startsWith("Windows", ignoreCase = true) ->
                        Path.of(System.getenv("APPDATA") ?: System.getProperty("user.home"), "kalita")
                    else ->
                        Path.of(
                            System.getenv("XDG_CONFIG_HOME") ?: "${System.getProperty("user.home")}/.config",
                            "kalita",
                        )
                }
            return AppSettings(dir)
        }
    }
}
