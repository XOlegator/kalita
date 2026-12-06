// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.storage.api.SyncStatus

/** What FR-A7's status line says; `null` for databases that never sync (local file, read-only). */
fun syncStatusText(status: SyncStatus?): String? =
    when (status) {
        SyncStatus.Synced -> "Всё отправлено"
        is SyncStatus.Pending -> "Ждёт отправки: ${status.queued} ${changesWord(status.queued)}"
        is SyncStatus.Offline -> "Нет связи с сервером — изменения сохранены на телефоне"
        is SyncStatus.Conflicted ->
            "Конфликт с изменениями на другом устройстве (${status.conflicts.size}) — разбор на компьютере"
        SyncStatus.Local, is SyncStatus.ReadOnly, null -> null
    }

private const val HUNDRED = 100
private const val TEEN_MIN = 11
private const val TEEN_MAX = 14
private const val TEN = 10
private const val FEW_MIN = 2
private const val FEW_MAX = 4

private fun changesWord(n: Int): String =
    when {
        n % HUNDRED in TEEN_MIN..TEEN_MAX -> "изменений"
        n % TEN == 1 -> "изменение"
        n % TEN in FEW_MIN..FEW_MAX -> "изменения"
        else -> "изменений"
    }
