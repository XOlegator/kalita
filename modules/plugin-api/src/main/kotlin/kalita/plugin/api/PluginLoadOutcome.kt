// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.api

/** The result of trying to load one [Plugin] service entry (dev_plan.md §9.11). */
sealed interface PluginLoadOutcome {
    data class Loaded(
        val plugin: Plugin,
    ) : PluginLoadOutcome

    /**
     * Found and instantiated, but its [PluginDescriptor.requiredApiVersion] rejects this host —
     * shown to the user, not silently dropped (§9.11).
     */
    data class Incompatible(
        val descriptor: PluginDescriptor,
        val reason: String,
    ) : PluginLoadOutcome
}
