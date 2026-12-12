// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QItemSelectionModel
import io.qt.core.QMetaObject
import io.qt.core.QModelIndex
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QDialog
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QTabWidget
import io.qt.widgets.QTableWidget
import io.qt.widgets.QTableWidgetItem
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.agent.api.inboxDuplicatesHint
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateCheckMode
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.presentation.Strings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal val agentHeaders =
    listOf(
        "Создано",
        "Дата",
        "Сумма",
        "Валюта",
        "Тип",
        "Статья",
        "Контрагент",
        "Со счёта",
        "На счёт",
        "Комментарий",
        Strings.INBOX_POSSIBLE_DUPLICATES,
        "Агент",
        "Запрос",
        "ID",
    )
private val agentIdColumn = agentHeaders.indexOf("ID")

internal fun agentInboxRows(
    result: JsonObject,
    locale: Locale = Locale.getDefault(Locale.Category.FORMAT),
    zone: ZoneId = ZoneId.systemDefault(),
): List<List<String>> =
    result.getValue("entries").jsonArray.map { element ->
        val entry = element.jsonObject
        val preview = entry.getValue("preview").jsonObject

        fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
        val created = entry.text("createdAt")
        val date = preview.text("date")
        val formattedCreated =
            runCatching {
                DateTimeFormatter
                    .ofLocalizedDateTime(
                        FormatStyle.MEDIUM,
                    ).withLocale(locale)
                    .format(Instant.parse(created).atZone(zone))
            }.getOrDefault(created)
        val formattedDate =
            runCatching {
                DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(LocalDate.parse(date))
            }.getOrDefault(date)
        listOf(formattedCreated, formattedDate) +
            listOf(
                "amount",
                "currency",
                "operationType",
                "budgetItem",
                "counterparty",
                "accountFrom",
                "accountTo",
                "comment",
            ).map { preview.text(it) } +
            // The journal rows that look like this draft's purchase (dev_plan.md «Контроль дублей»).
            inboxDuplicatesHint(entry) +
            listOf(entry.text("device"), entry.text("clientRequestId"), entry.text("id"))
    }

internal class InboxDialog(
    parent: QWidget?,
    private val controller: AppController,
    /** Runs after a confirmation changed something — the main window's views follow it. */
    private val onChanged: () -> Unit = {},
) : QDialog(parent) {
    internal val agents =
        table(agentHeaders).apply {
            setSelectionMode(QAbstractItemView.SelectionMode.ExtendedSelection)
        }
    private val recovery = table(agentHeaders)
    private val banks =
        table(listOf("Источник", "ID", "Счёт", "Дата", "Сумма", "Валюта", "Описание", "Продавец", "MCC"))
    private val agentStatus = QLabel()
    private val recoveryStatus = QLabel()
    private val bankStatus = QLabel()
    internal val approveButton = QPushButton("Подтвердить")
    internal val checkDuplicatesButton = QPushButton(Strings.DUPLICATES_CHECK_BUTTON)
    internal val rejectButton = QPushButton("Отклонить")

    init {
        setWindowTitle(Strings.INBOX_TITLE)
        resize(INBOX_DIALOG_WIDTH, INBOX_DIALOG_HEIGHT)
        val layout = QVBoxLayout(this)
        val tabs = QTabWidget()
        val agentPage = io.qt.widgets.QWidget()
        val agentLayout = QVBoxLayout(agentPage)
        agentLayout.addWidget(agentStatus)
        agents.doubleClicked.connect(
            QMetaObject.Slot1<QModelIndex> { index -> if (index.isValid) editAgentDraft(index.row()) },
        )
        agentLayout.addWidget(agents, 1)
        val agentButtons = QHBoxLayout()
        approveButton.applyAccentButtonStyle(defaultButton = false)
        approveButton.clicked.connect(QMetaObject.Slot0 { decideAgent(approve = true) })
        agentButtons.addWidget(approveButton)
        // The duplicate control on demand, whatever the check mode (dev_plan.md «Контроль дублей»).
        checkDuplicatesButton.clicked.connect(QMetaObject.Slot0 { decideAgent(approve = true, checkDuplicates = true) })
        agentButtons.addWidget(checkDuplicatesButton)
        rejectButton.clicked.connect(QMetaObject.Slot0 { decideAgent(approve = false) })
        agentButtons.addWidget(rejectButton)
        agentLayout.addLayout(agentButtons)
        tabs.addTab(agentPage, "Черновики агентов")
        val recoveryPage = io.qt.widgets.QWidget()
        val recoveryLayout = QVBoxLayout(recoveryPage)
        recoveryLayout.addWidget(recoveryStatus)
        recoveryLayout.addWidget(recovery, 1)
        val recoveryButtons = QHBoxLayout()
        val committed = QPushButton("Операция записана")
        committed.clicked.connect(QMetaObject.Slot0 { resolveAgent(true) })
        recoveryButtons.addWidget(committed)
        val notCommitted = QPushButton("Операция не записана")
        notCommitted.clicked.connect(QMetaObject.Slot0 { resolveAgent(false) })
        recoveryButtons.addWidget(notCommitted)
        recoveryLayout.addLayout(recoveryButtons)
        tabs.addTab(recoveryPage, "Прерванные подтверждения")
        val bankPage = io.qt.widgets.QWidget()
        val bankLayout = QVBoxLayout(bankPage)
        bankLayout.addWidget(bankStatus)
        bankLayout.addWidget(banks, 1)
        val process = QPushButton("Обработать банковские строки…")
        process.clicked.connect(
            QMetaObject.Slot0 {
                runPendingStatements(this, controller)
                onChanged()
                refresh()
            },
        )
        bankLayout.addWidget(process)
        tabs.addTab(bankPage, "Банковские строки")
        layout.addWidget(tabs, 1)
        val refresh = QPushButton(MaterialIcons.icon("refresh"), "Обновить")
        refresh.clicked.connect(QMetaObject.Slot0 { refresh() })
        layout.addWidget(refresh)
        refresh()
    }

    private fun refresh() {
        agents.setRowCount(0)
        recovery.setRowCount(0)
        banks.setRowCount(0)
        if (controller.state.value !is AppState.Ready) return
        runCatching {
            agentInboxRows(controller.agentInbox()) to agentInboxRows(controller.agentInboxRecovery())
        }.onSuccess { (rows, recoveryRows) ->
            fill(agents, rows)
            fill(recovery, recoveryRows)
            agentStatus.setText("Черновиков: ${rows.size}. Прерванных подтверждений: ${recoveryRows.size}.")
            recoveryStatus.setText(
                "Проверьте журнал базы и историю изменений. Неоднозначные операции оставьте без восстановления.",
            )
        }.onFailure {
            agentStatus.setText("Не удалось прочитать черновики: ${it.message ?: it}")
            recoveryStatus.setText("Не удалось прочитать прерванные подтверждения: ${it.message ?: it}")
        }
        runCatching { controller.pendingStatements() }
            .onSuccess { rows ->
                fill(
                    banks,
                    rows.map {
                        listOf(
                            it.source,
                            it.externalId,
                            it.bankAccount,
                            it.postedAt.toString(),
                            it.amount.toPlainString(),
                            it.currency,
                            it.description,
                            it.merchant.orEmpty(),
                            it.mcc.orEmpty(),
                        )
                    },
                )
                bankStatus.setText("Ожидающих строк: ${rows.size}")
            }.onFailure { bankStatus.setText("Не удалось прочитать банковские строки: ${it.message ?: it}") }
    }

    private fun selectedAgentIds(): List<String> {
        val rows =
            agents
                .selectionModel()
                ?.selectedRows()
                ?.map { it.row() }
                ?.distinct()
                ?.sorted()
                .orEmpty()
        return rows.mapNotNull { row -> agents.item(row, agentIdColumn)?.text()?.takeIf { it.isNotEmpty() } }
    }

    private fun selectAgentRowById(id: String) {
        val row = (0 until agents.rowCount()).firstOrNull { agents.item(it, agentIdColumn)?.text() == id }
        val model = agents.model()
        val selection = agents.selectionModel()
        if (row != null && model != null && selection != null) {
            val flags =
                QItemSelectionModel.SelectionFlag.ClearAndSelect.value() or
                    QItemSelectionModel.SelectionFlag.Rows.value()
            selection.select(model.index(row, 0), QItemSelectionModel.SelectionFlags(flags))
            agents.setCurrentCell(row, 0)
        }
    }

    internal fun editAgentDraft(row: Int) {
        val id = agents.item(row, agentIdColumn)?.text()?.takeIf { it.isNotEmpty() } ?: return
        val draft = controller.agentInboxDraft(id)
        if (draft == null) {
            QMessageBox.information(this, Strings.INBOX_TITLE, "Черновик больше не ожидает подтверждения.")
            refresh()
            return
        }
        controller.operationForm.editOperation(draft)
        val dialog = OperationFormDialog(this, controller, Strings.EDIT_INBOX_DRAFT, inboxId = id)
        if (dialog.exec() != 0) {
            refresh()
            selectAgentRowById(id)
        }
    }

    private fun decideAgent(
        approve: Boolean,
        checkDuplicates: Boolean = false,
    ) {
        val ids = selectedAgentIds()
        if (ids.isEmpty()) {
            QMessageBox.information(this, "Входящие", "Выберите черновик.")
            return
        }
        val result = executeAgentDecision(ids, approve, checkDuplicates) ?: return
        result
            .onSuccess {
                if (it["ok"]?.jsonPrimitive?.booleanOrNull != true) {
                    QMessageBox.warning(this, "Входящие", "Не удалось обработать черновик: $it")
                }
            }.onFailure { QMessageBox.warning(this, "Входящие", "Не удалось обработать черновик: ${it.message ?: it}") }
        onChanged()
        refresh()
    }

    private fun executeAgentDecision(
        ids: List<String>,
        approve: Boolean,
        checkDuplicates: Boolean,
    ): Result<kotlinx.serialization.json.JsonObject>? =
        if (approve) {
            approvePlan(ids, checkDuplicates)?.let { plan ->
                runCatching { controller.approveAgentInbox(ids, plan) }
            }
        } else {
            val prompt =
                if (ids.size == 1) {
                    "Отклонить черновик ${ids.single()}?"
                } else {
                    "Отклонить выбранные черновики (${ids.size})?"
                }
            if (QMessageBox.question(this, "Входящие", prompt) == QMessageBox.StandardButton.Yes) {
                runCatching { controller.rejectAgentInbox(ids) }
            } else {
                null
            }
        }

    /**
     * How the selected drafts are confirmed. Any draft (or receipt group) that looks like a
     * purchase already in the journal goes through the universal window (dev_plan.md «Контроль
     * дублей»), and the answers become the plan the confirmation is written with — a draft gives
     * way to old rows, or they to it, or it is written beside them. The check runs by itself in
     * the mode that checks every save, and from «Проверить дубли» in either mode. `null` when the
     * person stepped back: the drafts stay pending and nothing is written.
     */
    private fun approvePlan(
        ids: List<String>,
        checkDuplicates: Boolean,
    ): DuplicatePlan? {
        val write = DuplicatePlan(inserts = ids.indices.toSet())
        if (checkDuplicates || controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE) {
            val dataset = (controller.state.value as? AppState.Ready)?.dataset
            val drafts = controller.agentInboxDrafts(ids)
            val report = controller.agentInboxDuplicateReport(ids)
            if (dataset != null && drafts != null && report?.clean == false) {
                val candidates = drafts.map { DuplicateCandidate(Strings.INBOX_DRAFT, it) }
                val session = DuplicateSession(candidates, report, DuplicateSource.INBOX)
                return when (DuplicateConflictDialog(this, dataset, session).run()) {
                    DuplicateConflictDialog.Result.Applied -> session.plan()
                    DuplicateConflictDialog.Result.Later, DuplicateConflictDialog.Result.Cancelled -> null
                }
            }
            if (checkDuplicates) QMessageBox.information(this, Strings.DUPLICATES_TITLE, Strings.DUPLICATES_NONE)
        }
        val prompt =
            if (ids.size ==
                1
            ) {
                "Подтвердить черновик ${ids.single()}?"
            } else {
                "Подтвердить выбранные черновики (${ids.size})?"
            }
        return if (QMessageBox.question(this, "Входящие", prompt) == QMessageBox.StandardButton.Yes) write else null
    }

    private fun resolveAgent(committed: Boolean) {
        val row = recovery.currentRow()
        val id = if (row >= 0) recovery.item(row, agentIdColumn)?.text() else null
        if (id.isNullOrEmpty()) {
            QMessageBox.information(this, "Восстановление", "Выберите прерванное подтверждение.")
            return
        }
        val outcome =
            if (committed) {
                "Операция точно записана: черновик будет отмечен подтверждённым. Если это ошибка, операция может быть потеряна."
            } else {
                "Операция точно не записана: черновик вернётся в ожидание. Если это ошибка, повторное подтверждение может создать дубликат."
            }
        val question =
            """
            Проверьте журнал базы и историю изменений.

            $outcome

            Вы проверили черновик $id и уверены в результате?
            """.trimIndent()
        if (QMessageBox.question(this, "Восстановление", question) != QMessageBox.StandardButton.Yes) {
            return
        }
        runCatching { controller.resolveAgentInbox(id, committed) }
            .onSuccess { result ->
                if (result["ok"]?.jsonPrimitive?.booleanOrNull != true) {
                    QMessageBox.warning(this, "Восстановление", "Не удалось восстановить черновик: $result")
                }
            }.onFailure {
                QMessageBox.warning(
                    this,
                    "Восстановление",
                    "Не удалось восстановить черновик: ${it.message ?: it}",
                )
            }
        refresh()
    }

    private fun table(headers: List<String>): QTableWidget =
        QTableWidget(0, headers.size).also {
            it.setHorizontalHeaderLabels(headers)
            it.verticalHeader()?.setVisible(false)
            it.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
            it.setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
            it.horizontalHeader()?.setStretchLastSection(true)
        }

    private fun fill(
        table: QTableWidget,
        rows: List<List<String>>,
    ) {
        table.setRowCount(rows.size)
        rows.forEachIndexed {
            row,
            values,
            ->
            values.forEachIndexed {
                column,
                value,
                ->
                table.setItem(row, column, QTableWidgetItem(value))
            }
        }
        table.resizeColumnsToContents()
    }

    private companion object {
        const val INBOX_DIALOG_WIDTH = 1100
        const val INBOX_DIALOG_HEIGHT = 600
    }
}
