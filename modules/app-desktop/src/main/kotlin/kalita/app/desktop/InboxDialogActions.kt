// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QMessageBox
import io.qt.widgets.QTableWidget
import io.qt.widgets.QTableWidgetItem
import io.qt.widgets.QWidget
import kalita.agent.api.ReceiptProposal
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateCheckMode
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.OperationDraft
import kalita.presentation.Strings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

internal fun openReceiptReviewForTarget(
    parent: QWidget,
    controller: AppController,
    proposal: ReceiptProposal,
): Boolean {
    val dialog = ReceiptReviewDialog(parent, controller, proposal)
    dialog.exec()
    return dialog.outcome != ReceiptReviewDialog.Outcome.Later
}

internal fun openOperationFormForDraft(
    parent: QWidget,
    controller: AppController,
    id: String,
    draft: OperationDraft,
): Boolean {
    controller.operationForm.editOperation(draft)
    val dialog = OperationFormDialog(parent, controller, Strings.EDIT_INBOX_DRAFT, inboxId = id)
    return dialog.exec() != 0
}

internal fun buildInboxApprovalDecision(
    parent: QWidget,
    controller: AppController,
    ids: List<String>,
    checkDuplicates: Boolean,
): InboxApprovalDecision? {
    val write = InboxApprovalDecision(DuplicatePlan(inserts = ids.indices.toSet()), emptyMap())
    if (checkDuplicates || controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE) {
        val dataset = (controller.state.value as? AppState.Ready)?.dataset
        val drafts = controller.agentInboxDrafts(ids)
        val report = controller.agentInboxDuplicateReport(ids)
        if (dataset != null && drafts != null && report?.clean == false) {
            val candidates = drafts.map { DuplicateCandidate(Strings.INBOX_DRAFT, it) }
            val session = DuplicateSession(candidates, report, DuplicateSource.INBOX)
            return when (DuplicateConflictDialog(parent, dataset, session).run()) {
                DuplicateConflictDialog.Result.Applied ->
                    InboxApprovalDecision(session.plan(), matchedRowsByIndex(ids, session))
                DuplicateConflictDialog.Result.Later, DuplicateConflictDialog.Result.Cancelled -> null
            }
        }
        if (checkDuplicates) QMessageBox.information(parent, Strings.DUPLICATES_TITLE, Strings.DUPLICATES_NONE)
    }
    val prompt =
        if (ids.size == 1) {
            "Подтвердить черновик ${ids.single()}?"
        } else {
            "Подтвердить выбранные черновики (${ids.size})?"
        }
    return if (QMessageBox.question(parent, Strings.INBOX_TITLE, prompt) == QMessageBox.StandardButton.Yes) {
        write
    } else {
        null
    }
}

private fun matchedRowsByIndex(
    ids: List<String>,
    session: DuplicateSession,
): Map<Int, List<Long>> {
    val out = HashMap<Int, List<Long>>()
    for (index in ids.indices) {
        val outcome = session.outcome(index)
        if (outcome is DuplicateSession.Outcome.Merge) {
            out[index] = outcome.rows.toList()
        }
    }
    return out
}

internal fun confirmInboxReject(
    parent: QWidget,
    ids: List<String>,
    hasBankTx: Boolean,
): Pair<Boolean, Boolean>? {
    val prompt =
        if (ids.size == 1) {
            "Отклонить черновик ${ids.single()}?"
        } else {
            "Отклонить выбранные черновики (${ids.size})?"
        }
    return if (QMessageBox.question(parent, Strings.INBOX_TITLE, prompt) != QMessageBox.StandardButton.Yes) {
        null
    } else if (!hasBankTx) {
        true to false
    } else {
        val ignoreAnswer =
            QMessageBox.question(
                parent,
                Strings.INBOX_TITLE,
                "Пометить выбранные банковские строки как игнорируемые " +
                    "(повторный импорт выписки не создаст их снова)?",
            )
        true to (ignoreAnswer == QMessageBox.StandardButton.Yes)
    }
}

internal fun createRecoveryTable(): QTableWidget =
    QTableWidget(0, agentHeaders.size).also {
        it.setHorizontalHeaderLabels(agentHeaders)
        it.verticalHeader()?.setVisible(false)
        it.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        it.setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
        it.horizontalHeader()?.setStretchLastSection(true)
    }

internal fun populateRecoveryTable(
    table: QTableWidget,
    rows: List<List<String>>,
) {
    table.setRowCount(rows.size)
    rows.forEachIndexed { row, values ->
        values.forEachIndexed { column, value -> table.setItem(row, column, QTableWidgetItem(value)) }
    }
    table.resizeColumnsToContents()
}

internal fun resolveSelectedRecoveryEntry(
    parent: QWidget,
    controller: AppController,
    recovery: QTableWidget,
    committed: Boolean,
): Boolean {
    val row = recovery.currentRow()
    val id = if (row >= 0) recovery.item(row, agentIdColumn)?.text() else null
    if (id.isNullOrEmpty()) {
        QMessageBox.information(parent, "Восстановление", "Выберите прерванное подтверждение.")
        return false
    }
    val outcome =
        if (committed) {
            "Операция точно записана: черновик будет отмечен подтверждённым. " +
                "Если это ошибка, операция может быть потеряна."
        } else {
            "Операция точно не записана: черновик вернётся в ожидание. " +
                "Если это ошибка, повторное подтверждение может создать дубликат."
        }
    val question =
        """
        Проверьте журнал базы и историю изменений.

        $outcome

        Вы проверили черновик $id и уверены в результате?
        """.trimIndent()
    val confirmed = QMessageBox.question(parent, "Восстановление", question) == QMessageBox.StandardButton.Yes
    if (confirmed) {
        runCatching { controller.resolveAgentInbox(id, committed) }
            .onSuccess { result ->
                if (result["ok"]?.jsonPrimitive?.booleanOrNull != true) {
                    QMessageBox.warning(parent, "Восстановление", "Не удалось восстановить черновик: $result")
                }
            }.onFailure {
                QMessageBox.warning(
                    parent,
                    "Восстановление",
                    "Не удалось восстановить черновик: ${it.message ?: it}",
                )
            }
    }
    return confirmed
}

internal fun executeAgentApprove(
    parent: QWidget,
    controller: AppController,
    ids: List<String>,
    checkDuplicates: Boolean,
): Boolean {
    val result =
        buildInboxApprovalDecision(parent, controller, ids, checkDuplicates)?.let { decision ->
            runCatching { controller.approveAgentInbox(ids, decision.plan, decision.matchedRowsByIndex) }
        }
    reportInboxActionResult(parent, result)
    return result != null
}

internal fun executeAgentReject(
    parent: QWidget,
    controller: AppController,
    ids: List<String>,
    hasBankTx: Boolean,
): Boolean {
    val result =
        confirmInboxReject(parent, ids, hasBankTx)?.let { confirm ->
            runCatching { controller.rejectAgentInbox(ids, ignoreBankTransactions = confirm.second) }
        }
    reportInboxActionResult(parent, result)
    return result != null
}

private fun reportInboxActionResult(
    parent: QWidget,
    result: Result<JsonObject>?,
) {
    result
        ?.onSuccess {
            if (it["ok"]?.jsonPrimitive?.booleanOrNull != true) {
                QMessageBox.warning(parent, Strings.INBOX_TITLE, "Не удалось обработать черновик: $it")
            }
        }?.onFailure {
            QMessageBox.warning(parent, Strings.INBOX_TITLE, "Не удалось обработать черновик: ${it.message ?: it}")
        }
}
