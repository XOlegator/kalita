// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.agent.api.InboxRecovery
import kalita.presentation.AppStrings
import kotlinx.serialization.json.JsonObject

fun AppController.agentInboxRecovery(): JsonObject = withAgentSession { InboxRecovery(it).list() }

fun AppController.resolveAgentInbox(
    id: String,
    committed: Boolean,
): JsonObject =
    withAgentSession {
        check(!it.readOnly) { AppStrings.READ_ONLY_SESSION }
        InboxRecovery(it).resolve(id, committed)
    }
