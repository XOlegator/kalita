// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kalita.agent.api.inboxDuplicatesHint
import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateCheckMode
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.presentation.Strings
import kalita.plugin.api.BankTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The duplicate control's questions about a draft the person is confirming; its answers become the plan the confirmation writes. */
private class InboxDuplicates(val session: DuplicateSession, val inboxId: String)

@Composable
internal fun InboxScreen(controller: AndroidAppController, dataset: Dataset, readOnly: Boolean, onBack: () -> Unit, onReconcile: () -> Unit) {
    var transactions by remember { mutableStateOf<List<BankTransaction>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var agents by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var recovering by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var agentError by remember { mutableStateOf<String?>(null) }
    /** A line for the person that is not an error — «похожих операций не найдено». */
    var notice by remember { mutableStateOf<String?>(null) }
    var confirmation by remember { mutableStateOf<Pair<String, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var duplicates by remember { mutableStateOf<InboxDuplicates?>(null) }
    val scope = rememberCoroutineScope()
    fun refresh() {
        runCatching { controller.pendingStatements() }
            .onSuccess { transactions = it; error = null }
            .onFailure { transactions = emptyList(); error = it.message ?: it.toString() }
        runCatching { controller.agentInbox() }
            .onSuccess { (pending, applying) ->
                agents = pending.getValue("entries").jsonArray.map { it.jsonObject }
                recovering = applying.getValue("entries").jsonArray.map { it.jsonObject }
                agentError = null
            }
            .onFailure { agents = emptyList(); recovering = emptyList(); agentError = it.message ?: it.toString() }
    }
    fun process(id: String, action: String, plan: DuplicatePlan = DuplicatePlan(inserts = setOf(0))) {
        notice = null
        scope.launch {
            busy = true
            val result = runCatching { withContext(Dispatchers.IO) { controller.processAgentInbox(id, action, plan) } }
            refresh()
            result.onSuccess {
                if (it["ok"]?.jsonPrimitive?.booleanOrNull != true) agentError = it.toString()
            }.onFailure { agentError = it.message ?: it.toString() }
            busy = false
        }
    }
    /**
     * «Подтвердить» with the duplicate control (dev_plan.md «Контроль дублей»): a draft that looks like
     * a purchase already in the journal goes through the universal window first, and its answers
     * become the plan the confirmation writes with. The check runs by itself in the mode that checks
     * every save, and always from «Проверить дубли». Stepping back in the window leaves the draft pending.
     */
    fun approve(id: String, checkDuplicates: Boolean) {
        notice = null
        busy = true
        scope.launch {
            // The settings file and a pass over the journal: off the main thread.
            val (check, draft, report) = withContext(Dispatchers.Default) {
                val check = checkDuplicates || controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE
                Triple(check, controller.agentInboxDraft(id), if (check) controller.agentInboxDuplicateReport(id) else null)
            }
            when {
                draft != null && report != null && !report.clean ->
                    duplicates = InboxDuplicates(DuplicateSession(listOf(DuplicateCandidate(Strings.INBOX_DRAFT, draft)), report, DuplicateSource.INBOX), id)
                checkDuplicates -> {
                    // Nothing alike: the confirmation goes on, with the result said out loud.
                    process(id, "approve")
                    notice = Strings.DUPLICATES_NONE
                }
                else -> process(id, "approve")
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(controller) { refresh() }
    confirmation?.let { (id, action) ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text("Проверка операции") },
            text = { Text(if (action == "committed" || action == "notCommitted")
                "Проверьте журнал базы перед восстановлением. Неверный выбор может привести к повторной операции. Вы уверены?"
                else if (action == "approve-checked") "Сверить черновик с журналом и подтвердить его?"
                else "Выполнить выбранное действие с черновиком?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmation = null
                    if (action == "approve-checked") approve(id, checkDuplicates = true) else process(id, action)
                }) { Text("Подтвердить") }
            },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Отмена") } },
        )
    }
    duplicates?.let { pending ->
        DuplicateResolveDialog(pending.session, dataset, onFinished = { result ->
            duplicates = null
            when (result) {
                // Later and Cancelled are the same here: the draft stays pending, nothing is written.
                DuplicateSessionResult.APPLIED -> process(pending.inboxId, "approve", pending.session.plan())
                DuplicateSessionResult.LATER, DuplicateSessionResult.CANCELLED -> Unit
            }
        })
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Входящие")
        TextButton(onClick = onBack) { Text("Назад") }
        TextButton(onClick = { refresh() }) { Text("Обновить") }
        Text("Агентские черновики")
        Text("Очередь хранится на этом устройстве и не синхронизируется с Nextcloud.")
        agentError?.let { Text(it) }
        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (agentError == null && agents.isEmpty() && recovering.isEmpty()) Text("Нет черновиков")
        (agents.map { it to false } + recovering.map { it to true }).forEach { (entry, recovery) ->
            HorizontalDivider()
            fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
            val preview = entry.getValue("preview").jsonObject
            Text("${entry.text("createdAt")} · ${entry.text("device")} · ${entry.text("clientRequestId")}")
            Text("ID: ${entry.text("id")}")
            listOf("date" to "Дата", "amount" to "Сумма", "currency" to "Валюта", "operationType" to "Тип", "budgetItem" to "Статья", "counterparty" to "Контрагент", "accountFrom" to "Со счёта", "accountTo" to "На счёт", "comment" to "Комментарий").forEach { (key, label) ->
                Text("$label: ${preview.text(key)}")
            }
            // Journal rows that look like this draft's purchase (dev_plan.md «Контроль дублей»).
            if (!recovery) inboxDuplicatesHint(entry).takeIf { it.isNotEmpty() }?.let {
                Text("${Strings.INBOX_POSSIBLE_DUPLICATES}: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
            if (recovery) Text("Результат подтверждения неизвестен. Проверьте журнал базы перед восстановлением.")
            if (!readOnly) {
                if (recovery) {
                    TextButton(enabled = !busy, onClick = { confirmation = entry.text("id") to "committed" }) { Text("Операция записана") }
                    TextButton(enabled = !busy, onClick = { confirmation = entry.text("id") to "notCommitted" }) { Text("Операция не записана") }
                } else {
                    Button(enabled = !busy, onClick = { confirmation = entry.text("id") to "approve" }) { Text("Подтвердить") }
                    TextButton(enabled = !busy, onClick = { confirmation = entry.text("id") to "approve-checked" }) { Text(Strings.DUPLICATES_CHECK_BUTTON) }
                    TextButton(enabled = !busy, onClick = { confirmation = entry.text("id") to "reject" }) { Text("Отклонить") }
                }
            }
        }
        Text("Ожидающие банковские строки")
        error?.let { Text(it) }
        if (error == null && transactions.isEmpty()) Text("Нет ожидающих строк")
        transactions.forEach { tx ->
            HorizontalDivider()
            Text("${tx.postedAt} · ${tx.amount} ${tx.currency}")
            Text("${tx.bankAccount} · ${tx.description}")
        }
        if (transactions.isNotEmpty() && !readOnly) {
            Button(onClick = onReconcile) { Text("Обработать выписки") }
        }
    }
}
