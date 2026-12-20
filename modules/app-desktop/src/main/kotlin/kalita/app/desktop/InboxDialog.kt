// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QItemSelectionModel
import io.qt.core.QMetaObject
import io.qt.core.QModelIndex
import io.qt.core.QPoint
import io.qt.core.Qt
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QDialog
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QMenu
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QTabWidget
import io.qt.widgets.QTreeView
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.Dataset
import kalita.core.OperationKind
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.DesktopStrings
import kalita.presentation.InboxUiStrings
import kalita.presentation.Strings

internal class InboxDialog(
    parent: QWidget?,
    private val controller: AppController,
    /** Runs after a confirmation changed something — the main window's views follow it. */
    private val onChanged: () -> Unit = {},
) : QDialog(parent) {
    private val expandStyle = PlusMinusTreeStyle()
    internal val treeModel = InboxTreeModel()
    internal val agents =
        QTreeView().apply {
            setModel(treeModel)
            setStyle(expandStyle)
            setSelectionMode(QAbstractItemView.SelectionMode.ExtendedSelection)
            setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
            setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
            setRootIsDecorated(false)
            setAlternatingRowColors(true)
            setUniformRowHeights(true)
            header()?.apply {
                setStretchLastSection(true)
                setSectionsMovable(true)
                setFirstSectionMovable(true)
            }
            setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        }
    internal val recovery = createRecoveryTable()
    internal val tabs = QTabWidget()
    private val agentStatus = QLabel()
    private val recoveryStatus = QLabel()
    internal val reconcileButton = QPushButton(Strings.INBOX_RECONCILE_STATEMENTS)
    internal val approveButton = QPushButton(InboxUiStrings.INBOX_APPROVE)
    internal val checkDuplicatesButton = QPushButton(Strings.DUPLICATES_CHECK_BUTTON)
    internal val rejectButton = QPushButton(Strings.RECEIPT_REJECT)
    internal val cloudFooterHint =
        QLabel(CompanionDesktopStrings.INBOX_CLOUD_FOOTER_HINT).apply {
            setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        }
    internal val companionBanner =
        InboxCompanionBanner(this, controller, onAfterCloudChange = {
            onChanged()
            refresh()
        })

    init {
        setWindowTitle(Strings.INBOX_TITLE)
        resize(INBOX_DIALOG_WIDTH, INBOX_DIALOG_HEIGHT)
        val layout = QVBoxLayout(this)

        val agentPage = QWidget()
        val agentLayout = QVBoxLayout(agentPage)
        agentLayout.addWidget(companionBanner)
        val statusRow = QHBoxLayout()
        statusRow.addWidget(agentStatus, 1)
        reconcileButton.clicked.connect(
            QMetaObject.Slot0 {
                runPendingStatements(this, controller)
                onChanged()
                refresh()
            },
        )
        statusRow.addWidget(reconcileButton)
        agentLayout.addLayout(statusRow)
        agents.doubleClicked.connect(
            QMetaObject.Slot1<QModelIndex> { index -> if (index.isValid) editTreeRow(index) },
        )
        agents.customContextMenuRequested.connect(
            QMetaObject.Slot1<QPoint> { pos -> showTreeContextMenu(pos) },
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
        agentButtons.addStretch(1)
        agentButtons.addWidget(cloudFooterHint)
        agentLayout.addLayout(agentButtons)
        tabs.addTab(agentPage, InboxUiStrings.INBOX_TAB_DRAFTS)

        val recoveryPage = QWidget()
        val recoveryLayout = QVBoxLayout(recoveryPage)
        recoveryLayout.addWidget(recoveryStatus)
        recoveryLayout.addWidget(recovery, 1)
        val recoveryButtons = QHBoxLayout()
        val committed = QPushButton(InboxUiStrings.INBOX_COMMITTED)
        committed.clicked.connect(QMetaObject.Slot0 { resolveAgent(true) })
        recoveryButtons.addWidget(committed)
        val notCommitted = QPushButton(InboxUiStrings.INBOX_NOT_COMMITTED)
        notCommitted.clicked.connect(QMetaObject.Slot0 { resolveAgent(false) })
        recoveryButtons.addWidget(notCommitted)
        recoveryLayout.addLayout(recoveryButtons)
        tabs.addTab(recoveryPage, InboxUiStrings.INBOX_TAB_RECOVERY)
        layout.addWidget(tabs, 1)

        val refreshButton = QPushButton(MaterialIcons.icon("refresh"), Strings.REFRESH)
        refreshButton.clicked.connect(QMetaObject.Slot0 { refresh() })
        layout.addWidget(refreshButton)
        refresh()
    }

    internal fun refresh() {
        companionBanner.refresh()
        cloudFooterHint.setVisible(controller.isNextcloudSession())
        recovery.setRowCount(0)
        reconcileButton.setVisible(false)
        val ready = controller.state.value as? AppState.Ready
        if (ready == null) {
            agents.setRootIsDecorated(false)
            treeModel.setNodes(emptyList(), Dataset.EMPTY)
            return
        }
        runCatching {
            checkNotNull(controller.unifiedInbox()) to agentInboxRows(controller.agentInboxRecovery())
        }.onSuccess { (snap, recoveryRows) ->
            agents.setRootIsDecorated(snap.receiptCount > 0)
            treeModel.setNodes(snap.nodes, ready.dataset)
            for (col in agentHeaders.indices) agents.resizeColumnToContents(col)
            populateRecoveryTable(recovery, recoveryRows)
            reconcileButton.setVisible(snap.hasBankStatements)
            agentStatus.setText(
                InboxUiStrings.inboxStatus(
                    pending = snap.pendingCount,
                    receipts = snap.receiptCount,
                    ops = snap.operationCount,
                    recovery = recoveryRows.size,
                ),
            )
            recoveryStatus.setText(InboxUiStrings.INBOX_RECOVERY_HINT)
        }.onFailure {
            agents.setRootIsDecorated(false)
            treeModel.setNodes(emptyList(), ready.dataset)
            agentStatus.setText(DesktopStrings.inboxLoadFailed(it.message ?: it.toString()))
            recoveryStatus.setText(DesktopStrings.recoveryLoadFailed(it.message ?: it.toString()))
        }
    }

    private fun selectedTreeRows(): List<InboxTreeRow> {
        val indexes =
            agents
                .selectionModel()
                ?.selectedRows()
                .orEmpty()
        return indexes.mapNotNull { treeModel.rowAt(it) }
    }

    private fun selectedAgentIds(): List<String> {
        val seen = LinkedHashSet<String>()
        for (row in selectedTreeRows()) {
            when (row) {
                is InboxTreeRow.Group -> seen.addAll(row.node.entryIds)
                is InboxTreeRow.Child -> seen.addAll(row.group.entryIds)
                is InboxTreeRow.Single -> seen.add(row.node.id)
            }
        }
        return seen.toList()
    }

    internal fun editTreeRow(index: QModelIndex) {
        val row = treeModel.rowAt(index) ?: return
        when (row) {
            is InboxTreeRow.Group ->
                if (openReceiptReviewForTarget(this, controller, row.node.proposal)) {
                    onChanged()
                    refresh()
                }
            is InboxTreeRow.Child ->
                if (openReceiptReviewForTarget(this, controller, row.group.proposal)) {
                    onChanged()
                    refresh()
                }
            is InboxTreeRow.Single -> editSingleRow(row)
        }
    }

    private fun editSingleRow(row: InboxTreeRow.Single) {
        val isNonReceipt = row.node.kind == OperationKind.Income || row.node.kind == OperationKind.Transfer
        if (isNonReceipt) {
            if (openOperationFormForDraft(this, controller, row.node.id, row.node.entry.draft)) {
                onChanged()
                refresh()
                selectNodeById(row.node.id)
            }
        } else {
            val proposal = controller.inboxEntryProposal(row.node.id)
            if (proposal == null) {
                QMessageBox.information(this, Strings.INBOX_TITLE, DesktopStrings.INBOX_NO_LONGER_PENDING)
                refresh()
            } else if (openReceiptReviewForTarget(this, controller, proposal)) {
                onChanged()
                refresh()
            }
        }
    }

    private fun selectNodeById(id: String) {
        val idx = treeModel.indexForNodeId(id)
        val selection = agents.selectionModel()
        if (idx.isValid && selection != null) {
            val flags =
                QItemSelectionModel.SelectionFlag.ClearAndSelect.value() or
                    QItemSelectionModel.SelectionFlag.Rows.value()
            selection.select(idx, QItemSelectionModel.SelectionFlags(flags))
            agents.setCurrentIndex(idx)
        }
    }

    private fun showTreeContextMenu(pos: QPoint) {
        val idx = agents.indexAt(pos)
        val row = if (idx.isValid) treeModel.rowAt(idx) else null
        val menu = QMenu(this)
        if (row is InboxTreeRow.Single) {
            menu.addAction(Strings.INBOX_OPEN_AS_OPERATION)?.triggered?.connect(
                QMetaObject.Slot0 {
                    if (openOperationFormForDraft(this, controller, row.node.id, row.node.entry.draft)) {
                        onChanged()
                        refresh()
                    }
                },
            )
            menu.addAction(Strings.INBOX_OPEN_AS_RECEIPT)?.triggered?.connect(
                QMetaObject.Slot0 {
                    controller.inboxEntryProposal(row.node.id)?.let { proposal ->
                        if (openReceiptReviewForTarget(this, controller, proposal)) {
                            onChanged()
                            refresh()
                        }
                    }
                },
            )
            menu.addSeparator()
        }
        menu.addAction(Strings.INBOX_EXPAND_ALL)?.triggered?.connect(QMetaObject.Slot0 { agents.expandAll() })
        menu.addAction(Strings.INBOX_COLLAPSE_ALL)?.triggered?.connect(QMetaObject.Slot0 { agents.collapseAll() })
        val viewport = agents.viewport() ?: return
        menu.exec(viewport.mapToGlobal(pos))
    }

    private fun decideAgent(
        approve: Boolean,
        checkDuplicates: Boolean = false,
    ) {
        val rows = selectedTreeRows()
        val ids = selectedAgentIds()
        if (ids.isEmpty()) {
            QMessageBox.information(this, Strings.INBOX_TITLE, InboxUiStrings.INBOX_SELECT_PROMPT)
        } else if (!(approve && openIncompleteRowIfNeeded(rows))) {
            val hasBank =
                rows.any {
                    it.group?.hasBankTx == true ||
                        (it as? InboxTreeRow.Single)?.node?.hasBankTx == true
                }
            val changed =
                if (approve) {
                    executeAgentApprove(this, controller, ids, checkDuplicates)
                } else {
                    executeAgentReject(this, controller, ids, hasBank)
                }
            if (changed) {
                onChanged()
                refresh()
            }
        }
    }

    private fun openIncompleteRowIfNeeded(rows: List<InboxTreeRow>): Boolean {
        val incompleteSingle = rows.filterIsInstance<InboxTreeRow.Single>().firstOrNull { !it.node.isComplete }
        if (incompleteSingle == null) return false
        editSingleRow(incompleteSingle)
        return true
    }

    private fun resolveAgent(committed: Boolean) {
        if (resolveSelectedRecoveryEntry(this, controller, recovery, committed)) {
            refresh()
        }
    }

    private companion object {
        const val INBOX_DIALOG_WIDTH = 1100
        const val INBOX_DIALOG_HEIGHT = 600
    }
}
