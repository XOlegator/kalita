// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.widgets.QMenu
import io.qt.widgets.QMessageBox
import kalita.plugin.api.ActionOutcome
import kalita.plugin.api.ActionProvider
import kalita.plugin.api.Plugin
import kalita.plugin.api.RateSource
import kalita.plugin.api.StatementImporter
import kalita.plugin.api.localizedLabel
import kalita.plugin.api.localizedName
import kalita.plugin.host.PluginEntry
import kalita.presentation.StatementUiStrings
import kalita.presentation.Strings
import kotlinx.coroutines.runBlocking

private class PluginSubmenuContext(
    val sub: QMenu,
    val entry: PluginEntry,
    val window: MainWindow,
    val controller: AppController,
    val hasDatabase: Boolean,
)

internal fun rebuildMainWindowPluginsMenu(
    window: MainWindow,
    controller: AppController,
) {
    val menu = window.pluginsMenu
    menu.clear()
    val hasDatabase = controller.state.value is AppState.Ready
    for (entry in controller.plugins.entries.filter { it.active }) {
        val plugin = entry.plugin
        val sub = if (plugin != null) menu.addMenu(entry.descriptor.localizedName()) else null
        if (plugin != null && sub != null) {
            populatePluginSubmenu(PluginSubmenuContext(sub, entry, window, controller, hasDatabase), plugin)
        }
    }
    if (!menu.isEmpty) menu.addSeparator()
    menu.addAction(StatementUiStrings.STATEMENT_PENDING_MENU)?.let { action ->
        action.setEnabled(hasDatabase)
        action.triggered.connect(
            QMetaObject.Slot0 {
                runPendingStatements(window, controller)
                window.updateFromState()
            },
        )
    }
    menu.addSeparator()
    menu.addAction(Strings.MANAGE_PLUGINS)?.triggered?.connect(
        QMetaObject.Slot0 {
            PluginsDialog(window, controller.plugins) {
                rebuildMainWindowPluginsMenu(window, controller)
            }.exec()
            rebuildMainWindowPluginsMenu(window, controller)
        },
    )
}

private fun populatePluginSubmenu(
    ctx: PluginSubmenuContext,
    plugin: Plugin,
) {
    var any = false
    if (plugin is ActionProvider && plugin.actions.isNotEmpty()) {
        addPluginActionItems(ctx, plugin)
        any = true
    }
    if (plugin is StatementImporter) {
        addStatementImporterItems(ctx, plugin)
        any = true
    }
    if (plugin is RateSource) {
        ctx.sub.addAction(Strings.RATES_FROM_INTERNET)?.let { qa ->
            qa.setEnabled(ctx.hasDatabase)
            qa.triggered.connect(QMetaObject.Slot0 { loadWindowRatesFromInternet(ctx.window, ctx.controller) })
        }
        any = true
    }
    val pluginId = ctx.entry.descriptor.id
    if (ctx.entry.descriptor.settings.fields
            .isNotEmpty()
    ) {
        if (any) ctx.sub.addSeparator()
        ctx.sub.addAction(Strings.PLUGIN_SETTINGS)?.triggered?.connect(
            QMetaObject.Slot0 {
                ctx.controller.plugins.entry(pluginId)?.let {
                    PluginSettingsDialog(ctx.window, ctx.controller.plugins, it).exec()
                }
            },
        )
    }
}

private fun addPluginActionItems(
    ctx: PluginSubmenuContext,
    plugin: ActionProvider,
) {
    val pluginId = ctx.entry.descriptor.id
    val displayName = ctx.entry.descriptor.localizedName()
    for (item in plugin.actions) {
        ctx.sub.addAction(item.localizedLabel(pluginId))?.let { qa ->
            qa.setEnabled(!item.requiresDatabase || ctx.hasDatabase)
            val actionId = item.id
            qa.triggered.connect(
                QMetaObject.Slot0 {
                    when (val outcome = runBlocking { ctx.controller.plugins.perform(pluginId, actionId) }) {
                        is ActionOutcome.Done ->
                            outcome.message?.let { QMessageBox.information(ctx.window, displayName, it) }
                        is ActionOutcome.Failed ->
                            QMessageBox.warning(ctx.window, displayName, outcome.message)
                    }
                },
            )
        }
    }
}

private fun addStatementImporterItems(
    ctx: PluginSubmenuContext,
    plugin: StatementImporter,
) {
    val pluginId = ctx.entry.descriptor.id
    val extensions = plugin.supportedExtensions
    ctx.sub.addAction(Strings.IMPORT_STATEMENT)?.let { qa ->
        qa.setEnabled(ctx.hasDatabase)
        qa.triggered.connect(
            QMetaObject.Slot0 {
                runStatementImport(ctx.window, ctx.controller, pluginId, extensions)
                ctx.window.updateFromState()
            },
        )
    }
    ctx.sub.addAction(Strings.BANK_MAPPINGS)?.let { qa ->
        qa.setEnabled(ctx.hasDatabase)
        qa.triggered.connect(QMetaObject.Slot0 { StatementImportDialog.editMappings(ctx.window, ctx.controller) })
    }
    ctx.sub.addAction(Strings.RULES_MENU)?.let { qa ->
        qa.setEnabled(ctx.hasDatabase)
        qa.triggered.connect(QMetaObject.Slot0 { CategoryRulesDialog.edit(ctx.window, ctx.controller) })
    }
}
