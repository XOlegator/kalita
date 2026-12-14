// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QDate
import io.qt.core.QMetaObject
import io.qt.core.Qt
import io.qt.widgets.QComboBox
import io.qt.widgets.QDateEdit
import io.qt.widgets.QDialog
import io.qt.widgets.QFormLayout
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QSizePolicy
import io.qt.widgets.QTextEdit
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateCheckMode
import kalita.core.DuplicateControl
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.OperationDraft
import kalita.presentation.AppStrings
import kalita.presentation.DuplicateTexts
import kalita.presentation.Formatter
import kalita.presentation.InboxUiStrings
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate

/**
 * Dialog for adding, editing, or copying an operation (dev_plan.md §6.4, FR-21), or editing a
 * pending agent draft from «Входящие». Uses
 * [OperationFormPresenter][kalita.presentation.OperationFormPresenter] for validation.
 *
 * @param editId if non-null, the dialog updates this operation instead of creating a new one.
 * @param inboxId if non-null, the dialog updates this pending «Входящие» draft instead of writing
 *   to the main database.
 */
class OperationFormDialog(
    parent: QWidget?,
    private val controller: AppController,
    title: String,
    private val editId: Long? = null,
    private val inboxId: String? = null,
) : QDialog(parent) {
    internal val typeCombo = QComboBox()
    internal val amountField = AmountField()
    internal val currencyCombo = QComboBox()
    internal val dateEdit = QDateEdit()
    internal val counterpartyCombo = QComboBox()
    internal val accountFromCombo = QComboBox()
    internal val accountToCombo = QComboBox()
    internal val budgetItemPicker = BudgetItemPicker(controller, restrictToBranch = true)
    internal val commentField = QTextEdit()
    internal val errorLabel = QLabel()
    internal val saveButton = QPushButton(Strings.SAVE)
    internal val saveCloseButton = QPushButton(Strings.SAVE_AND_CLOSE)
    internal val checkDuplicatesButton = QPushButton(Strings.DUPLICATES_CHECK_BUTTON)
    internal val cancelButton = QPushButton(Strings.CANCEL)

    private val types =
        controller.dictionary.state.value.operationTypes
            .filter { !it.deleted }
    private val currencies =
        controller.dictionary.state.value.currencies
            .filter { !it.deleted }
    private val counterparties =
        controller.dictionary.state.value.counterparties
            .filter { !it.deleted }
    private val accounts =
        controller.dictionary.state.value.accounts
            .filter { !it.deleted }

    private var saved = false
    private var loadingForm = false

    /** ID of the last operation created or updated by this dialog, if any. */
    var savedOperationId: Long? = null
        private set

    init {
        require(editId == null || inboxId == null) { "editId and inboxId are mutually exclusive" }
        setWindowTitle(title)
        resize(FORM_WIDTH, FORM_HEIGHT)
        val outerLayout = QVBoxLayout(this)

        // Budget item (left, dev_plan.md §6.4) + the rest of the fields (right)
        val mainLayout = QHBoxLayout()
        budgetItemPicker.setMinimumWidth(PICKER_MIN_WIDTH)
        mainLayout.addWidget(budgetItemPicker)

        val fieldsWidget = QWidget()
        val layout = QFormLayout(fieldsWidget)
        // Labels line up with the vertical center of their field, not the top of the row.
        layout.setLabelAlignment(Qt.AlignmentFlag.AlignVCenter)

        // Operation type. Picking a статья in the tree suggests its branch's type first
        // (the approved mockups' "тип подставился автоматически по выбранной статье").
        typeCombo.addItem("—")
        for (t in types) typeCombo.addItem(Strings.operationTypeName(t).ifEmpty { "id:${t.id}" })
        typeCombo.setToolTip(Strings.OPERATION_TYPE_AUTO_HINT)
        typeCombo.currentIndexChanged.connect(QMetaObject.Slot1<Int> { if (!loadingForm) updateAccountFieldsEnabled() })
        layout.addRow(Strings.OPERATION_TYPE, typeCombo)
        budgetItemPicker.onTypeSuggested = { typeId ->
            val index = types.indexOfFirst { it.id == typeId }
            if (index >= 0 && typeCombo.currentIndex() != index + 1) typeCombo.setCurrentIndex(index + 1)
        }

        // Amount and currency share one row (the approved mockups of 2026-12-08): the amount
        // input got narrower — the label and the currency combo fit on the same line, and the
        // row itself no longer stretches vertically, the "label above the field" skew the old
        // form had. The calculator button lives inside the amount field ([AmountField]).
        val amountRow = QWidget()
        amountRow.setSizePolicy(amountRow.sizePolicy().horizontalPolicy(), QSizePolicy.Policy.Fixed)
        val amountRowLayout = QHBoxLayout(amountRow)
        amountRowLayout.setContentsMargins(0, 0, 0, 0)
        amountRowLayout.addWidget(amountField, 1)
        val currencyLabel = QLabel(Strings.CURRENCY)
        amountRowLayout.addWidget(currencyLabel)
        for (c in currencies) currencyCombo.addItem(c.name ?: "id:${c.id}")
        amountRowLayout.addWidget(currencyCombo, 1)
        layout.addRow(Strings.AMOUNT, amountRow)

        // Date
        dateEdit.setCalendarPopup(true)
        layout.addRow(Strings.DATE, dateEdit)

        // Counterparty
        counterpartyCombo.addItem("—")
        for (p in counterparties) counterpartyCombo.addItem(p.name ?: "id:${p.id}")
        layout.addRow(Strings.COUNTERPARTY, counterpartyCombo)

        // Account From
        accountFromCombo.addItem("—")
        for (a in accounts) accountFromCombo.addItem(a.name ?: "id:${a.id}")
        layout.addRow(Strings.ACCOUNT_FROM, accountFromCombo)

        // Account To
        accountToCombo.addItem("—")
        for (a in accounts) accountToCombo.addItem(a.name ?: "id:${a.id}")
        layout.addRow(Strings.ACCOUNT_TO, accountToCombo)

        // Comment
        commentField.setMaximumHeight(COMMENT_MAX_HEIGHT)
        layout.addRow(Strings.COMMENT, commentField)

        mainLayout.addWidget(fieldsWidget, 1)
        outerLayout.addLayout(mainLayout)

        // Error label
        errorLabel.setStyleSheet("color: red;")
        errorLabel.setWordWrap(true)
        outerLayout.addWidget(errorLabel)

        // Buttons: Save, Save and Close, Check duplicates, Cancel
        val buttonLayout = QHBoxLayout()
        // Both success actions carry Kalita's teal accent through the palette and look the same
        // (the approved mockups of 2026-12-11); «Сохранить» stays the dialog's default button.
        saveButton.applyAccentButtonStyle(defaultButton = true)
        saveButton.clicked.connect(QMetaObject.Slot1<Boolean> { saveOperation(closeAfter = false) })
        buttonLayout.addWidget(saveButton)

        saveCloseButton.applyAccentButtonStyle(defaultButton = false)
        saveCloseButton.clicked.connect(QMetaObject.Slot1<Boolean> { saveOperation(closeAfter = true) })
        buttonLayout.addWidget(saveCloseButton)

        checkDuplicatesButton.clicked.connect(QMetaObject.Slot1<Boolean> { onCheckDuplicates() })
        buttonLayout.addWidget(checkDuplicatesButton)

        cancelButton.clicked.connect(this::reject)
        buttonLayout.addWidget(cancelButton)
        outerLayout.addLayout(buttonLayout)

        loadDraftToForm()
    }

    private fun selectId(
        combo: io.qt.widgets.QComboBox,
        ids: List<Long>,
        targetId: Long?,
        offset: Int = 1,
    ) {
        val idx = targetId?.let { id -> ids.indexOfFirst { it == id } }
        if (idx != null && idx >= 0) {
            combo.setCurrentIndex(idx + offset)
        } else if (offset > 0) {
            combo.setCurrentIndex(0)
        }
    }

    private fun loadDraftToForm() {
        val draft = controller.operationForm.state.value.draft
        loadingForm = true
        try {
            selectId(typeCombo, types.map { it.id }, draft.typeId)
            draft.amount?.let { amountField.setText(Formatter.amount(it)) } ?: amountField.clear()
            selectId(currencyCombo, currencies.map { it.id }, draft.currencyId, offset = 0)
            val d = draft.date ?: LocalDate.now()
            dateEdit.setDate(QDate(d.year, d.monthValue, d.dayOfMonth))
            selectId(counterpartyCombo, counterparties.map { it.id }, draft.counterpartyId)
            selectId(accountFromCombo, accounts.map { it.id }, draft.accountFrom)
            selectId(accountToCombo, accounts.map { it.id }, draft.accountTo)
            budgetItemPicker.selectedId = draft.budgetItemId
            commentField.setPlainText(draft.comment.orEmpty())
        } finally {
            loadingForm = false
        }
        updateAccountFieldsEnabled(preserveOutOfBranchItemId = draft.budgetItemId)
    }

    private fun buildDraft(): OperationDraft {
        val typeIdx = typeCombo.currentIndex() - 1
        val typeId = types.getOrNull(typeIdx)?.id

        val amount = Formatter.parseAmount(amountField.text())

        val currIdx = currencyCombo.currentIndex()
        val currencyId = currencies.getOrNull(currIdx)?.id

        val qd = dateEdit.date()
        val date = LocalDate.of(qd.year(), qd.month(), qd.day())

        val cpIdx = counterpartyCombo.currentIndex() - 1
        val counterpartyId = counterparties.getOrNull(cpIdx)?.id

        val afIdx = accountFromCombo.currentIndex() - 1
        val accountFrom = if (accountFromCombo.isEnabled) accounts.getOrNull(afIdx)?.id else null

        val atIdx = accountToCombo.currentIndex() - 1
        val accountTo = if (accountToCombo.isEnabled) accounts.getOrNull(atIdx)?.id else null

        val budgetItemId = budgetItemPicker.selectedId

        val comment = commentField.toPlainText().takeIf { it.isNotBlank() }

        return OperationDraft(
            date = date,
            amount = amount,
            currencyId = currencyId,
            budgetItemId = budgetItemId,
            typeId = typeId,
            comment = comment,
            counterpartyId = counterpartyId,
            accountFrom = accountFrom,
            accountTo = accountTo,
        )
    }

    private fun updateAccountFieldsEnabled(preserveOutOfBranchItemId: Long? = null) {
        val type = types.getOrNull(typeCombo.currentIndex() - 1)
        val dataset = (controller.state.value as? AppState.Ready)?.dataset ?: Dataset.EMPTY
        val rules = kalita.core.OperationRules(dataset).accountRules(type?.kind)
        accountFromCombo.setEnabled(rules.fromEnabled)
        accountToCombo.setEnabled(rules.toEnabled)
        val transferItemId = controller.operationForm.transferBudgetItemId(type?.id)
        val rootId = type?.budgetRootId
        val tree = controller.dictionary.state.value.budgetTree
        val itemRootId =
            preserveOutOfBranchItemId
                ?.let { tree.path(it).firstOrNull()?.id }
        val itemOutsideBranch =
            preserveOutOfBranchItemId != null &&
                transferItemId == null &&
                rootId != null &&
                itemRootId != rootId
        budgetItemPicker.setTypeRoot(if (itemOutsideBranch) null else rootId, transferItemId)
    }

    /** «Проверить дубли» — the on-demand preview, without deciding or saving. */
    private fun onCheckDuplicates() {
        val enteredDraft = buildDraft()
        controller.operationForm.updateField { enteredDraft }
        val draft = controller.operationForm.state.value.draft
        val (dataset, report) = checkDraftDuplicates(controller, editId, draft) ?: return
        val candidateLabel = if (inboxId != null) Strings.INBOX_DRAFT else Strings.OPERATION_TITLE
        val text =
            report
                ?.let {
                    DuplicateTexts.report(
                        dataset,
                        listOf(DuplicateCandidate(candidateLabel, draft)),
                        it,
                    )
                }.orEmpty()
        QMessageBox.information(this, Strings.DUPLICATES_TITLE, text.ifEmpty { Strings.DUPLICATES_NONE })
    }

    private fun saveOperation(closeAfter: Boolean) {
        val enteredDraft = buildDraft()
        controller.operationForm.updateField { enteredDraft }
        val formState = controller.operationForm.state.value
        val draft = formState.draft
        if (formState.errors.isNotEmpty()) {
            errorLabel.setText(formState.errors.joinToString("\n") { Strings.validationError(it) })
            return
        }
        val targetInboxId = inboxId
        if (targetInboxId != null) {
            saveInboxDraft(targetInboxId, draft, closeAfter)
        } else {
            saveDatabaseOperation(draft, closeAfter)
        }
    }

    private fun saveDatabaseOperation(
        draft: OperationDraft,
        closeAfter: Boolean,
    ) {
        val dataset = (controller.state.value as? AppState.Ready)?.dataset ?: Dataset.EMPTY
        val plan = resolveOperationDuplicates(this, controller, editId, dataset, draft) ?: return
        val result =
            if (editId != null) {
                controller.updateOperation(editId, draft, plan)
            } else {
                controller.addOperation(draft, plan)
            }
        when (result) {
            is SubmitResult.Applied -> {
                saved = true
                savedOperationId =
                    editId
                        ?: result.tempKeys.values.lastOrNull()
                        ?: plan.updates.keys.firstOrNull()
                if (closeAfter) {
                    accept()
                } else {
                    errorLabel.setText("")
                    // Stay open for series entry — reset form for a new operation
                    controller.operationForm.newOperation(
                        types.getOrNull(typeCombo.currentIndex() - 1)?.kind,
                    )
                    loadDraftToForm()
                }
            }
            is SubmitResult.Conflicts ->
                QMessageBox.warning(
                    this,
                    AppStrings.CONFLICT_TITLE,
                    AppStrings.CONFLICT_EXTERNAL,
                )
            is SubmitResult.Failed -> QMessageBox.critical(this, AppStrings.ERROR_TITLE, result.reason)
        }
    }

    private fun saveInboxDraft(
        targetInboxId: String,
        draft: OperationDraft,
        closeAfter: Boolean,
    ) {
        runCatching { controller.updateAgentInboxDraft(targetInboxId, draft) }
            .onSuccess { result ->
                if (result["ok"]?.jsonPrimitive?.booleanOrNull == true) {
                    saved = true
                    errorLabel.setText("")
                    if (closeAfter) accept()
                } else {
                    val reason = result["error"]?.jsonPrimitive?.contentOrNull ?: result.toString()
                    QMessageBox.warning(this, Strings.INBOX_TITLE, InboxUiStrings.receiptDraftSaveError(reason))
                }
            }.onFailure { err ->
                QMessageBox.warning(
                    this,
                    Strings.INBOX_TITLE,
                    InboxUiStrings.receiptDraftSaveError(err.message ?: err.toString()),
                )
            }
    }

    override fun exec(): Int {
        super.exec()
        return if (saved) 1 else 0
    }

    private companion object {
        const val FORM_WIDTH = 700
        const val FORM_HEIGHT = 500
        const val PICKER_MIN_WIDTH = 220
        const val COMMENT_MAX_HEIGHT = 80
    }
}

private fun checkDraftDuplicates(
    controller: AppController,
    editId: Long?,
    draft: OperationDraft,
): Pair<Dataset, DuplicateReport?>? {
    val dataset = (controller.state.value as? AppState.Ready)?.dataset ?: return null
    val report =
        try {
            DuplicateControl.check(
                dataset,
                listOf(DuplicateCandidate(Strings.OPERATION_TITLE, draft)),
                editingId = editId,
                options = controller.duplicateOptions(),
            )
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
    return dataset to report
}

private fun resolveOperationDuplicates(
    parent: QWidget,
    controller: AppController,
    editId: Long?,
    dataset: Dataset,
    draft: OperationDraft,
): DuplicatePlan? {
    val defaultPlan = DuplicatePlan(inserts = setOf(0))
    val report =
        if (controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE) {
            try {
                DuplicateControl.check(
                    dataset,
                    listOf(DuplicateCandidate(Strings.OPERATION_TITLE, draft)),
                    editingId = editId,
                    options = controller.duplicateOptions(),
                )
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        } else {
            null
        }
    return if (report == null || report.clean) {
        defaultPlan
    } else {
        val session =
            DuplicateSession(
                listOf(DuplicateCandidate(Strings.OPERATION_TITLE, draft)),
                report,
                if (editId != null) DuplicateSource.EDIT else DuplicateSource.MANUAL,
            )
        when (DuplicateConflictDialog(parent, dataset, session).run()) {
            DuplicateConflictDialog.Result.Applied, DuplicateConflictDialog.Result.Later -> session.plan()
            DuplicateConflictDialog.Result.Cancelled -> null
        }
    }
}
