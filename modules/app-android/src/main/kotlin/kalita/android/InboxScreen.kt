// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kalita.plugin.api.BankTransaction
import kalita.presentation.Strings
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The duplicate control's questions about a draft the person is confirming; its answers become
 * the plan the confirmation writes.
 */
private class InboxDuplicates(
    val session: DuplicateSession,
    val inboxId: String,
)

@Composable
internal fun InboxScreen(
    controller: AndroidAppController,
    dataset: Dataset,
    readOnly: Boolean,
    onBack: () -> Unit,
    onReconcile: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val dispatchers = remember { AppDispatchers() }
    val state = remember { InboxScreenState() }
    val doRefresh = { refreshInbox(controller, state) }
    val doProcess: (String, String, DuplicatePlan) -> Unit = { id, action, plan ->
        state.notice = null
        scope.launch {
            state.busy = true
            val result = runCatching { withContext(dispatchers.io) { controller.processAgentInbox(id, action, plan) } }
            doRefresh()
            state.agentError = inboxProcessError(result)
            state.busy = false
        }
    }
    val doApprove: (String, Boolean) -> Unit = { id, checkDuplicates ->
        state.notice = null
        state.busy = true
        val ctx = InboxApproveContext(controller, dispatchers, state)
        scope.launch { approveInboxEntry(ctx, id, checkDuplicates, doProcess) }
    }

    LaunchedEffect(controller) { doRefresh() }
    state.confirmation?.let { (id, action) ->
        InboxConfirmActionDialog(
            action = action,
            onDismiss = { state.confirmation = null },
            onConfirm = {
                state.confirmation = null
                if (action == "approve-checked") {
                    doApprove(id, true)
                } else {
                    doProcess(id, action, DuplicatePlan(inserts = setOf(0)))
                }
            },
        )
    }
    state.duplicates?.let { pending ->
        DuplicateResolveDialog(pending.session, dataset, onFinished = { result ->
            state.duplicates = null
            if (result == DuplicateSessionResult.APPLIED) {
                doProcess(pending.inboxId, "approve", pending.session.plan())
            }
        })
    }
    InboxBody(
        state = state,
        readOnly = readOnly,
        actions =
            InboxBodyActions(
                onBack = onBack,
                onRefresh = doRefresh,
                onAction = { entryId, action -> state.confirmation = entryId to action },
                onReconcile = onReconcile,
            ),
    )
}

private data class InboxApproveContext(
    val controller: AndroidAppController,
    val dispatchers: AppDispatchers,
    val state: InboxScreenState,
)

private data class InboxBodyActions(
    val onBack: () -> Unit,
    val onRefresh: () -> Unit,
    val onAction: (String, String) -> Unit,
    val onReconcile: () -> Unit,
)

private class InboxScreenState {
    var transactions by mutableStateOf<List<BankTransaction>>(emptyList())
    var error by mutableStateOf<String?>(null)
    var agents by mutableStateOf<List<JsonObject>>(emptyList())
    var recovering by mutableStateOf<List<JsonObject>>(emptyList())
    var agentError by mutableStateOf<String?>(null)

    /** A line for the person that is not an error — «похожих операций не найдено». */
    var notice by mutableStateOf<String?>(null)
    var confirmation by mutableStateOf<Pair<String, String>?>(null)
    var busy by mutableStateOf(false)
    var duplicates by mutableStateOf<InboxDuplicates?>(null)
}

private fun refreshInbox(
    controller: AndroidAppController,
    state: InboxScreenState,
) {
    runCatching { controller.pendingStatements() }
        .onSuccess {
            state.transactions = it
            state.error = null
        }.onFailure {
            state.transactions = emptyList()
            state.error = it.message ?: it.toString()
        }
    runCatching { controller.agentInbox() }
        .onSuccess { (pending, applying) ->
            state.agents = pending.getValue("entries").jsonArray.map { it.jsonObject }
            state.recovering = applying.getValue("entries").jsonArray.map { it.jsonObject }
            state.agentError = null
        }.onFailure {
            state.agents = emptyList()
            state.recovering = emptyList()
            state.agentError = it.message ?: it.toString()
        }
}

private fun inboxProcessError(result: Result<JsonObject>): String? =
    result.fold(
        onSuccess = { obj -> if (obj["ok"]?.jsonPrimitive?.booleanOrNull != true) obj.toString() else null },
        onFailure = { err -> err.message ?: err.toString() },
    )

private suspend fun approveInboxEntry(
    ctx: InboxApproveContext,
    id: String,
    checkDuplicates: Boolean,
    process: (String, String, DuplicatePlan) -> Unit,
) {
    val (controller, dispatchers, state) = ctx
    val (draft, report) =
        withContext(dispatchers.default) {
            val check = checkDuplicates || controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE
            controller.agentInboxDraft(id) to if (check) controller.agentInboxDuplicateReport(id) else null
        }
    when {
        draft != null && report != null && !report.clean -> {
            state.busy = false
            state.duplicates =
                InboxDuplicates(
                    DuplicateSession(
                        listOf(DuplicateCandidate(Strings.INBOX_DRAFT, draft)),
                        report,
                        DuplicateSource.INBOX,
                    ),
                    id,
                )
        }
        checkDuplicates -> {
            process(id, "approve", DuplicatePlan(inserts = setOf(0)))
            state.notice = Strings.DUPLICATES_NONE
        }
        else -> process(id, "approve", DuplicatePlan(inserts = setOf(0)))
    }
}

@Composable
private fun InboxConfirmActionDialog(
    action: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Проверка операции") },
        text = {
            Text(
                when (action) {
                    "committed", "notCommitted" ->
                        "Проверьте журнал базы перед восстановлением. " +
                            "Неверный выбор может привести к повторной операции. Вы уверены?"
                    "approve-checked" -> "Сверить черновик с журналом и подтвердить его?"
                    else -> "Выполнить выбранное действие с черновиком?"
                },
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Подтвердить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun InboxBody(
    state: InboxScreenState,
    readOnly: Boolean,
    actions: InboxBodyActions,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Входящие")
        TextButton(onClick = actions.onBack) { Text("Назад") }
        TextButton(onClick = actions.onRefresh) { Text("Обновить") }
        Text("Агентские черновики")
        Text("Очередь хранится на этом устройстве и не синхронизируется с Nextcloud.")
        state.agentError?.let { Text(it) }
        state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (state.agentError == null && state.agents.isEmpty() && state.recovering.isEmpty()) Text("Нет черновиков")
        (state.agents.map { it to false } + state.recovering.map { it to true }).forEach { (entry, recovery) ->
            InboxDraftCard(entry, recovery, readOnly, state.busy, actions.onAction)
        }
        Text("Ожидающие банковские строки")
        state.error?.let { Text(it) }
        if (state.error == null && state.transactions.isEmpty()) Text("Нет ожидающих строк")
        state.transactions.forEach { tx ->
            HorizontalDivider()
            Text("${tx.postedAt} · ${tx.amount} ${tx.currency}")
            Text("${tx.bankAccount} · ${tx.description}")
        }
        if (state.transactions.isNotEmpty() && !readOnly) {
            Button(onClick = actions.onReconcile) { Text("Обработать выписки") }
        }
    }
}

@Composable
private fun InboxDraftCard(
    entry: JsonObject,
    recovery: Boolean,
    readOnly: Boolean,
    busy: Boolean,
    onAction: (String, String) -> Unit,
) {
    fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
    HorizontalDivider()
    val preview = entry.getValue("preview").jsonObject
    Text("${entry.text("createdAt")} · ${entry.text("device")} · ${entry.text("clientRequestId")}")
    Text("ID: ${entry.text("id")}")
    listOf(
        "date" to "Дата",
        "amount" to "Сумма",
        "currency" to "Валюта",
        "operationType" to "Тип",
        "budgetItem" to "Статья",
        "counterparty" to "Контрагент",
        "accountFrom" to "Со счёта",
        "accountTo" to "На счёт",
        "comment" to "Комментарий",
    ).forEach { (key, label) -> Text("$label: ${preview.text(key)}") }
    if (!recovery) {
        inboxDuplicatesHint(entry).takeIf { it.isNotEmpty() }?.let {
            Text(
                "${Strings.INBOX_POSSIBLE_DUPLICATES}: $it",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
    } else {
        Text("Результат подтверждения неизвестен. Проверьте журнал базы перед восстановлением.")
    }
    if (!readOnly) {
        InboxDraftActions(entry.text("id"), recovery, busy, onAction)
    }
}

@Composable
private fun InboxDraftActions(
    entryId: String,
    recovery: Boolean,
    busy: Boolean,
    onAction: (String, String) -> Unit,
) {
    if (recovery) {
        TextButton(enabled = !busy, onClick = { onAction(entryId, "committed") }) { Text("Операция записана") }
        TextButton(enabled = !busy, onClick = { onAction(entryId, "notCommitted") }) { Text("Операция не записана") }
    } else {
        Button(enabled = !busy, onClick = { onAction(entryId, "approve") }) { Text("Подтвердить") }
        TextButton(enabled = !busy, onClick = { onAction(entryId, "approve-checked") }) {
            Text(Strings.DUPLICATES_CHECK_BUTTON)
        }
        TextButton(enabled = !busy, onClick = { onAction(entryId, "reject") }) { Text("Отклонить") }
    }
}
