// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.widgets.QFrame
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QPushButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.CompanionStrings

/** Companion-mode Nextcloud receipt banner displayed at the top of [InboxDialog] for Nextcloud databases. */
internal class InboxCompanionBanner(
    private val parentDialog: QWidget,
    private val controller: AppController,
    private val onAfterCloudChange: () -> Unit,
) : QFrame() {
    private val titleLabel = QLabel().apply { setStyleSheet("font-weight: bold;") }
    private val subLabel = QLabel().apply { setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;") }
    private val openCloudButton = QPushButton(MaterialIcons.icon("cloud"), CompanionStrings.CLOUD_RECEIPTS_TITLE)
    private val promptButton =
        QPushButton(MaterialIcons.icon("content_copy"), CompanionDesktopStrings.COPY_PROMPT_SHORT)
    private val refreshButton = QPushButton(MaterialIcons.icon("refresh"), "")

    init {
        setFrameShape(QFrame.Shape.StyledPanel)
        setStyleSheet(
            "background: ${duplicatesBoxBackgroundColor()}; " +
                "border: 1px solid ${duplicatesBoxBorderColor()}; border-radius: 6px; padding: 6px;",
        )
        val row = QHBoxLayout(this)
        val texts = QVBoxLayout()
        texts.addWidget(titleLabel)
        texts.addWidget(subLabel)
        row.addLayout(texts, 1)

        openCloudButton.applyAccentButtonStyle(defaultButton = false)
        openCloudButton.clicked.connect(
            QMetaObject.Slot0 {
                CloudReceiptsDialog(parentDialog, controller, onChanged = onAfterCloudChange).exec()
                refresh(fetchIfMissing = false)
                onAfterCloudChange()
            },
        )
        promptButton.clicked.connect(
            QMetaObject.Slot0 {
                val dates =
                    controller
                        .cloudReceiptsSummary()
                        ?.pendingDates
                        ?.joinToString(", ")
                        ?.ifBlank { null }
                copyCloudAgentPromptToClipboard(parentDialog, dates)
            },
        )
        refreshButton.clicked.connect(
            QMetaObject.Slot0 {
                controller.loadCloudReceiptsState()
                refresh(fetchIfMissing = false)
            },
        )
        row.addWidget(openCloudButton)
        row.addWidget(promptButton)
        row.addWidget(refreshButton)
    }

    fun refresh(fetchIfMissing: Boolean = true) {
        val visible = controller.isNextcloudSession()
        setVisible(visible)
        if (!visible) return
        val summary = controller.cloudReceiptsSummary()
        if (summary == null && fetchIfMissing) {
            controller.refreshCloudSummaryAsync(runAutoCleanup = false)
        }
        renderSummary(summary)
    }

    private fun renderSummary(summary: CloudReceiptsDesktopSummary?) {
        if (summary == null) {
            titleLabel.setText(CompanionDesktopStrings.BANNER_EMPTY)
            subLabel.setText(CompanionDesktopStrings.AGENT_TIP_BODY)
            openCloudButton.setText(CompanionStrings.CLOUD_RECEIPTS_TITLE)
            return
        }
        if (summary.pendingCount > 0) {
            val dates = summary.pendingDates.joinToString(", ").ifBlank { "-" }
            titleLabel.setText(CompanionDesktopStrings.bannerTitle(summary.pendingCount, dates))
            openCloudButton.setText(CompanionDesktopStrings.cloudOpenBtn(summary.pendingCount))
        } else {
            titleLabel.setText(CompanionDesktopStrings.BANNER_EMPTY)
            openCloudButton.setText(CompanionStrings.CLOUD_RECEIPTS_TITLE)
        }
        subLabel.setText(
            CompanionDesktopStrings.bannerSub(
                count = summary.processedCount,
                size = CompanionStrings.formatByteSize(summary.processedBytes),
                policy = CompanionStrings.policyShortLabel(summary.policy.id),
            ),
        )
    }
}
