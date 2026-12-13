// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.api

import kalita.i18n.I18n

/**
 * Resolves localized labels for plugin descriptors, actions, and settings fields while keeping
 * English source strings inside [PluginDescriptor], [PluginAction], and [SettingsField].
 */
fun PluginDescriptor.localizedName(): String = I18n.t("plugin.$id.name", displayName)

fun PluginAction.localizedLabel(pluginId: String): String = I18n.t("plugin.$pluginId.action.$id", label)

fun SettingsField.localizedLabel(pluginId: String): String = I18n.t("plugin.$pluginId.setting.$id", label)

fun SettingsField.Path.localizedPlaceholder(pluginId: String): String? =
    placeholder?.let { I18n.t("plugin.$pluginId.setting.$id.placeholder", it) }
