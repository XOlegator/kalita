// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.presentation.HistoryStrings
import kalita.storage.api.SubmitResult
import kalita.storage.api.SyncStatus
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.local.DatabaseSettings
import kalita.storage.local.defaultDataDirectory
import java.time.LocalDate

// --- Dictionaries (FR-A6, dev_plan.md stage 10): view/add/edit/soft-delete, mirrors the
// desktop AppController's dictionary CRUD 1:1 (kalita.app.desktop.AppController). The budget
// item tree's moveUp/moveDown has no Android equivalent — FR-A6 keeps tree reordering on desktop,
// so only tree-shaped add/edit/delete exist here.

fun AndroidAppController.addAccount(
    name: String,
    closedOn: LocalDate? = null,
): SubmitResult {
    var key: TempKey? = null
    val result =
        submitChange(HistoryStrings.histAddAccount(name)) { builder ->
            key = builder.nextTempKey()
            builder.insert(Table.Accounts, checkNotNull(key), mapOf("Name" to name))
        }
    if (result is SubmitResult.Applied && closedOn != null) {
        key?.let { result.tempKeys[it] }?.let { setAccountClosingDate(it, closedOn) }
    }
    return result
}

/** Sets or clears (`closedOn == null`) an account's closing date in per-database Kalita settings. */
fun AndroidAppController.setAccountClosingDate(
    accountId: Long,
    closedOn: LocalDate?,
) {
    val sess = session ?: return
    if (sess.status is SyncStatus.ReadOnly) return
    DatabaseSettings(defaultDataDirectory(databaseFile)).setAccountClosingDate(accountId, closedOn)
    publish(sess)
}

fun AndroidAppController.updateAccount(
    id: Long,
    name: String,
): SubmitResult =
    submitChange(HistoryStrings.HIST_EDIT_ACCOUNT) { builder ->
        builder.update(Table.Accounts, id, mapOf("Name" to name))
    }

fun AndroidAppController.softDeleteAccount(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_DELETE_ACCOUNT) { builder ->
        builder.softDelete(Table.Accounts, id)
    }

fun AndroidAppController.restoreAccount(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_RESTORE_ACCOUNT) { builder ->
        builder.restore(Table.Accounts, id)
    }

fun AndroidAppController.addCounterparty(name: String): SubmitResult =
    submitChange(HistoryStrings.histAddCounterparty(name)) { builder ->
        builder.insert(Table.People, builder.nextTempKey(), mapOf("Name" to name))
    }

fun AndroidAppController.updateCounterparty(
    id: Long,
    name: String,
): SubmitResult =
    submitChange(HistoryStrings.HIST_EDIT_PARTY) { builder ->
        builder.update(Table.People, id, mapOf("Name" to name))
    }

fun AndroidAppController.softDeleteCounterparty(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_DELETE_PARTY) { builder ->
        builder.softDelete(Table.People, id)
    }

fun AndroidAppController.restoreCounterparty(id: Long): SubmitResult =
    submitChange(HistoryStrings.HIST_RESTORE_PARTY) { builder ->
        builder.restore(Table.People, id)
    }
