// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateCheckMode
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.Operation
import kalita.core.OperationDraft
import kalita.presentation.DictKind
import kalita.presentation.DuplicateTexts
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kalita.storage.api.SyncStatus
import kalita.sync.NextcloudCredentials

/** Which form the Compose tree should show in place of the journal, and how saving it behaves
 * (FR-A3/A4): `editId == null` is a fresh insert — a plain "Add", or "Copy" pre-filled
 * from an existing row — while non-null overwrites that same row instead. */
internal data class OperationFormMode(
    val editId: Long? = null,
    val inboxId: String? = null,
    val title: String = Strings.NEW_OPERATION,
)

/** The duplicate control's unresolved questions about the operation form's draft ([editId] for an
 * edit); [after] performs the save the person's answers (the session's plan) belong to. */
internal class ManualDuplicates(
    val session: DuplicateSession,
    val editId: Long?,
    val after: (DuplicatePlan) -> Boolean,
)

internal class ReadyUiState(
    private val controller: AndroidAppController,
    private val dataset: Dataset,
    initialPendingReceipts: List<kalita.agent.api.ReceiptProposal>,
    initialPendingInboxCount: Int = initialPendingReceipts.size,
) {
    var chips by mutableStateOf(JournalChipSelection())
    var formMode by mutableStateOf<OperationFormMode?>(null)
    var showingSaldo by mutableStateOf(false)
    var showingDuplicateCheck by mutableStateOf(false)
    var showingCreateDb by mutableStateOf(false)
    var showingDbSwitcher by mutableStateOf(false)
    var pendingCloudCreate by mutableStateOf<Pair<NextcloudCredentials, String>?>(null)
    var nextcloudSetup by mutableStateOf<NextcloudSetupMode?>(null)
    var manualDuplicates by mutableStateOf<ManualDuplicates?>(null)
    var duplicatePreview by mutableStateOf<String?>(null)
    var pendingReceipts by mutableStateOf(initialPendingReceipts)
    var pendingInboxCount by mutableStateOf(initialPendingInboxCount)
    var showingReceipts by mutableStateOf(false)
    var recognizedId by mutableStateOf<String?>(null)
    var askNextReceipt by mutableStateOf(false)
    var showCloudModeSheet by mutableStateOf(false)
    var captureInitialMode by mutableStateOf<CloudCaptureMode?>(null)
    var scrollToOperationId by mutableStateOf<Long?>(null)

    /** Runs the duplicate control (in the mode's setting) and then [after]'s save;
     * true when accepted right away or when the resolution dialog took over. */
    fun checkAndSave(
        editId: Long?,
        after: (DuplicatePlan) -> Boolean,
    ): Boolean {
        val draft = controller.operationForm.state.value.draft
        val checkOnSave = controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE
        val report = if (checkOnSave) controller.manualDuplicateReport(draft, editId) else null
        return if (report != null && !report.clean) {
            val source = if (editId != null) DuplicateSource.EDIT else DuplicateSource.MANUAL
            val session = DuplicateSession(listOf(DuplicateCandidate(Strings.OPERATION_TITLE, draft)), report, source)
            manualDuplicates = ManualDuplicates(session, editId, after)
            true
        } else {
            after(if (editId != null) DuplicatePlan() else DuplicatePlan(inserts = setOf(0)))
        }
    }

    fun showDuplicatePreview(editId: Long?) {
        val draft = controller.operationForm.state.value.draft
        val report = controller.manualDuplicateReport(draft, editId)
        duplicatePreview =
            if (report.clean) {
                Strings.DUPLICATES_NONE + if (report.truncated) "\n" + Strings.DUPLICATES_TRUNCATED else ""
            } else {
                DuplicateTexts.report(dataset, listOf(DuplicateCandidate(Strings.OPERATION_TITLE, draft)), report)
            }
    }
}

internal data class ReadyHostEnv(
    val syncStatus: SyncStatus?,
    val syncing: Boolean,
    val onSync: () -> Unit,
    val onOpenLanguage: () -> Unit,
    val launchers: AppDocumentLaunchers,
    val snoozedReceipts: MutableSet<String>,
    val receiptImportTick: Int,
)

internal class ReadyNavigationState {
    var showingDictionary by mutableStateOf(false)
    var showingRates by mutableStateOf(false)
    var showingStatement by mutableStateOf(false)
    var showingInbox by mutableStateOf(false)
    var showingCloudReceipts by mutableStateOf(false)
    var statementPendingOnly by mutableStateOf(false)
    var showingRules by mutableStateOf(false)
    var showingMappings by mutableStateOf(false)
    var showingReceiptRules by mutableStateOf(false)
}

internal fun draftFromOperation(op: Operation): OperationDraft =
    OperationDraft(
        date = op.date,
        amount = op.amount,
        currencyId = op.currencyId,
        budgetItemId = op.budgetItemId,
        typeId = op.typeId,
        comment = op.comment,
        counterpartyId = op.counterpartyId,
        accountFrom = op.accountFrom,
        accountTo = op.accountTo,
    )

internal fun DictionaryKind.toDictKind(): DictKind =
    when (this) {
        DictionaryKind.Accounts -> DictKind.Account
        DictionaryKind.Counterparties -> DictKind.Counterparty
        DictionaryKind.Currencies -> DictKind.CurrencyRef
        DictionaryKind.BudgetItems -> DictKind.BudgetItem
    }

internal fun buildDictionaryCallbacks(
    controller: AndroidAppController,
    onBack: () -> Unit,
    onOpenRates: () -> Unit,
): DictionaryCallbacks =
    DictionaryCallbacks(
        onBack = onBack,
        onSearchChange = controller.dictionary::setSearchQuery,
        onShowDeletedChange = controller.dictionary::setShowDeleted,
        onAdd = { kind, parentId, name, cbId, rate ->
            addDictionaryItem(controller, kind, NewDictionaryItemArgs(parentId, name, cbId, rate))
        },
        onEdit = { kind, id, name, cbId -> editDictionaryItem(controller, kind, id, name, cbId) },
        onDelete = { kind, id -> deleteDictionaryItem(controller, kind, id) },
        onRestore = { kind, id -> restoreDictionaryItem(controller, kind, id) },
        onLookupRate = { name, cbId -> controller.lookupNewCurrencyRate(name, cbId) },
        onOpenRates = onOpenRates,
        onSetBaseCurrency = controller::setBaseCurrency,
        onAddAccount = { name, closedOn -> controller.addAccount(name, closedOn) },
        onSetAccountClosingDate = controller::setAccountClosingDate,
    )

private data class NewDictionaryItemArgs(
    val parentId: Long?,
    val name: String,
    val cbId: String?,
    val rate: Double?,
)

private fun addDictionaryItem(
    controller: AndroidAppController,
    kind: DictionaryKind,
    args: NewDictionaryItemArgs,
): SubmitResult =
    when (kind) {
        DictionaryKind.Accounts -> controller.addAccount(args.name)
        DictionaryKind.Counterparties -> controller.addCounterparty(args.name)
        DictionaryKind.Currencies -> controller.addCurrency(args.name, args.cbId, args.rate)
        DictionaryKind.BudgetItems -> controller.addBudgetItem(args.parentId, args.name)
    }

private fun editDictionaryItem(
    controller: AndroidAppController,
    kind: DictionaryKind,
    id: Long,
    name: String,
    cbId: String?,
): SubmitResult =
    when (kind) {
        DictionaryKind.Accounts -> controller.updateAccount(id, name)
        DictionaryKind.Counterparties -> controller.updateCounterparty(id, name)
        DictionaryKind.Currencies -> controller.updateCurrency(id, name, cbId)
        DictionaryKind.BudgetItems -> controller.updateBudgetItem(id, name)
    }

private fun deleteDictionaryItem(
    controller: AndroidAppController,
    kind: DictionaryKind,
    id: Long,
): SubmitResult =
    when (kind) {
        DictionaryKind.Accounts -> controller.softDeleteAccount(id)
        DictionaryKind.Counterparties -> controller.softDeleteCounterparty(id)
        DictionaryKind.Currencies -> controller.softDeleteCurrency(id)
        DictionaryKind.BudgetItems -> controller.softDeleteBudgetItem(id)
    }

private fun restoreDictionaryItem(
    controller: AndroidAppController,
    kind: DictionaryKind,
    id: Long,
): SubmitResult =
    when (kind) {
        DictionaryKind.Accounts -> controller.restoreAccount(id)
        DictionaryKind.Counterparties -> controller.restoreCounterparty(id)
        DictionaryKind.Currencies -> controller.restoreCurrency(id)
        DictionaryKind.BudgetItems -> controller.restoreBudgetItem(id)
    }

internal data class ManualSaveOutcome(
    val saved: Boolean,
    val operationId: Long? = null,
)

internal fun submitManualOperation(
    controller: AndroidAppController,
    editId: Long?,
    draft: OperationDraft,
    plan: DuplicatePlan,
): ManualSaveOutcome {
    val result =
        if (editId != null) {
            controller.updateOperation(editId, draft, plan)
        } else {
            controller.addOperation(draft, plan)
        }
    return if (result is SubmitResult.Applied) {
        val operationId = editId ?: result.tempKeys.values.lastOrNull() ?: plan.updates.keys.firstOrNull()
        ManualSaveOutcome(saved = true, operationId = operationId)
    } else {
        ManualSaveOutcome(saved = false)
    }
}
