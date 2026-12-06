// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.InboxRecovery
import kotlinx.serialization.json.JsonObject

fun AppController.agentInboxRecovery(): JsonObject = withAgentSession { InboxRecovery(it).list() }

fun AppController.resolveAgentInbox(
    id: String,
    committed: Boolean,
): JsonObject =
    withAgentSession {
        check(!it.readOnly) { "База открыта только для чтения" }
        InboxRecovery(it).resolve(id, committed)
    }
