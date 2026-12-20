// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QHeaderView
import io.qt.widgets.QTableWidget
import kalita.agent.api.RECEIPT_STATUS_REJECTED
import kalita.agent.api.RECEIPT_STATUS_SAVED
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptProposalStore
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.CompanionGuideStrings
import kalita.sync.CloudReceiptGroup
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private const val COL_RECEIPT = 1
private const val PROCESSED_COL_COUNT = 6

internal fun createProcessedReceiptsTable(): QTableWidget =
    QTableWidget(0, PROCESSED_COL_COUNT).apply {
        setHorizontalHeaderLabels(
            listOf(
                CompanionDesktopStrings.COL_DATE,
                CompanionDesktopStrings.COL_RECEIPT,
                CompanionDesktopStrings.COL_FRAMES,
                CompanionDesktopStrings.COL_SIZE,
                CompanionDesktopStrings.COL_DB_STATUS,
                CompanionDesktopStrings.COL_AGE,
            ),
        )
        setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
        verticalHeader()?.setVisible(false)
        horizontalHeader()?.setSectionResizeMode(COL_RECEIPT, QHeaderView.ResizeMode.Stretch)
    }

internal fun loadProposalsByCloudId(controller: AppController): Map<String, ReceiptProposal> {
    val dir = controller.currentDataDirectory ?: return emptyMap()
    val service = controller.cloudReceiptService()
    val map = LinkedHashMap<String, ReceiptProposal>()
    for (proposal in ReceiptProposalStore(dir).all()) {
        val key =
            proposal.cloudReceiptId
                ?: proposal.imagePath?.let { path -> service?.groupIdFromCachePath(path) }
        if (key != null) map[key] = proposal
    }
    return map
}

internal fun formatProcessedDbStatus(proposal: ReceiptProposal?): String =
    when (proposal?.status) {
        RECEIPT_STATUS_SAVED -> CompanionGuideStrings.statusSaved(proposal.resolution?.changeSetId)
        RECEIPT_STATUS_REJECTED -> CompanionDesktopStrings.STATUS_REJECTED
        else -> CompanionDesktopStrings.STATUS_UNKNOWN
    }

internal fun olderProcessedGroups(
    groups: List<CloudReceiptGroup>,
    days: Int,
    today: LocalDate = LocalDate.now(),
): List<CloudReceiptGroup> =
    groups.filter { group ->
        val parsed = group.parsedDate
        parsed != null && ChronoUnit.DAYS.between(parsed, today) > days
    }

internal fun countOlderProcessedGroups(
    groups: List<CloudReceiptGroup>,
    days: Int,
    today: LocalDate = LocalDate.now(),
): Int = olderProcessedGroups(groups, days, today).size
