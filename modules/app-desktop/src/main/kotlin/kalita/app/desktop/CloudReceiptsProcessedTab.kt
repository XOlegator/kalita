// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.gui.QBrush
import io.qt.gui.QColor
import io.qt.widgets.QCheckBox
import io.qt.widgets.QComboBox
import io.qt.widgets.QFrame
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QTableWidgetItem
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.CompanionCleanupStrings
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.CompanionGuideStrings
import kalita.presentation.CompanionStrings
import kalita.sync.CloudReceiptGroup
import kalita.sync.CloudReceiptRetentionPolicy
import java.io.IOException
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Tab 1 ("Обработанные и очистка") inside [CloudReceiptsDialog]. */
internal class CloudReceiptsProcessedTab(
    private val controller: AppController,
    private val onReload: () -> Unit,
) : QWidget() {
    private val usedValueLabel = QLabel().apply { setStyleSheet("font-weight: bold; font-size: 13px;") }
    private val readyTitleLabel = QLabel(CompanionDesktopStrings.statsReady(30))
    private val readyValueLabel = QLabel().apply { setStyleSheet("font-weight: bold; font-size: 13px;") }
    private val cacheValueLabel = QLabel().apply { setStyleSheet("font-weight: bold; font-size: 13px;") }
    private val table = createProcessedReceiptsTable()
    private val legendLabel = QLabel().apply { setStyleSheet("color: ${dangerTextColor()}; font-size: 11px;") }
    private val policyCombo = QComboBox()
    private val includeFoldersCheck =
        QCheckBox(CompanionDesktopStrings.INCLUDE_FOLDERS_AND_CACHE).apply {
            setChecked(true)
        }
    private val deleteOlderButton = QPushButton()
    private val deleteAllButton = QPushButton()
    private val lastCleanupLabel = QLabel().apply { setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;") }

    private var currentState = CloudReceiptsDesktopState(enabled = false, online = false)
    private var suppressPolicyEvent = false

    init {
        val root = QVBoxLayout(this)
        root.addWidget(
            QLabel(CompanionDesktopStrings.PROCESSED_BANNER).apply {
                setWordWrap(true)
                setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
            },
        )
        root.addLayout(buildStatsRow())
        root.addWidget(table, 1)
        root.addWidget(legendLabel)
        root.addWidget(buildCleanupCard())
    }

    fun bind(state: CloudReceiptsDesktopState) {
        currentState = state
        suppressPolicyEvent = true
        policyCombo.setCurrentIndex(CloudReceiptRetentionPolicy.entries.indexOf(state.policy).coerceAtLeast(0))
        suppressPolicyEvent = false

        val totalBytes = state.processed.sumOf { it.totalBytes }
        usedValueLabel.setText(
            "${CompanionStrings.formatByteSize(totalBytes)} (${CompanionStrings.receiptsCount(state.processed.size)})",
        )
        cacheValueLabel.setText(CompanionStrings.formatByteSize(state.cacheSizeBytes))

        val days = state.policy.days ?: 0
        val candidates = if (days > 0) olderProcessedGroups(state.processed, days) else emptyList()
        val candidateBytes = candidates.sumOf { it.totalBytes }
        readyTitleLabel.setText(CompanionDesktopStrings.statsReady(days))
        readyValueLabel.setText(
            if (days > 0) {
                "${CompanionStrings.formatByteSize(
                    candidateBytes,
                )} (${CompanionStrings.receiptsCount(candidates.size)})"
            } else {
                CompanionDesktopStrings.STATUS_UNKNOWN
            },
        )
        legendLabel.setVisible(candidates.isNotEmpty() && days > 0)
        if (candidates.isNotEmpty() && days > 0) {
            legendLabel.setText(
                CompanionGuideStrings.candidatesLegend(
                    candidates.size,
                    days,
                    CompanionStrings.formatByteSize(candidateBytes),
                ),
            )
        }
        populateProcessedTable(state.processed, days)
        updateCleanupControls(state, candidates, candidateBytes, days)
    }

    private fun buildStatsRow(): QHBoxLayout {
        val row = QHBoxLayout()
        row.addWidget(buildStatCard(QLabel(CompanionDesktopStrings.STATS_USED), usedValueLabel), 1)
        row.addWidget(buildStatCard(readyTitleLabel, readyValueLabel), 1)
        row.addWidget(buildStatCard(QLabel(CompanionDesktopStrings.STATS_CACHE), cacheValueLabel), 1)
        return row
    }

    private fun buildStatCard(
        title: QLabel,
        value: QLabel,
    ): QFrame {
        val card =
            QFrame().apply {
                setFrameShape(QFrame.Shape.StyledPanel)
                setStyleSheet("background: ${duplicatesBoxBackgroundColor()}; border-radius: 6px; padding: 6px;")
            }
        val box = QVBoxLayout(card)
        title.setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        box.addWidget(title)
        box.addWidget(value)
        return card
    }

    private fun buildCleanupCard(): QFrame {
        val card =
            QFrame().apply {
                setFrameShape(QFrame.Shape.StyledPanel)
                setStyleSheet("background: ${duplicatesBoxBackgroundColor()}; border-radius: 6px; padding: 6px;")
            }
        val box = QVBoxLayout(card)
        box.addWidget(QLabel(CompanionDesktopStrings.POLICY_SECTION).apply { setStyleSheet("font-weight: bold;") })
        for (policy in CloudReceiptRetentionPolicy.entries) {
            policyCombo.addItem(CompanionStrings.policyLabel(policy.id), policy.id)
        }
        policyCombo.currentIndexChanged.connect(QMetaObject.Slot1<Int> { index -> onPolicySelected(index) })
        box.addWidget(policyCombo)
        box.addWidget(includeFoldersCheck)

        box.addWidget(QLabel(CompanionDesktopStrings.CLEAN_NOW_SECTION).apply { setStyleSheet("font-weight: bold;") })
        val btns = QHBoxLayout()
        deleteOlderButton.clicked.connect(QMetaObject.Slot0 { cleanOlderNow() })
        deleteAllButton.clicked.connect(QMetaObject.Slot0 { cleanAllNow() })
        btns.addWidget(deleteOlderButton)
        btns.addWidget(deleteAllButton)
        btns.addStretch(1)
        box.addLayout(btns)
        box.addWidget(
            QLabel(CompanionDesktopStrings.SAFE_NOTE).apply {
                setWordWrap(true)
                setStyleSheet("color: ${successTextColor()}; font-size: 11px;")
            },
        )
        box.addWidget(lastCleanupLabel)
        return card
    }

    private fun populateProcessedTable(
        processed: List<CloudReceiptGroup>,
        candidateDays: Int,
    ) {
        table.setRowCount(processed.size)
        val proposalsByCloudId = loadProposalsByCloudId(controller)
        val today = LocalDate.now()
        val candidateColor = QBrush(QColor(dangerTextColor()))
        for ((rowIdx, group) in processed.withIndex()) {
            val ageDays =
                group.parsedDate
                    ?.let {
                        ChronoUnit.DAYS
                            .between(it, today)
                            .toInt()
                            .coerceAtLeast(0)
                    }
            val isCandidate = candidateDays > 0 && ageDays != null && ageDays > candidateDays
            val proposal = proposalsByCloudId[group.id]
            val merchant =
                proposal?.merchant?.takeIf { it.isNotBlank() }
                    ?: group.meta?.note?.takeIf { it.isNotBlank() }
                    ?: group.prefix
            val values =
                listOf(
                    group.dateFolder,
                    merchant,
                    CompanionStrings.framesCount(group.pages.size),
                    CompanionStrings.formatByteSize(group.totalBytes),
                    formatProcessedDbStatus(proposal),
                    ageDays?.let(CompanionStrings::daysCount) ?: CompanionDesktopStrings.STATUS_UNKNOWN,
                )
            for ((col, text) in values.withIndex()) {
                val item = QTableWidgetItem(text)
                if (isCandidate) item.setForeground(candidateColor)
                table.setItem(rowIdx, col, item)
            }
        }
        table.resizeColumnsToContents()
    }

    private fun updateCleanupControls(
        state: CloudReceiptsDesktopState,
        candidates: List<CloudReceiptGroup>,
        candidateBytes: Long,
        days: Int,
    ) {
        val hasOlder = days > 0 && candidates.isNotEmpty()
        deleteOlderButton.setVisible(days > 0)
        deleteOlderButton.setEnabled(hasOlder)
        if (days > 0) {
            deleteOlderButton.setText(
                CompanionCleanupStrings.cleanupOlderButton(
                    days,
                    candidates.size,
                    CompanionStrings.formatByteSize(candidateBytes),
                ),
            )
        }
        val totalBytes = state.processed.sumOf { it.totalBytes }
        deleteAllButton.setEnabled(state.processed.isNotEmpty())
        deleteAllButton.setText(
            CompanionCleanupStrings.cleanupAllButton(state.processed.size, CompanionStrings.formatByteSize(totalBytes)),
        )
        val last = state.lastAutoCleanup
        lastCleanupLabel.setText(
            if (last == null) {
                CompanionDesktopStrings.LAST_CLEANUP_NONE
            } else {
                CompanionGuideStrings.lastCleanup(
                    last.date,
                    last.deletedCount,
                    CompanionStrings.formatByteSize(last.freedBytes),
                )
            },
        )
    }

    private fun onPolicySelected(index: Int) {
        if (suppressPolicyEvent) return
        val policy = CloudReceiptRetentionPolicy.entries.getOrNull(index) ?: return
        try {
            controller.setCloudRetentionPolicy(policy)
            onReload()
        } catch (e: IOException) {
            QMessageBox.warning(this, CompanionDesktopStrings.DIALOG_TITLE, e.message ?: e.toString())
        }
    }

    private fun cleanOlderNow() {
        val days = currentState.policy.days ?: return
        try {
            val result =
                controller.cleanupProcessedCloudReceipts(
                    olderThanDays = days,
                    deleteAll = false,
                    removeEmptyFoldersAndCache = includeFoldersCheck.isChecked(),
                ) ?: return
            val msg =
                CompanionCleanupStrings.cleanupDone(
                    result.deletedGroups,
                    CompanionStrings.formatByteSize(result.freedBytes),
                )
            QMessageBox.information(this, CompanionDesktopStrings.DIALOG_TITLE, msg)
            onReload()
        } catch (e: IOException) {
            QMessageBox.warning(this, CompanionDesktopStrings.DIALOG_TITLE, e.message ?: e.toString())
        }
    }

    private fun cleanAllNow() {
        val totalBytes = currentState.processed.sumOf { it.totalBytes }
        val answer =
            QMessageBox.question(
                this,
                CompanionStrings.CLEANUP_ALL_CONFIRM_TITLE,
                CompanionCleanupStrings.cleanupAllBody(
                    currentState.processed.size,
                    CompanionStrings.formatByteSize(totalBytes),
                ),
            )
        if (answer != QMessageBox.StandardButton.Yes) return
        try {
            val result =
                controller.cleanupProcessedCloudReceipts(
                    olderThanDays = null,
                    deleteAll = true,
                    removeEmptyFoldersAndCache = includeFoldersCheck.isChecked(),
                ) ?: return
            val msg =
                CompanionCleanupStrings.cleanupDone(
                    result.deletedGroups,
                    CompanionStrings.formatByteSize(result.freedBytes),
                )
            QMessageBox.information(this, CompanionDesktopStrings.DIALOG_TITLE, msg)
            onReload()
        } catch (e: IOException) {
            QMessageBox.warning(this, CompanionDesktopStrings.DIALOG_TITLE, e.message ?: e.toString())
        }
    }
}
