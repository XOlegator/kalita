// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QDate
import io.qt.core.QMetaObject
import io.qt.core.Qt
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QCheckBox
import io.qt.widgets.QComboBox
import io.qt.widgets.QDateEdit
import io.qt.widgets.QDialog
import io.qt.widgets.QGridLayout
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QInputDialog
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QTableWidget
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptReviewModel
import kalita.agent.api.budgetPath
import kalita.agent.api.receiptImageAvailable
import kalita.agent.api.receiptTotalDraft
import kalita.core.Dataset
import kalita.core.DuplicateCheckMode
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.ReceiptDuplicateCheck
import kalita.presentation.Formatter
import kalita.presentation.InboxUiStrings
import kalita.presentation.ReceiptDuplicateTexts
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import java.time.LocalDate

/**
 * The receipt window (dev_plan.md §12.19): shows the lines of one receipt an agent recognized, with
 * the budget item it picked for each, the running sum against the receipt total and the paying
 * account. The person fixes items, amounts and lines, then saves (one change set, the decision and
 * the corrections go to the learning layer) or rejects. All state and rules live in
 * [ReceiptReviewModel]; this class only binds it to widgets.
 *
 * Before anything is written the duplicate control runs ([DuplicateControl.check]): the universal
 * window ([DuplicateConflictDialog]) asks about every journal row that looks like the same purchase
 * — in the mode set by the settings, or right away from the «Проверить дубли» button.
 */
class ReceiptReviewDialog(
    parent: QWidget?,
    private val controller: AppController,
    private val proposal: ReceiptProposal,
) : QDialog(parent) {
    enum class Outcome { Saved, Rejected, Later }

    var outcome: Outcome = Outcome.Later
        private set

    private val dataset: Dataset = controller.currentDatabase() ?: Dataset.EMPTY
    private val model = ReceiptReviewModel(proposal, dataset)

    private val merchantField = QLineEdit()
    private val dateEdit = QDateEdit()
    private val accountCombo = QComboBox()
    private val currencyCombo = QComboBox()
    private val mergeCheck = QCheckBox(Strings.RECEIPT_MERGE)
    private val table = QTableWidget(0, 4)
    private val totalLabel = QLabel()
    private val problemsLabel = QLabel()
    private val duplicatesBox = ReceiptDuplicatesBox()
    private val saveButton = QPushButton(Strings.RECEIPT_SAVE)

    private val accounts = dataset.accounts.filter { !it.deleted }
    private val currencies = dataset.currencies.filter { !it.deleted }

    private var rebuilding = false

    init {
        setWindowTitle(Strings.RECEIPT_TITLE + (proposal.merchant?.let { " — $it" }.orEmpty()))
        resize(RECEIPT_DIALOG_WIDTH, RECEIPT_DIALOG_HEIGHT)
        val outer = QVBoxLayout(this)

        proposal.note?.takeIf { it.isNotBlank() }?.let { note ->
            val noteLabel = QLabel(InboxUiStrings.receiptAgentNote(note))
            noteLabel.setWordWrap(true)
            outer.addWidget(noteLabel)
        }

        // The approved mockup of 2026-12-11: «Магазин» full width, then «Дата», «Оплачено со
        // счёта» and «Валюта» share one row — the labels «Магазин»/«Дата» are the first column,
        // so both fields start at the same left edge (the grid aligns the columns itself).
        val form = QGridLayout()
        merchantField.setText(model.merchant.orEmpty())
        merchantField.textChanged.connect(QMetaObject.Slot1<String> { model.merchant = it })
        form.addWidget(QLabel(Strings.RECEIPT_MERCHANT), MERCHANT_ROW, LABEL_COLUMN)
        form.addWidget(merchantField, MERCHANT_ROW, LABEL_COLUMN, 1, FIELD_SPAN)

        dateEdit.setCalendarPopup(true)
        val d = model.date ?: LocalDate.now()
        dateEdit.setDate(QDate(d.year, d.monthValue, d.dayOfMonth))
        model.date = d
        dateEdit.dateChanged.connect(
            QMetaObject.Slot1<QDate> {
                model.date =
                    LocalDate.of(it.year(), it.month(), it.day())
                ; refresh()
            },
        )
        form.addWidget(QLabel(Strings.RECEIPT_DATE), FIELDS_ROW, LABEL_COLUMN)
        form.addWidget(dateEdit, FIELDS_ROW, DATE_COLUMN)

        accountCombo.addItem("—")
        for (a in accounts) accountCombo.addItem(a.name ?: "id:${a.id}")
        accounts.indexOfFirst { it.id == model.accountFromId }.takeIf { it >= 0 }?.let {
            accountCombo.setCurrentIndex(
                it + 1,
            )
        }
        accountCombo.currentIndexChanged.connect(
            QMetaObject.Slot1<Int> {
                model.accountFromId =
                    accounts.getOrNull(it - 1)?.id
                ; refresh()
            },
        )
        form.addWidget(QLabel(Strings.RECEIPT_ACCOUNT), FIELDS_ROW, ACCOUNT_LABEL_COLUMN)
        form.addWidget(accountCombo, FIELDS_ROW, ACCOUNT_COLUMN)

        for (c in currencies) currencyCombo.addItem(c.name ?: "id:${c.id}")
        currencies.indexOfFirst { it.id == model.currencyId }.takeIf { it >= 0 }?.let {
            currencyCombo.setCurrentIndex(
                it,
            )
        }
        model.currencyId = currencies.getOrNull(currencyCombo.currentIndex())?.id
        currencyCombo.currentIndexChanged.connect(
            QMetaObject.Slot1<Int> {
                model.currencyId =
                    currencies.getOrNull(it)?.id
                ; refresh()
            },
        )
        form.addWidget(QLabel(Strings.RECEIPT_CURRENCY), FIELDS_ROW, CURRENCY_LABEL_COLUMN)
        form.addWidget(currencyCombo, FIELDS_ROW, CURRENCY_COLUMN)
        form.setColumnStretch(DATE_COLUMN, DATE_STRETCH)
        form.setColumnStretch(ACCOUNT_COLUMN, ACCOUNT_STRETCH)
        form.setColumnStretch(CURRENCY_COLUMN, CURRENCY_STRETCH)
        outer.addLayout(form)

        table.setHorizontalHeaderLabels(
            listOf(
                Strings.RECEIPT_COL_TEXT,
                Strings.RECEIPT_COL_AMOUNT,
                Strings.RECEIPT_COL_ITEM,
                Strings.RECEIPT_COL_AGENT,
            ),
        )
        table.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        table.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        table.horizontalHeader()?.setStretchLastSection(true)
        table.setColumnWidth(0, COL_TEXT_WIDTH)
        table.setColumnWidth(1, COL_AMOUNT_WIDTH)
        table.setColumnWidth(2, COL_ITEM_WIDTH)
        outer.addWidget(table, 1)

        val lineButtons = QHBoxLayout()
        val addLine = QPushButton(Strings.RECEIPT_ADD_LINE)
        addLine.clicked.connect(
            QMetaObject.Slot1<Boolean> {
                model.addRow()
                rebuildTable()
            },
        )
        lineButtons.addWidget(addLine)
        val removeLine = QPushButton(Strings.RECEIPT_REMOVE_LINE)
        removeLine.clicked.connect(
            QMetaObject.Slot1<Boolean> {
                val index = table.currentRow()
                if (index in model.rows.indices) {
                    model.rows.removeAt(index)
                    rebuildTable()
                }
            },
        )
        lineButtons.addWidget(removeLine)
        mergeCheck.setChecked(model.mergeByItem)
        mergeCheck.toggled.connect(
            QMetaObject.Slot1<Boolean> {
                model.mergeByItem = it
                refresh()
            },
        )
        lineButtons.addWidget(mergeCheck, 1)
        outer.addLayout(lineButtons)

        totalLabel.setTextFormat(Qt.TextFormat.RichText)
        outer.addWidget(totalLabel)
        problemsLabel.setStyleSheet("color: ${dangerTextColor()};")
        problemsLabel.setWordWrap(true)
        outer.addWidget(problemsLabel)
        outer.addWidget(duplicatesBox.widget)

        val buttons = QHBoxLayout()
        if (receiptImageAvailable(proposal.imagePath)) {
            val image = QPushButton(Strings.RECEIPT_SHOW_IMAGE)
            image.clicked.connect(QMetaObject.Slot1<Boolean> { showReceiptImageDialog(this, proposal.imagePath) })
            buttons.addWidget(image)
        }
        val check = QPushButton(Strings.DUPLICATES_CHECK_BUTTON)
        check.clicked.connect(QMetaObject.Slot1<Boolean> { onCheckDuplicates() })
        buttons.addWidget(check)
        buttons.addStretch(1)
        // The approved mockup of 2026-12-11: «Сохранить в базу» first and accent-emphasized
        // (same native palette scheme as the operation form's «Сохранить»), then «Позже»/«Отклонить».
        saveButton.applyAccentButtonStyle(defaultButton = true)
        saveButton.clicked.connect(QMetaObject.Slot1<Boolean> { onSave() })
        buttons.addWidget(saveButton)
        val later = QPushButton(Strings.RECEIPT_LATER)
        later.clicked.connect(QMetaObject.Slot1<Boolean> { reject() })
        buttons.addWidget(later)
        val rejectButton = QPushButton(Strings.RECEIPT_REJECT)
        rejectButton.clicked.connect(QMetaObject.Slot1<Boolean> { onReject() })
        buttons.addWidget(rejectButton)
        outer.addLayout(buttons)

        rebuildTable()
    }

    private fun rebuildTable() {
        rebuilding = true
        table.setRowCount(model.rows.size)
        model.rows.forEachIndexed { i, row ->
            val text = QLineEdit(row.text)
            text.textChanged.connect(QMetaObject.Slot1<String> { row.text = it })
            table.setCellWidget(i, 0, text)

            // The same in-field calculator button as the operation form's «Сумма» ([AmountField]):
            // the trailing icon opens [CalculatorPopup] below the cell; its live display mirror and
            // "Ok" both land here as text, which the existing textChanged wiring already parses.
            val amount = AmountField()
            amount.setAlignment(Qt.AlignmentFlag.AlignRight)
            amount.setText(row.amount?.let { Formatter.amount(it) }.orEmpty())
            amount.textChanged.connect(
                QMetaObject.Slot1<String> {
                    row.amount = parseReceiptAmount(it)
                    refresh()
                },
            )
            table.setCellWidget(i, 1, amount)

            val itemButton = QPushButton(budgetPath(dataset, row.budgetItemId) ?: Strings.RECEIPT_NO_ITEM)
            itemButton.clicked.connect(
                QMetaObject.Slot0 {
                    if (pickReceiptBudgetItem(this, controller, dataset, row)) {
                        itemButton.setText(budgetPath(dataset, row.budgetItemId) ?: Strings.RECEIPT_NO_ITEM)
                        refresh()
                    }
                },
            )
            table.setCellWidget(i, 2, itemButton)
            table.setCellWidget(
                i,
                COL_AGENT,
                QLabel(agentOriginText(dataset, row.originIndex?.let(proposal.lines::getOrNull))),
            )
        }
        rebuilding = false
        refresh()
    }

    /**
     * Recomputes the sum line, highlights the rows the person changed, enables/disables
     * «Сохранить» and refreshes the duplicates preview.
     */
    private fun refresh() {
        if (rebuilding) return
        val total = model.linesTotal()
        val diff = model.difference()
        val sumText = "${InboxUiStrings.RECEIPT_LINES_TOTAL} <b>${Formatter.amount(total)}</b>"
        val receiptText =
            proposal.total
                ?.let {
                    " &nbsp;·&nbsp; ${InboxUiStrings.RECEIPT_TICKET_TOTAL} <b>${Formatter.amount(it)}</b>"
                }.orEmpty()
        val diffText =
            when {
                diff == null -> ""
                diff.signum() == 0 ->
                    " &nbsp;<span style=\"color:${successTextColor()};\">✓ ${InboxUiStrings.RECEIPT_MATCH}</span>"
                else ->
                    " &nbsp;<span style=\"color:${dangerTextColor()};\">" +
                        "${InboxUiStrings.receiptTotalDiff(Formatter.amount(diff))}</span>"
            }
        totalLabel.setText(sumText + receiptText + diffText)
        model.rows.forEachIndexed { i, row ->
            val agentLabel = table.cellWidget(i, 3) as? QLabel
            agentLabel?.setStyleSheet(if (model.changedByPerson(row)) "color: #b26a00; font-weight: bold;" else "")
        }
        val problems = model.problems()
        problemsLabel.setText(problems.joinToString("\n"))
        problemsLabel.setVisible(problems.isNotEmpty())
        saveButton.setEnabled(problems.isEmpty())
        duplicatesBox.render(dataset, currentReport(includeIncompleteTotal = true), model.rows.size)
    }

    private fun currentReport(includeIncompleteTotal: Boolean = false): DuplicateReport? =
        try {
            ReceiptDuplicateCheck.check(
                dataset,
                model.duplicateCandidates(),
                options = controller.duplicateOptions(),
                totalDraftOverride = if (includeIncompleteTotal) model.receiptTotalDraft() else null,
            )
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IllegalStateException) {
            null
        }

    private fun onSave() {
        val report =
            if (controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE) {
                currentReport()?.takeIf { !it.clean }
            } else {
                null
            }
        val (plan, matchedIds) =
            if (report != null) {
                resolveAndMaybeSave(report) ?: return
            } else {
                DuplicatePlan(inserts = model.drafts().indices.toSet()) to emptyList()
            }
        saveWithPlan(plan, matchedIds)
    }

    /** «Проверить дубли»: the check on demand, whatever the mode; a resolved check leads straight into saving. */
    private fun onCheckDuplicates() {
        val report = currentReport()
        if (report == null || report.clean) {
            QMessageBox.information(
                this,
                Strings.DUPLICATES_TITLE,
                Strings.DUPLICATES_NONE + if (report?.truncated == true) "\n" + Strings.DUPLICATES_TRUNCATED else "",
            )
            return
        }
        val (plan, matchedIds) = resolveAndMaybeSave(report) ?: return
        saveWithPlan(plan, matchedIds)
    }

    /** Opens the universal window; `null` when the person chose to defer or cancel (nothing is saved). */
    private fun resolveAndMaybeSave(report: DuplicateReport): Pair<DuplicatePlan, List<Long>>? {
        val session = DuplicateSession(model.duplicateCandidates(), report, DuplicateSource.RECEIPT)
        return when (DuplicateConflictDialog(this, dataset, session).run()) {
            DuplicateConflictDialog.Result.Applied -> {
                val matched =
                    model
                        .drafts()
                        .indices
                        .mapNotNull { i -> session.outcome(i) as? DuplicateSession.Outcome.Merge }
                        .flatMap { it.rows }
                        .distinct()
                session.plan() to matched
            }
            DuplicateConflictDialog.Result.Later -> {
                model.duplicateWarning = ReceiptDuplicateTexts.report(dataset, report, model.rows.size)
                saveReviewDraft()
                outcome = Outcome.Later
                accept()
                null
            }
            DuplicateConflictDialog.Result.Cancelled -> null
        }
    }

    private fun saveWithPlan(
        plan: DuplicatePlan,
        matchedRowIds: List<Long> = emptyList(),
    ) {
        model.duplicateWarning = null
        when (val result = controller.saveReceipt(model, plan, matchedRowIds)) {
            is SubmitResult.Applied -> {
                outcome = Outcome.Saved
                accept()
            }
            is SubmitResult.Failed -> problemsLabel.setText(result.reason)
            is SubmitResult.Conflicts ->
                problemsLabel.setText(InboxUiStrings.receiptConflicts(result.conflicts.size))
        }
    }

    private fun onReject() {
        val reason =
            QInputDialog.getText(
                this,
                Strings.RECEIPT_REJECT_REASON_TITLE,
                Strings.RECEIPT_REJECT_REASON,
                QLineEdit.EchoMode.Normal,
                "",
            )
                ?: return
        val ignoreBank =
            if (controller.inboxHasBankTx(proposal.id)) {
                askLocalizedYesNo(
                    this,
                    Strings.RECEIPT_REJECT_REASON_TITLE,
                    InboxUiStrings.RECEIPT_IGNORE_BANK_PROMPT,
                )
            } else {
                false
            }
        if (!saveReviewDraft()) return
        controller.rejectReceipt(proposal.copy(reviewDraft = model.reviewDraft()), reason, ignoreBank)
        outcome = Outcome.Rejected
        accept()
    }

    override fun reject() {
        if (saveReviewDraft()) {
            outcome = Outcome.Later
            super.reject()
        }
    }

    /** Keeps the unfinished edits (and the duplicates warning, if there is one) next to the proposal. */
    private fun saveReviewDraft(): Boolean =
        try {
            model.duplicateWarning =
                currentReport(includeIncompleteTotal = true)
                    ?.let { ReceiptDuplicateTexts.report(dataset, it, model.rows.size) }
                    ?.ifEmpty { null }
            controller.saveReceiptReviewDraft(model)
            true
        } catch (e: java.io.IOException) {
            problemsLabel.setText(InboxUiStrings.receiptDraftSaveError(e.message ?: e.toString()))
            false
        } catch (e: IllegalStateException) {
            problemsLabel.setText(InboxUiStrings.receiptDraftSaveError(e.message ?: e.toString()))
            false
        } catch (e: IllegalArgumentException) {
            problemsLabel.setText(InboxUiStrings.receiptDraftSaveError(e.message ?: e.toString()))
            false
        }

    private companion object {
        const val MERCHANT_ROW = 0
        const val FIELDS_ROW = 1
        const val LABEL_COLUMN = 0
        const val DATE_COLUMN = 1
        const val ACCOUNT_LABEL_COLUMN = 2
        const val ACCOUNT_COLUMN = 3
        const val CURRENCY_LABEL_COLUMN = 4
        const val CURRENCY_COLUMN = 5
        const val FIELD_SPAN = 5
        const val DATE_STRETCH = 2
        const val ACCOUNT_STRETCH = 2
        const val CURRENCY_STRETCH = 1
        const val RECEIPT_DIALOG_WIDTH = 900
        const val RECEIPT_DIALOG_HEIGHT = 560
        const val COL_TEXT_WIDTH = 300
        const val COL_AMOUNT_WIDTH = 120 // wide enough for the amount plus the calculator action icon
        const val COL_ITEM_WIDTH = 280
        const val COL_AGENT = 3
    }
}
