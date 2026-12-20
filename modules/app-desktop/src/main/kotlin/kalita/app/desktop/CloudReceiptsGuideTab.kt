// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QUrl
import io.qt.gui.QDesktopServices
import io.qt.widgets.QFrame
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPlainTextEdit
import io.qt.widgets.QPushButton
import io.qt.widgets.QScrollArea
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.CompanionGuideStrings
import java.io.File

private const val PROMPT_BOX_HEIGHT = 120
private const val STEP_BOX_MIN_WIDTH = 175

/** Tab 2 ("Инструкция для агента") inside [CloudReceiptsDialog]. */
internal class CloudReceiptsGuideTab : QWidget() {
    private val promptEdit =
        QPlainTextEdit().apply {
            setReadOnly(true)
            setMaximumHeight(PROMPT_BOX_HEIGHT)
        }
    private val locationsLabel =
        QLabel().apply {
            setWordWrap(true)
            setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        }
    private var datesHint: String? = null

    init {
        val scroll = QScrollArea().apply { setWidgetResizable(true) }
        val inner = QWidget()
        val box = QVBoxLayout(inner)
        box.addWidget(
            QLabel(CompanionGuideStrings.HOW_TITLE).apply { setStyleSheet("font-weight: bold; font-size: 13px;") },
        )
        box.addLayout(buildStepsRow())
        box.addWidget(buildTreeCard())
        box.addWidget(buildToolsCard())
        box.addWidget(buildPromptCard())
        box.addWidget(buildSafetyCard())
        box.addStretch(1)
        scroll.setWidget(inner)

        val root = QVBoxLayout(this)
        root.setContentsMargins(0, 0, 0, 0)
        root.addWidget(scroll)
    }

    fun bind(state: CloudReceiptsDesktopState) {
        val dates =
            state.pending
                .map { it.dateFolder }
                .distinct()
                .joinToString(", ")
                .ifBlank { null }
        datesHint = dates
        promptEdit.setPlainText(CompanionGuideStrings.agentPrompt(dates))
        val remote = if (state.pendingRoot.isBlank()) "receipt-inbox/" else "/${state.pendingRoot}"
        val cache = state.localCachePath?.absolutePath.orEmpty()
        locationsLabel.setText("Nextcloud: $remote\n${CompanionDesktopStrings.META_CACHE}: $cache")
    }

    private fun buildStepsRow(): QHBoxLayout {
        val row = QHBoxLayout()
        val steps =
            listOf(
                CompanionGuideStrings.STEP1_TITLE to CompanionGuideStrings.STEP1_BODY,
                CompanionGuideStrings.STEP2_TITLE to CompanionGuideStrings.STEP2_BODY,
                CompanionGuideStrings.STEP3_TITLE to CompanionGuideStrings.STEP3_BODY,
                CompanionGuideStrings.STEP4_TITLE to CompanionGuideStrings.STEP4_BODY,
            )
        for ((title, body) in steps) {
            val card =
                QFrame().apply {
                    setFrameShape(QFrame.Shape.StyledPanel)
                    setMinimumWidth(STEP_BOX_MIN_WIDTH)
                    setStyleSheet("background: ${duplicatesBoxBackgroundColor()}; border-radius: 6px; padding: 6px;")
                }
            val vbox = QVBoxLayout(card)
            vbox.addWidget(QLabel(title).apply { setStyleSheet("font-weight: bold;") })
            vbox.addWidget(
                QLabel(body).apply {
                    setWordWrap(true)
                    setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
                },
            )
            vbox.addStretch(1)
            row.addWidget(card, 1)
        }
        return row
    }

    private fun buildTreeCard(): QFrame {
        val card = styledGuideCard()
        val box = QVBoxLayout(card)
        box.addWidget(QLabel(CompanionGuideStrings.TREE_TITLE).apply { setStyleSheet("font-weight: bold;") })
        box.addWidget(
            QLabel(CompanionGuideStrings.TREE_DESC).apply {
                setWordWrap(true)
                setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
            },
        )
        val treeText =
            """
            Data.mdb
            └─ receipt-inbox/
               ├─ YYYY-MM-DD/
               │  ├─ HH-MM-SS_r01_p1.jpg
               │  ├─ HH-MM-SS_r01_p2.jpg
               │  └─ HH-MM-SS_r01.meta.json
               └─ processed/YYYY-MM-DD/
            """.trimIndent()
        box.addWidget(
            QLabel(treeText).apply {
                setStyleSheet("font-family: monospace; font-size: 11px;")
            },
        )
        return card
    }

    private fun buildToolsCard(): QFrame {
        val card = styledGuideCard()
        val box = QVBoxLayout(card)
        val header = QHBoxLayout()
        header.addWidget(QLabel(CompanionGuideStrings.TOOLS_TITLE).apply { setStyleSheet("font-weight: bold;") }, 1)
        header.addWidget(
            QLabel(CompanionDesktopStrings.MCP_BADGE).apply {
                setStyleSheet("color: ${successTextColor()}; font-weight: bold; font-size: 11px;")
            },
        )
        box.addLayout(header)
        val lines =
            listOf(
                "• get_context / kalita://context — ${CompanionGuideStrings.TOOL_CONTEXT_DESC}",
                "• list_cloud_receipts / fetch_cloud_receipt — ${CompanionGuideStrings.TOOL_FETCH_DESC}",
                "• mark_cloud_receipt_processed / cleanup_cloud_receipts — ${CompanionGuideStrings.TOOL_MARK_DESC}",
                "• process_cloud_receipts — ${CompanionGuideStrings.TOOL_PROMPT_DESC}",
            )
        box.addWidget(QLabel(lines.joinToString("\n")).apply { setStyleSheet("font-size: 11px;") })
        return card
    }

    private fun buildPromptCard(): QFrame {
        val card = styledGuideCard()
        val box = QVBoxLayout(card)
        box.addWidget(QLabel(CompanionGuideStrings.PROMPT_TITLE).apply { setStyleSheet("font-weight: bold;") })
        box.addWidget(
            QLabel(CompanionGuideStrings.PROMPT_DESC).apply {
                setWordWrap(true)
                setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
            },
        )
        box.addWidget(promptEdit)
        val row = QHBoxLayout()
        val copyButton = QPushButton(MaterialIcons.icon("content_copy"), CompanionDesktopStrings.COPY_PROMPT_BTN)
        copyButton.applyAccentButtonStyle(defaultButton = false)
        copyButton.clicked.connect(QMetaObject.Slot0 { copyCloudAgentPromptToClipboard(this, datesHint) })
        val skillButton = QPushButton(MaterialIcons.icon("folder_open"), CompanionGuideStrings.OPEN_SKILL_BTN)
        skillButton.clicked.connect(QMetaObject.Slot0 { openBundledSkillFile() })
        row.addWidget(copyButton)
        row.addWidget(skillButton)
        row.addStretch(1)
        box.addLayout(row)
        return card
    }

    private fun buildSafetyCard(): QFrame {
        val card = styledGuideCard()
        val box = QVBoxLayout(card)
        box.addWidget(QLabel(CompanionGuideStrings.LOCATIONS_TITLE).apply { setStyleSheet("font-weight: bold;") })
        box.addWidget(locationsLabel)
        box.addWidget(
            QLabel(CompanionGuideStrings.SAFETY_NOTE).apply {
                setWordWrap(true)
                setStyleSheet("color: ${successTextColor()}; font-size: 11px;")
            },
        )
        box.addWidget(
            QLabel(CompanionGuideStrings.TIP_FOOTER).apply {
                setWordWrap(true)
                setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
            },
        )
        return card
    }

    private fun openBundledSkillFile() {
        val candidates =
            listOf(
                File("agent/skills/kalita-bookkeeping/SKILL.md"),
                File("/usr/share/kalita/agent/skills/kalita-bookkeeping/SKILL.md"),
            )
        val found = candidates.firstOrNull { it.isFile }
        if (found != null) {
            QDesktopServices.openUrl(QUrl.fromLocalFile(found.absolutePath))
        } else {
            QMessageBox.information(this, CompanionDesktopStrings.DIALOG_TITLE, CompanionGuideStrings.TREE_DESC)
        }
    }
}

private fun styledGuideCard(): QFrame =
    QFrame().apply {
        setFrameShape(QFrame.Shape.StyledPanel)
        setStyleSheet("background: ${duplicatesBoxBackgroundColor()}; border-radius: 6px; padding: 6px;")
    }
