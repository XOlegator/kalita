// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QAbstractItemModel
import io.qt.core.QModelIndex
import io.qt.core.Qt
import kalita.agent.api.InboxDisplayNode
import kalita.agent.api.InboxEntry
import kalita.agent.api.ReceiptProposal
import kalita.core.Dataset
import kalita.core.OperationDraft
import kalita.i18n.I18n
import java.time.ZoneId
import java.util.Locale

internal sealed interface AutoShowAgentTarget {
    val id: String

    data class Receipt(
        val proposal: ReceiptProposal,
    ) : AutoShowAgentTarget {
        override val id: String get() = proposal.id
    }

    data class Operation(
        override val id: String,
        val draft: OperationDraft,
    ) : AutoShowAgentTarget
}

internal sealed interface InboxTreeRow {
    val group: InboxDisplayNode.ReceiptGroup?

    data class Group(
        val node: InboxDisplayNode.ReceiptGroup,
    ) : InboxTreeRow {
        override val group: InboxDisplayNode.ReceiptGroup get() = node
    }

    data class Child(
        override val group: InboxDisplayNode.ReceiptGroup,
        val index: Int,
        val entry: InboxEntry,
    ) : InboxTreeRow

    data class Single(
        val node: InboxDisplayNode.SingleEntry,
    ) : InboxTreeRow {
        override val group: InboxDisplayNode.ReceiptGroup? get() = null
    }
}

internal data class InboxApprovalDecision(
    val plan: kalita.core.DuplicatePlan,
    val matchedRowsByIndex: Map<Int, List<Long>>,
)

/**
 * Tree model for «Входящие черновики» (`QTreeView` + [PlusMinusTreeStyle]): receipt groups are
 * expandable parent rows with a summary and total, child rows list the receipt lines, and single
 * Income/Transfer drafts share the journal's green/purple row tints.
 */
internal class InboxTreeModel(
    private val fixedLocale: Locale? = null,
    zone: ZoneId = ZoneId.systemDefault(),
) : QAbstractItemModel() {
    private var formatContext = InboxFormatContext(Dataset.EMPTY, fixedLocale ?: I18n.currentLocale, zone)
    private var roots: List<InboxTreeRow> = emptyList()
    private val childrenByGroup = HashMap<InboxTreeRow.Group, List<InboxTreeRow.Child>>()

    fun setNodes(
        nodes: List<InboxDisplayNode>,
        dataset: Dataset,
    ) {
        beginResetModel()
        formatContext = formatContext.copy(dataset = dataset, locale = fixedLocale ?: I18n.currentLocale)
        childrenByGroup.clear()
        roots =
            nodes.map { node ->
                when (node) {
                    is InboxDisplayNode.ReceiptGroup -> {
                        val row = InboxTreeRow.Group(node)
                        childrenByGroup[row] =
                            node.entries.mapIndexed { idx, entry -> InboxTreeRow.Child(node, idx, entry) }
                        row
                    }
                    is InboxDisplayNode.SingleEntry -> InboxTreeRow.Single(node)
                }
            }
        endResetModel()
    }

    fun rowAt(index: QModelIndex): InboxTreeRow? {
        if (!index.isValid) return null
        val id = index.internalId()
        return if (id == 0L) {
            roots.getOrNull(index.row())
        } else {
            val parentRow = roots.getOrNull((id - 1).toInt()) as? InboxTreeRow.Group
            parentRow?.let { childrenByGroup[it]?.getOrNull(index.row()) }
        }
    }

    fun indexForNodeId(id: String): QModelIndex {
        val rootIdx =
            roots.indexOfFirst { row ->
                when (row) {
                    is InboxTreeRow.Group -> row.node.groupId == id
                    is InboxTreeRow.Single -> row.node.id == id
                    is InboxTreeRow.Child -> false
                }
            }
        return if (rootIdx >= 0) index(rootIdx, 0, QModelIndex()) else QModelIndex()
    }

    override fun index(
        row: Int,
        column: Int,
        parent: QModelIndex,
    ): QModelIndex {
        if (column !in agentHeaders.indices || row < 0) return QModelIndex()
        return if (!parent.isValid) {
            if (row < roots.size) createIndex(row, column, 0L) else QModelIndex()
        } else if (parent.internalId() != 0L) {
            QModelIndex()
        } else {
            val parentRow = roots.getOrNull(parent.row()) as? InboxTreeRow.Group
            val childCount = parentRow?.let { childrenByGroup[it]?.size ?: 0 } ?: 0
            if (row < childCount) createIndex(row, column, (parent.row() + 1).toLong()) else QModelIndex()
        }
    }

    override fun parent(child: QModelIndex): QModelIndex {
        val id = if (child.isValid) child.internalId() else 0L
        if (id == 0L) return QModelIndex()
        val rootRow = (id - 1).toInt()
        return if (rootRow in roots.indices) createIndex(rootRow, 0, 0L) else QModelIndex()
    }

    override fun rowCount(parent: QModelIndex): Int =
        when {
            !parent.isValid -> roots.size
            parent.column() > 0 || parent.internalId() != 0L -> 0
            else ->
                (roots.getOrNull(parent.row()) as? InboxTreeRow.Group)
                    ?.let { childrenByGroup[it]?.size ?: 0 }
                    ?: 0
        }

    override fun columnCount(parent: QModelIndex): Int = agentHeaders.size

    override fun headerData(
        section: Int,
        orientation: Qt.Orientation,
        role: Int,
    ): Any? =
        if (role == Qt.ItemDataRole.DisplayRole && orientation == Qt.Orientation.Horizontal) {
            agentHeaders.getOrNull(section)
        } else {
            null
        }

    override fun data(
        index: QModelIndex,
        role: Int,
    ): Any? {
        val row = rowAt(index) ?: return null
        val col = index.column()
        return when (role) {
            Qt.ItemDataRole.DisplayRole -> inboxRowDisplayText(row, col, formatContext)
            Qt.ItemDataRole.BackgroundRole -> inboxRowBackgroundBrush(row)
            Qt.ItemDataRole.ForegroundRole -> inboxRowForegroundBrush(row, col)
            Qt.ItemDataRole.FontRole -> inboxRowFont(row, col)
            Qt.ItemDataRole.TextAlignmentRole -> if (col == INBOX_COL_AMOUNT) ALIGN_RIGHT else null
            else -> null
        }
    }

    private companion object {
        val ALIGN_RIGHT = Qt.AlignmentFlag.AlignRight.value() or Qt.AlignmentFlag.AlignVCenter.value()
    }
}
