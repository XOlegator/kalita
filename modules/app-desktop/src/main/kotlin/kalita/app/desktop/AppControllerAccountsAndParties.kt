// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import kalita.storage.api.SubmitResult
import kalita.storage.api.Table
import kalita.storage.api.TempKey
import kalita.storage.local.DatabaseSettings
import kalita.storage.local.toDataset
import java.time.LocalDate

fun AppController.addAccount(
    name: String,
    closedOn: LocalDate? = null,
): SubmitResult {
    var key: TempKey? = null
    val result =
        submitChange("Добавить счёт «$name»") { builder ->
            key = builder.nextTempKey()
            builder.insert(Table.Accounts, checkNotNull(key), mapOf("Name" to name))
        }
    if (result is SubmitResult.Applied && closedOn != null) {
        key?.let { result.tempKeys[it] }?.let { setAccountClosingDate(it, closedOn) }
    }
    return result
}

/** Sets or clears (`closedOn == null`) an account's closing date in per-database Kalita settings. */
fun AppController.setAccountClosingDate(
    accountId: Long,
    closedOn: LocalDate?,
): Unit =
    synchronized(this) {
        val sess = session
        val dir = currentDataDirectory
        val current = mutableState.value as? AppState.Ready
        if (sess != null && dir != null && current != null) {
            DatabaseSettings(dir).setAccountClosingDate(accountId, closedOn)
            val dataset = sess.snapshot.toDataset(dir)
            feedPresenters(dataset)
            mutableState.value = current.copy(dataset = dataset)
        }
    }

fun AppController.updateAccount(
    id: Long,
    name: String,
): SubmitResult =
    submitChange("Изменить счёт") { builder ->
        builder.update(Table.Accounts, id, mapOf("Name" to name))
    }

fun AppController.softDeleteAccount(id: Long): SubmitResult =
    submitChange("Удалить счёт") { builder ->
        builder.softDelete(Table.Accounts, id)
    }

fun AppController.restoreAccount(id: Long): SubmitResult =
    submitChange("Восстановить счёт") { builder ->
        builder.restore(Table.Accounts, id)
    }

fun AppController.addCounterparty(name: String): SubmitResult =
    submitChange("Добавить «$name»") { builder ->
        builder.insert(Table.People, builder.nextTempKey(), mapOf("Name" to name))
    }

fun AppController.updateCounterparty(
    id: Long,
    name: String,
): SubmitResult =
    submitChange("Изменить кто/кому") { builder ->
        builder.update(Table.People, id, mapOf("Name" to name))
    }

fun AppController.softDeleteCounterparty(id: Long): SubmitResult =
    submitChange("Удалить кто/кому") { builder ->
        builder.softDelete(Table.People, id)
    }

fun AppController.restoreCounterparty(id: Long): SubmitResult =
    submitChange("Восстановить кто/кому") { builder ->
        builder.restore(Table.People, id)
    }
