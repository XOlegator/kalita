// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.storage.api.SubmitResult
import kalita.storage.api.Table

// --- Dictionaries (FR-A6, dev_plan.md Этап 10): view/add/edit/soft-delete, mirrors the
// desktop AppController's dictionary CRUD 1:1 (kalita.app.desktop.AppController). The budget
// item tree's moveUp/moveDown has no Android equivalent — FR-A6 explicitly cuts reordering
// ("перестановки делаются на компьютере"), so only the tree-shaped add/edit/delete exist.

fun AndroidAppController.addAccount(name: String): SubmitResult =
    submitChange("Добавить счёт «$name»") { builder ->
        builder.insert(Table.Accounts, builder.nextTempKey(), mapOf("Name" to name))
    }

fun AndroidAppController.updateAccount(
    id: Long,
    name: String,
): SubmitResult =
    submitChange("Изменить счёт") { builder ->
        builder.update(Table.Accounts, id, mapOf("Name" to name))
    }

fun AndroidAppController.softDeleteAccount(id: Long): SubmitResult =
    submitChange("Удалить счёт") { builder ->
        builder.softDelete(Table.Accounts, id)
    }

fun AndroidAppController.restoreAccount(id: Long): SubmitResult =
    submitChange("Восстановить счёт") { builder ->
        builder.restore(Table.Accounts, id)
    }

fun AndroidAppController.addCounterparty(name: String): SubmitResult =
    submitChange("Добавить «$name»") { builder ->
        builder.insert(Table.People, builder.nextTempKey(), mapOf("Name" to name))
    }

fun AndroidAppController.updateCounterparty(
    id: Long,
    name: String,
): SubmitResult =
    submitChange("Изменить кто/кому") { builder ->
        builder.update(Table.People, id, mapOf("Name" to name))
    }

fun AndroidAppController.softDeleteCounterparty(id: Long): SubmitResult =
    submitChange("Удалить кто/кому") { builder ->
        builder.softDelete(Table.People, id)
    }

fun AndroidAppController.restoreCounterparty(id: Long): SubmitResult =
    submitChange("Восстановить кто/кому") { builder ->
        builder.restore(Table.People, id)
    }
