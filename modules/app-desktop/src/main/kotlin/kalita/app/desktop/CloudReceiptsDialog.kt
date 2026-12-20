// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.gui.QGuiApplication
import io.qt.widgets.QDialog
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QTabWidget
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.CompanionFormatStrings
import kalita.presentation.CompanionGuideStrings
import kalita.presentation.CompanionStrings
import kalita.presentation.Strings

private const val CLOUD_DIALOG_WIDTH = 940
private const val CLOUD_DIALOG_HEIGHT = 620

internal class CloudReceiptsDialog(
    parent: QWidget?,
    private val controller: AppController,
    initialTab: Int = 0,
    private val onChanged: () -> Unit = {},
) : QDialog(parent) {
    internal val tabs = QTabWidget()
    private val pendingTab =
        CloudReceiptsPendingTab(
            controller = controller,
            onReload = ::reloadAndNotify,
            onOpenProcessedTab = { tabs.setCurrentIndex(TAB_PROCESSED) },
        )
    private val processedTab =
        CloudReceiptsProcessedTab(
            controller = controller,
            onReload = ::reloadAndNotify,
        )
    private val guideTab = CloudReceiptsGuideTab()
    private val statusLabel = QLabel().apply { setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;") }

    init {
        setWindowTitle(CompanionDesktopStrings.DIALOG_TITLE)
        resize(CLOUD_DIALOG_WIDTH, CLOUD_DIALOG_HEIGHT)
        val root = QVBoxLayout(this)
        tabs.addTab(pendingTab, CompanionFormatStrings.tabPending(0))
        tabs.addTab(processedTab, CompanionDesktopStrings.tabProcessed(0, CompanionStrings.formatByteSize(0)))
        tabs.addTab(guideTab, CompanionDesktopStrings.TAB_GUIDE)
        tabs.setCurrentIndex(initialTab.coerceIn(0, TAB_GUIDE))
        root.addWidget(tabs, 1)

        val bottom = QHBoxLayout()
        val refreshButton = QPushButton(MaterialIcons.icon("refresh"), Strings.REFRESH)
        refreshButton.clicked.connect(QMetaObject.Slot0 { reload() })
        val closeButton = QPushButton(Strings.CLOSE)
        closeButton.clicked.connect(QMetaObject.Slot0 { accept() })
        bottom.addWidget(refreshButton)
        bottom.addWidget(statusLabel, 1)
        bottom.addWidget(closeButton)
        root.addLayout(bottom)
        reload()
    }

    internal fun reload() {
        val state = controller.loadCloudReceiptsState()
        tabs.setTabText(TAB_PENDING, CompanionFormatStrings.tabPending(state.pending.size))
        tabs.setTabText(
            TAB_PROCESSED,
            CompanionDesktopStrings.tabProcessed(
                state.processed.size,
                CompanionStrings.formatByteSize(state.processed.sumOf { it.totalBytes }),
            ),
        )
        pendingTab.bind(state)
        processedTab.bind(state)
        guideTab.bind(state)
        statusLabel.setText(
            when {
                !state.enabled -> ""
                state.online -> CompanionStrings.STATUS_ONLINE
                else -> "${CompanionStrings.STATUS_OFFLINE}: ${state.error.orEmpty()}"
            },
        )
    }

    private fun reloadAndNotify() {
        reload()
        onChanged()
    }

    companion object {
        const val TAB_PENDING = 0
        const val TAB_PROCESSED = 1
        const val TAB_GUIDE = 2
    }
}

internal fun copyCloudAgentPromptToClipboard(
    parent: QWidget,
    datesHint: String?,
) {
    val prompt = CompanionGuideStrings.agentPrompt(datesHint)
    QGuiApplication.clipboard()?.setText(prompt)
    QMessageBox.information(parent, CompanionDesktopStrings.DIALOG_TITLE, CompanionDesktopStrings.PROMPT_COPIED)
}
