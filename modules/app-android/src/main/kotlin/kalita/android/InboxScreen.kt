// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kalita.agent.api.InboxDisplayNode
import kalita.agent.api.InboxEntry
import kalita.agent.api.ReceiptProposal
import kalita.core.Dataset
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateCheckMode
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.OperationKind
import kalita.presentation.AndroidWorkflowStrings
import kalita.presentation.Strings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

private sealed interface InboxEditorTarget {
    val id: String

    data class Receipt(
        val proposal: ReceiptProposal,
    ) : InboxEditorTarget {
        override val id: String get() = proposal.id
    }

    data class Operation(
        override val id: String,
    ) : InboxEditorTarget
}

private sealed interface InboxActionModal {
    data class ConfirmApprove(
        val node: InboxDisplayNode,
    ) : InboxActionModal

    data class ConfirmReject(
        val node: InboxDisplayNode,
    ) : InboxActionModal

    data class ConfirmRecovery(
        val entryId: String,
        val committed: Boolean,
    ) : InboxActionModal
}

private data class InboxDuplicates(
    val session: DuplicateSession,
    val ids: List<String>,
)

private class InboxScreenState {
    var nodes by mutableStateOf<List<InboxDisplayNode>>(emptyList())
    var recovering by mutableStateOf<List<InboxEntry>>(emptyList())
    var hasBankStatements by mutableStateOf(false)
    var expandedIds by mutableStateOf<Set<String>>(emptySet())
    var showingRecovery by mutableStateOf(false)
    var activeEditor by mutableStateOf<InboxEditorTarget?>(null)
    var agentError by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    var modal by mutableStateOf<InboxActionModal?>(null)
    var duplicates by mutableStateOf<InboxDuplicates?>(null)
    var busy by mutableStateOf(false)
}

private data class InboxListParams(
    val controller: AndroidAppController,
    val state: InboxScreenState,
    val dataset: Dataset,
    val readOnly: Boolean,
    val scope: CoroutineScope,
    val runAction: (suspend () -> JsonObject) -> Unit,
    val onBack: () -> Unit,
    val onRefresh: () -> Unit,
    val onReconcile: () -> Unit,
)

/**
 * «Входящие черновики» screen: unified pending drafts (receipt groups, standalone expenses,
 * income/transfer drafts, and bank imports) + recovery entries when present + tablet split pane.
 */
@Composable
internal fun InboxScreen(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    onBack: () -> Unit,
    onReconcile: () -> Unit,
    onInboxChanged: () -> Unit,
) {
    val ui = remember { InboxScreenState() }
    val scope = rememberCoroutineScope()
    val dispatchers = remember { AppDispatchers() }
    val wide = isWideScreen()
    val refresh: () -> Unit = {
        refreshUnifiedInbox(controller, ui)
        onInboxChanged()
    }
    val runAction: (suspend () -> JsonObject) -> Unit = { block ->
        runInboxProcess(scope, dispatchers, ui, refresh, block)
    }

    LaunchedEffect(controller) { refresh() }
    BackHandler(enabled = !wide && ui.activeEditor != null) { ui.activeEditor = null }

    InboxDialogs(controller, state.dataset, ui, runAction)
    val listParams =
        InboxListParams(controller, ui, state.dataset, state.readOnly, scope, runAction, onBack, refresh, onReconcile)
    when {
        wide ->
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) { InboxListPane(listParams) }
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight()) { InboxEditorPane(controller, state, ui, refresh) }
            }
        ui.activeEditor != null -> InboxEditorPane(controller, state, ui, refresh)
        else -> InboxListPane(listParams)
    }
}

@Composable
private fun InboxListPane(params: InboxListParams) {
    val ui = params.state
    val cardCtx = buildInboxCardContext(params)
    Column(modifier = Modifier.fillMaxSize()) {
        InboxTopBar(ui.hasBankStatements && !params.readOnly, params.onBack, params.onRefresh, params.onReconcile)
        HorizontalDivider()
        if (ui.recovering.isNotEmpty()) {
            InboxTabRow(ui.showingRecovery, ui.nodes.size, ui.recovering.size) { ui.showingRecovery = it }
        }
        ui.agentError?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        ui.notice?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        InboxListBody(params, cardCtx)
    }
}

private fun buildInboxCardContext(params: InboxListParams): InboxCardContext {
    val ui = params.state
    return InboxCardContext(
        dataset = params.dataset,
        readOnly = params.readOnly,
        busy = ui.busy,
        selectedId = ui.activeEditor?.id,
        actions =
            InboxCardActions(
                onOpenNode = { node -> openInboxNode(params.controller, node, ui, forceOperation = false) },
                onEditAsOperation = { node -> openInboxNode(params.controller, node, ui, forceOperation = true) },
                onApprove = { node -> ui.modal = InboxActionModal.ConfirmApprove(node) },
                onCheckDuplicates = { node ->
                    ui.busy = true
                    ui.notice = null
                    params.scope.launch {
                        approveInboxNode(params.controller, ui, node, checkDuplicates = true) { ids, plan, matched ->
                            params.runAction { params.controller.processAgentInbox(ids, "approve", plan, matched) }
                        }
                    }
                },
                onReject = { node -> ui.modal = InboxActionModal.ConfirmReject(node) },
            ),
    )
}

@Composable
private fun InboxListBody(
    params: InboxListParams,
    cardCtx: InboxCardContext,
) {
    val ui = params.state
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (ui.showingRecovery && ui.recovering.isNotEmpty()) {
            items(ui.recovering, key = { it.id }) { entry ->
                InboxRecoveryCard(entry, params.dataset, params.readOnly, ui.busy) { id, committed ->
                    ui.modal = InboxActionModal.ConfirmRecovery(id, committed)
                }
            }
        } else if (ui.nodes.isEmpty() && ui.agentError == null) {
            item { Text(kalita.presentation.InboxUiStrings.INBOX_EMPTY) }
        } else {
            items(ui.nodes, key = { it.id }) { node ->
                when (node) {
                    is InboxDisplayNode.ReceiptGroup ->
                        InboxReceiptGroupCard(
                            node = node,
                            expanded = node.groupId in ui.expandedIds,
                            onToggleExpand = {
                                ui.expandedIds =
                                    if (node.groupId in ui.expandedIds) {
                                        ui.expandedIds - node.groupId
                                    } else {
                                        ui.expandedIds + node.groupId
                                    }
                            },
                            ctx = cardCtx,
                        )
                    is InboxDisplayNode.SingleEntry -> InboxSingleEntryCard(node, cardCtx)
                }
            }
        }
    }
}

@Composable
private fun InboxEditorPane(
    controller: AndroidAppController,
    state: AndroidAppState.Ready,
    ui: InboxScreenState,
    onRefresh: () -> Unit,
) {
    when (val target = ui.activeEditor) {
        is InboxEditorTarget.Receipt ->
            UnifiedReceiptReviewPane(
                controller = controller,
                state = state,
                receipt = target.proposal,
                onFinished = {
                    ui.activeEditor = null
                    onRefresh()
                },
                onLater = {
                    ui.activeEditor = null
                    onRefresh()
                },
            )
        is InboxEditorTarget.Operation ->
            InboxOperationFormPane(controller, state, target.id) {
                ui.activeEditor = null
                onRefresh()
            }
        null ->
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    kalita.presentation.InboxUiStrings.INBOX_SELECT_PROMPT,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
    }
}

@Composable
private fun InboxDialogs(
    controller: AndroidAppController,
    dataset: Dataset,
    ui: InboxScreenState,
    runAction: (suspend () -> JsonObject) -> Unit,
) {
    val scope = rememberCoroutineScope()
    ui.modal?.let { modal ->
        var ignoreBankTx by remember(modal) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { ui.modal = null },
            title = { Text(AndroidWorkflowStrings.INBOX_VERIFY_OP_TITLE) },
            text = { InboxModalBody(modal, ignoreBankTx) { ignoreBankTx = it } },
            confirmButton = {
                TextButton(onClick = {
                    ui.modal = null
                    when (modal) {
                        is InboxActionModal.ConfirmApprove -> {
                            ui.busy = true
                            scope.launch {
                                approveInboxNode(controller, ui, modal.node, false) { ids, plan, matched ->
                                    runAction { controller.processAgentInbox(ids, "approve", plan, matched) }
                                }
                            }
                        }
                        is InboxActionModal.ConfirmReject ->
                            runAction {
                                controller.processAgentInbox(
                                    modal.node.entryIds,
                                    "reject",
                                    ignoreBankTransactions = ignoreBankTx,
                                )
                            }
                        is InboxActionModal.ConfirmRecovery -> {
                            val action = if (modal.committed) "committed" else "notCommitted"
                            runAction { controller.processAgentInbox(modal.entryId, action) }
                        }
                    }
                }) { Text(kalita.presentation.InboxUiStrings.INBOX_APPROVE) }
            },
            dismissButton = { TextButton(onClick = { ui.modal = null }) { Text(Strings.CANCEL) } },
        )
    }
    ui.duplicates?.let { pending ->
        DuplicateResolveDialog(pending.session, dataset, onFinished = { result ->
            ui.duplicates = null
            if (result == DuplicateSessionResult.APPLIED) {
                val matched =
                    buildMap {
                        for (i in pending.ids.indices) {
                            val merge = pending.session.outcome(i) as? DuplicateSession.Outcome.Merge
                            if (merge != null) put(i, merge.rows.toList())
                        }
                    }
                runAction { controller.processAgentInbox(pending.ids, "approve", pending.session.plan(), matched) }
            }
        })
    }
}

@Composable
private fun InboxModalBody(
    modal: InboxActionModal,
    ignoreBankTx: Boolean,
    onIgnoreChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            when (modal) {
                is InboxActionModal.ConfirmRecovery -> AndroidWorkflowStrings.INBOX_RECOVERY_CONFIRM
                is InboxActionModal.ConfirmApprove ->
                    if (modal.node.entryIds.size > 1) {
                        AndroidWorkflowStrings.inboxApproveReceipt(modal.node.entryIds.size)
                    } else {
                        AndroidWorkflowStrings.INBOX_APPROVE_SELECTED
                    }
                is InboxActionModal.ConfirmReject -> AndroidWorkflowStrings.INBOX_REJECT_SELECTED
            },
        )
        if (modal is InboxActionModal.ConfirmReject && modal.node.hasBankTx) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = ignoreBankTx, onCheckedChange = onIgnoreChange)
                Text(
                    kalita.presentation.InboxUiStrings.RECEIPT_IGNORE_BANK_PROMPT,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun refreshUnifiedInbox(
    controller: AndroidAppController,
    ui: InboxScreenState,
) {
    runCatching { controller.unifiedInbox() }
        .onSuccess { snap ->
            if (snap == null) {
                ui.nodes = emptyList()
                ui.recovering = emptyList()
                ui.hasBankStatements = false
            } else {
                ui.nodes = snap.nodes
                ui.recovering = snap.applyingEntries
                ui.hasBankStatements = snap.hasBankStatements
                if (ui.recovering.isEmpty() && ui.showingRecovery) {
                    ui.showingRecovery = false
                }
            }
            ui.agentError = null
        }.onFailure { err ->
            ui.nodes = emptyList()
            ui.recovering = emptyList()
            ui.agentError = err.message ?: err.toString()
        }
}

private fun openInboxNode(
    controller: AndroidAppController,
    node: InboxDisplayNode,
    ui: InboxScreenState,
    forceOperation: Boolean,
) {
    when (node) {
        is InboxDisplayNode.ReceiptGroup -> ui.activeEditor = InboxEditorTarget.Receipt(node.proposal)
        is InboxDisplayNode.SingleEntry -> {
            val useOperationForm =
                forceOperation || node.kind == OperationKind.Income || node.kind == OperationKind.Transfer
            val proposal = if (useOperationForm) null else controller.inboxEntryProposal(node.id)
            if (proposal != null) {
                ui.activeEditor = InboxEditorTarget.Receipt(proposal)
            } else {
                controller.operationForm.editOperation(node.entry.draft)
                ui.activeEditor = InboxEditorTarget.Operation(node.id)
            }
        }
    }
}

private suspend fun approveInboxNode(
    controller: AndroidAppController,
    ui: InboxScreenState,
    node: InboxDisplayNode,
    checkDuplicates: Boolean,
    commit: (List<String>, DuplicatePlan, Map<Int, List<Long>>) -> Unit,
) {
    val incomplete =
        when (node) {
            is InboxDisplayNode.ReceiptGroup ->
                node.proposal.accountFromId == null ||
                    node.entries.any { it.draft.budgetItemId == null || it.draft.amount == null }
            is InboxDisplayNode.SingleEntry -> !node.isComplete
        }
    if (incomplete) {
        ui.busy = false
        ui.notice = AndroidWorkflowStrings.INBOX_FILL_REQUIRED
        openInboxNode(controller, node, ui, forceOperation = false)
        return
    }
    val ids = node.entryIds
    val dispatchers = AppDispatchers()
    val (drafts, report) =
        withContext(dispatchers.default) {
            val check = checkDuplicates || controller.duplicateOptions().mode == DuplicateCheckMode.ON_SAVE
            controller.agentInboxDrafts(ids) to if (check) controller.agentInboxDuplicateReport(ids) else null
        }
    when {
        drafts != null && report != null && !report.clean -> {
            ui.busy = false
            ui.duplicates =
                InboxDuplicates(
                    DuplicateSession(
                        drafts.map { DuplicateCandidate(Strings.INBOX_DRAFT, it) },
                        report,
                        DuplicateSource.INBOX,
                    ),
                    ids,
                )
        }
        checkDuplicates -> {
            commit(ids, DuplicatePlan(inserts = ids.indices.toSet()), emptyMap())
            ui.notice = Strings.DUPLICATES_NONE
        }
        else -> commit(ids, DuplicatePlan(inserts = ids.indices.toSet()), emptyMap())
    }
}

private fun runInboxProcess(
    scope: CoroutineScope,
    dispatchers: AppDispatchers,
    ui: InboxScreenState,
    onRefresh: () -> Unit,
    block: suspend () -> JsonObject,
) {
    ui.busy = true
    ui.notice = null
    scope.launch {
        val result = runCatching { withContext(dispatchers.io) { block() } }
        onRefresh()
        ui.agentError =
            result.fold(
                onSuccess = { obj -> if (obj["ok"]?.jsonPrimitive?.booleanOrNull != true) obj.toString() else null },
                onFailure = { err -> err.message ?: err.toString() },
            )
        ui.busy = false
    }
}
