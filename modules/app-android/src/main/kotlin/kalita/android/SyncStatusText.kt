// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.presentation.AndroidScreenStrings
import kalita.storage.api.SyncStatus

/** What FR-A7's status line says; `null` for databases that never sync (local file, read-only). */
fun syncStatusText(status: SyncStatus?): String? =
    when (status) {
        SyncStatus.Synced -> AndroidScreenStrings.SYNC_SYNCED
        is SyncStatus.Pending -> AndroidScreenStrings.syncPending(status.queued)
        is SyncStatus.Offline -> AndroidScreenStrings.SYNC_OFFLINE
        is SyncStatus.Conflicted -> AndroidScreenStrings.syncConflicted(status.conflicts.size)
        SyncStatus.Local, is SyncStatus.ReadOnly, null -> null
    }
