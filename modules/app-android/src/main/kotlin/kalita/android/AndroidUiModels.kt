// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.core.JournalRow
import kalita.core.OperationDraft
import kalita.presentation.Strings
import java.math.BigDecimal
import java.time.LocalDate

/** One day's slice of the Android journal (FR-A2: "список операций по дням с итогами дня"). */
data class JournalDayGroup(
    val date: LocalDate?,
    val rows: List<JournalRow>,
    val total: BigDecimal?,
)

/** The periods «Загрузить из Интернета» offers — a tap instead of two date pickers for the usual cases. */
enum class RatePeriodChoice { Today, Week, Month, SinceLast, Custom }

/** Which flat (or tree-shaped, for [BudgetItems]) dictionary this screen shows on Android. */
enum class DictionaryKind(
    val title: String,
) {
    Accounts(Strings.ACCOUNTS_TITLE),
    Counterparties(Strings.COUNTERPARTIES_TITLE),
    Currencies(Strings.CURRENCIES_TITLE),
    BudgetItems(Strings.BUDGET_ITEMS_TITLE),
}

/** How a [DuplicateResolveDialog] pass ended. */
enum class DuplicateSessionResult { APPLIED, LATER, CANCELLED }

/** Which action this screen's Nextcloud setup dialog is walking the user through. */
enum class NextcloudSetupMode { MoveToNextcloud, OpenFromNextcloud, CreateInNextcloud }

/** One locally stored `Data.mdb` inside Android app storage (`filesDir` or `filesDir/databases/<stamp>`). */
data class LocalDatabaseEntry(
    val file: java.io.File,
    val relativePath: String,
    val isRoot: Boolean,
    val isCurrent: Boolean,
)

internal data class PeriodAccountLine(
    val accountId: Long,
    val received: BigDecimal,
    val spent: BigDecimal,
    val closing: BigDecimal,
    val incomplete: Boolean,
)

data class DictionaryCallbacks(
    val onBack: () -> Unit,
    val onSearchChange: (String) -> Unit,
    val onShowDeletedChange: (Boolean) -> Unit,
    val onAdd: (DictionaryKind, Long?, String, String?, Double?) -> kalita.storage.api.SubmitResult,
    val onEdit: (DictionaryKind, Long, String, String?) -> kalita.storage.api.SubmitResult,
    val onDelete: (DictionaryKind, Long) -> kalita.storage.api.SubmitResult,
    val onRestore: (DictionaryKind, Long) -> kalita.storage.api.SubmitResult,
    val onLookupRate: suspend (name: String, cbId: String?) -> kalita.plugin.host.RateLookup =
        { _, _ ->
            kalita.plugin.host.RateLookup
                .Unavailable(Strings.RATE_LOAD_NO_SOURCE)
        },
    val onOpenRates: () -> Unit = {},
    val onSetBaseCurrency: (Long?) -> Unit = {},
    val onAddAccount: (String, LocalDate?) -> kalita.storage.api.SubmitResult = { name, _ ->
        onAdd(DictionaryKind.Accounts, null, name, null, null)
    },
    val onSetAccountClosingDate: (Long, LocalDate?) -> Unit = { _, _ -> },
)

data class AddOperationCallbacks(
    val onFieldChange: (OperationDraft.() -> OperationDraft) -> Unit,
    val onSave: () -> Boolean,
    val onCancel: () -> Unit,
    val onCheckDuplicates: (() -> Unit)? = null,
)

internal data class DictRow(
    val id: Long,
    val name: String?,
    val deleted: Boolean,
    val depth: Int = 0,
)

internal data class DictFormState(
    val kind: DictionaryKind,
    val id: Long? = null,
    val parentId: Long? = null,
    val name: String = "",
    val cbId: String = "",
    val closedOn: LocalDate? = null,
)

internal data class DictFormSubmission(
    val name: String,
    val cbId: String = "",
    val rate: Double? = null,
    val closedOn: LocalDate? = null,
)

internal class ReceiptReviewBodyCallbacks(
    val onTouch: () -> Unit,
    val onPickDate: () -> Unit,
    val onSelectFrame: (Int) -> Unit,
    val onDeleteFrames: () -> Unit,
    val onCheckDuplicates: () -> Unit,
)
