// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.Qt
import io.qt.gui.QPixmap
import io.qt.widgets.QFrame
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QPushButton
import io.qt.widgets.QSplitter
import io.qt.widgets.QTreeWidget
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.CompanionStrings
import kalita.presentation.Strings
import kalita.sync.CloudReceiptGroup
import java.io.File

private const val PREVIEW_MAX_WIDTH = 420
private const val PREVIEW_MAX_HEIGHT = 240
private const val SPLIT_LEFT_WIDTH = 270
private const val SPLIT_RIGHT_WIDTH = 620

/** Tab 0 ("Ожидают разбора") inside [CloudReceiptsDialog]. */
internal class CloudReceiptsPendingTab(
    private val controller: AppController,
    private val onReload: () -> Unit,
    private val onOpenProcessedTab: () -> Unit,
) : QWidget() {
    private val tree =
        QTreeWidget().apply {
            setHeaderHidden(true)
            setRootIsDecorated(true)
            itemSelectionChanged.connect(QMetaObject.Slot0 { onSelectionChanged() })
        }
    private val selectedTitle = QLabel().apply { setStyleSheet("font-weight: bold; font-size: 13px;") }
    private val selectedSub = QLabel().apply { setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;") }
    private val waitingBadge =
        QLabel(CompanionDesktopStrings.BADGE_WAITING_AGENT).apply {
            setStyleSheet(
                "color: ${accentTextColor()}; border: 1px solid ${accentBorderColor()}; " +
                    "border-radius: 4px; padding: 2px 6px; font-size: 11px;",
            )
        }
    private val previewLabel =
        QLabel().apply {
            setAlignment(Qt.AlignmentFlag.AlignCenter)
            setMinimumHeight(PREVIEW_MAX_HEIGHT)
            setStyleSheet(
                "background: ${duplicatesBoxBackgroundColor()}; " +
                    "border: 1px solid ${duplicatesBoxBorderColor()}; border-radius: 6px;",
            )
        }
    private val pageButtonsLayout = QHBoxLayout()
    private val metaLabel =
        QLabel().apply {
            setWordWrap(true)
            setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        }
    private val copyPromptBtn = QPushButton(MaterialIcons.icon("content_copy"), CompanionDesktopStrings.COPY_PROMPT_BTN)
    private val openCacheBtn = QPushButton(MaterialIcons.icon("folder_open"), CompanionDesktopStrings.OPEN_CACHE_BTN)
    private val markProcessedBtn = QPushButton(CompanionDesktopStrings.MARK_PROCESSED_BTN)
    private val deleteBtn = QPushButton(MaterialIcons.icon("delete"), Strings.DELETE)
    private val footerStatsLabel = QLabel().apply { setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;") }
    private val openProcessedButton = QPushButton(CompanionDesktopStrings.CLEANUP_OPEN_BTN)
    private val detailsContainer = QWidget()

    private var currentState = CloudReceiptsDesktopState(enabled = false, online = false)
    private var groupsById: Map<String, CloudReceiptGroup> = emptyMap()
    private var selectedGroup: CloudReceiptGroup? = null
    private var selectedPageIndex: Int = 0

    init {
        val root = QVBoxLayout(this)
        val splitter = QSplitter(Qt.Orientation.Horizontal)
        splitter.addWidget(buildLeftPane())
        splitter.addWidget(buildRightPane())
        splitter.setSizes(listOf(SPLIT_LEFT_WIDTH, SPLIT_RIGHT_WIDTH))
        root.addWidget(splitter, 1)
        root.addWidget(buildFooterStrip())
    }

    fun bind(state: CloudReceiptsDesktopState) {
        val previousId = selectedGroup?.id
        currentState = state
        groupsById = state.pending.associateBy { it.id }
        populatePendingTree(tree, state.pending, previousId)
        if (state.pending.isEmpty()) {
            selectedGroup = null
            showEmptyDetails()
        }
        val days = state.policy.days
        val olderCount = if (days != null && days > 0) countOlderProcessedGroups(state.processed, days) else 0
        footerStatsLabel.setText(
            CompanionDesktopStrings.cleanupFooterStats(
                count = state.processed.size,
                size = CompanionStrings.formatByteSize(state.processed.sumOf { it.totalBytes }),
                days = days,
                olderCount = olderCount,
            ),
        )
    }

    private fun buildLeftPane(): QWidget {
        val pane = QWidget()
        val box = QVBoxLayout(pane)
        box.setContentsMargins(0, 0, 0, 0)
        box.addWidget(QLabel(CompanionDesktopStrings.DATE_FOLDERS_HEADER).apply { setStyleSheet("font-weight: bold;") })
        box.addWidget(tree, 1)
        val tipCard =
            QFrame().apply {
                setFrameShape(QFrame.Shape.StyledPanel)
                setStyleSheet("background: ${duplicatesBoxBackgroundColor()}; border-radius: 6px; padding: 6px;")
            }
        val tipBox = QVBoxLayout(tipCard)
        tipBox.addWidget(QLabel(CompanionDesktopStrings.AGENT_TIP_TITLE).apply { setStyleSheet("font-weight: bold;") })
        tipBox.addWidget(
            QLabel(CompanionDesktopStrings.AGENT_TIP_BODY).apply {
                setWordWrap(true)
                setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
            },
        )
        box.addWidget(tipCard)
        return pane
    }

    private fun buildRightPane(): QWidget {
        val layout = QVBoxLayout(detailsContainer)
        layout.setContentsMargins(0, 0, 0, 0)
        val headerRow = QHBoxLayout()
        val titles = QVBoxLayout()
        titles.addWidget(selectedTitle)
        titles.addWidget(selectedSub)
        headerRow.addLayout(titles, 1)
        headerRow.addWidget(waitingBadge)
        layout.addLayout(headerRow)
        layout.addWidget(previewLabel, 1)
        layout.addLayout(pageButtonsLayout)
        val metaCard =
            QFrame().apply {
                setFrameShape(QFrame.Shape.StyledPanel)
                setStyleSheet("background: ${duplicatesBoxBackgroundColor()}; border-radius: 6px; padding: 6px;")
            }
        val metaBox = QVBoxLayout(metaCard)
        metaBox.addWidget(QLabel(CompanionDesktopStrings.META_TITLE).apply { setStyleSheet("font-weight: bold;") })
        metaBox.addWidget(metaLabel)
        layout.addWidget(metaCard)
        layout.addLayout(buildActionsRow())
        return detailsContainer
    }

    private fun buildActionsRow(): QHBoxLayout {
        val actions = QHBoxLayout()
        copyPromptBtn.applyAccentButtonStyle(defaultButton = false)
        copyPromptBtn.clicked.connect(
            QMetaObject.Slot0 {
                val dates =
                    selectedGroup?.dateFolder
                        ?: currentState.pending
                            .map { it.dateFolder }
                            .distinct()
                            .joinToString(", ")
                copyCloudAgentPromptToClipboard(this, dates.ifBlank { null })
            },
        )
        openCacheBtn.clicked.connect(
            QMetaObject.Slot0 { selectedGroup?.let { openPendingCacheAction(this, controller, it, onReload) } },
        )
        markProcessedBtn.clicked.connect(
            QMetaObject.Slot0 { selectedGroup?.let { markPendingProcessedAction(this, controller, it, onReload) } },
        )
        deleteBtn.clicked.connect(
            QMetaObject.Slot0 { selectedGroup?.let { deletePendingReceiptAction(this, controller, it, onReload) } },
        )
        actions.addWidget(copyPromptBtn)
        actions.addWidget(openCacheBtn)
        actions.addStretch(1)
        actions.addWidget(markProcessedBtn)
        actions.addWidget(deleteBtn)
        return actions
    }

    private fun buildFooterStrip(): QWidget {
        val frame =
            QFrame().apply {
                setFrameShape(QFrame.Shape.StyledPanel)
                setStyleSheet("background: ${duplicatesBoxBackgroundColor()}; border-radius: 6px; padding: 4px;")
            }
        val row = QHBoxLayout(frame)
        row.addWidget(
            QLabel(CompanionDesktopStrings.CLEANUP_FOOTER_LABEL).apply { setStyleSheet("font-weight: bold;") },
        )
        row.addWidget(footerStatsLabel, 1)
        openProcessedButton.clicked.connect(QMetaObject.Slot0 { onOpenProcessedTab() })
        row.addWidget(openProcessedButton)
        return frame
    }

    private fun onSelectionChanged() {
        val item = tree.currentItem()
        val id = item?.data(0, TREE_ROLE_GROUP_ID) as? String
        val group = id?.let { groupsById[it] }
        selectedGroup = group
        selectedPageIndex = 0
        if (group == null) showEmptyDetails() else renderGroupDetails(group)
    }

    private fun showEmptyDetails() {
        selectedTitle.setText(CompanionStrings.EMPTY_PENDING_CLOUD)
        selectedSub.setText(currentState.error?.takeIf { !currentState.online }.orEmpty())
        previewLabel.setPixmap(QPixmap())
        previewLabel.setText(CompanionStrings.EMPTY_PENDING_CLOUD)
        clearPageButtons()
        metaLabel.setText("")
        openCacheBtn.setEnabled(false)
        markProcessedBtn.setEnabled(false)
        deleteBtn.setEnabled(false)
    }

    private fun renderGroupDetails(group: CloudReceiptGroup) {
        val cachedFiles = currentState.cachedPaths[group.id].orEmpty()
        selectedTitle.setText(CompanionDesktopStrings.selectedTitle(group.dateFolder, group.prefix))
        selectedSub.setText(
            CompanionDesktopStrings.selectedSub(
                device = group.meta?.device ?: CompanionDesktopStrings.STATUS_UNKNOWN,
                frames = group.pages.size,
                size = CompanionStrings.formatByteSize(group.totalBytes),
                cached = cachedFiles.size == group.pages.size,
            ),
        )
        metaLabel.setText(buildPendingMetaText(group, currentState.localCachePath))
        openCacheBtn.setEnabled(true)
        markProcessedBtn.setEnabled(true)
        deleteBtn.setEnabled(true)
        renderPreview(group, cachedFiles)
    }

    private fun renderPreview(
        group: CloudReceiptGroup,
        cachedFiles: List<File>,
    ) {
        clearPageButtons()
        val pageFile = cachedFiles.getOrNull(selectedPageIndex)
        val pixmap = if (pageFile != null && pageFile.isFile) QPixmap(pageFile.absolutePath) else QPixmap()
        if (!pixmap.isNull) {
            previewLabel.setText("")
            previewLabel.setPixmap(
                pixmap.scaled(
                    PREVIEW_MAX_WIDTH,
                    PREVIEW_MAX_HEIGHT,
                    Qt.AspectRatioMode.KeepAspectRatio,
                    Qt.TransformationMode.SmoothTransformation,
                ),
            )
        } else {
            previewLabel.setPixmap(QPixmap())
            previewLabel.setText(pageFile?.name ?: CompanionDesktopStrings.NOT_CACHED)
        }
        group.pages.forEachIndexed { idx, page ->
            val btn = QPushButton(page.fileName)
            btn.setEnabled(idx != selectedPageIndex)
            btn.clicked.connect(
                QMetaObject.Slot0 {
                    selectedPageIndex = idx
                    renderPreview(group, currentState.cachedPaths[group.id].orEmpty())
                },
            )
            pageButtonsLayout.addWidget(btn)
        }
        pageButtonsLayout.addStretch(1)
    }

    private fun clearPageButtons() {
        while (pageButtonsLayout.count() > 0) {
            val item = pageButtonsLayout.takeAt(0)
            item?.widget()?.let {
                it.setParent(null)
                it.dispose()
            }
        }
    }
}
