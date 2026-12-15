// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.Qt
import io.qt.gui.QPixmap
import io.qt.widgets.QDialog
import io.qt.widgets.QFrame
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QLayout
import io.qt.widgets.QPushButton
import io.qt.widgets.QScrollArea
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.agent.api.ReceiptReviewModel
import kalita.agent.api.budgetPath
import kalita.core.Dataset
import kalita.core.DuplicateReport
import kalita.core.OperationKind
import kalita.presentation.AppStrings
import kalita.presentation.ReceiptDuplicateKind
import kalita.presentation.ReceiptDuplicateTexts
import kalita.presentation.Strings
import java.math.BigDecimal

private const val ITEM_PICKER_WIDTH = 400
private const val ITEM_PICKER_HEIGHT = 500
private const val IMAGE_VIEWER_WIDTH = 700
private const val IMAGE_VIEWER_HEIGHT = 800
private const val DUPLICATES_BOX_PADDING = 8
private const val DUPLICATES_BOX_SPACING = 4

internal fun parseReceiptAmount(s: String): BigDecimal? =
    s
        .replace(" ", "")
        .replace(",", ".")
        .trim()
        .toBigDecimalOrNull()

/**
 * The operation-type branch [itemId] lives in — the topmost ancestor when it is a type's
 * `budgetRootId`, otherwise the expense branch's root (the receipt's default kind).
 */
internal fun budgetBranchRootId(
    dataset: Dataset,
    itemId: Long?,
): Long? {
    val expenseRoot =
        dataset.operationTypes
            .firstOrNull { !it.deleted && it.kind == OperationKind.Expense }
            ?.budgetRootId
    if (itemId == null) return expenseRoot
    var cur = dataset.budgetItem(itemId)
    val seen = HashSet<Long>()
    var root = cur?.id
    while (cur != null && seen.add(cur.id)) {
        root = cur.id
        cur = dataset.budgetItem(cur.parentId)
    }
    return if (dataset.operationTypes.any { !it.deleted && it.budgetRootId == root }) root else expenseRoot
}

internal fun pickReceiptBudgetItem(
    parent: QWidget,
    controller: AppController,
    dataset: Dataset,
    row: ReceiptReviewModel.Row,
): Boolean {
    val dialog = QDialog(parent)
    dialog.setWindowTitle(Strings.RECEIPT_COL_ITEM)
    dialog.resize(ITEM_PICKER_WIDTH, ITEM_PICKER_HEIGHT)
    val layout = QVBoxLayout(dialog)
    val picker = BudgetItemPicker(controller, restrictToBranch = true)
    // Scope the tree to the branch of the row's current статья (an agent-suggested line may point
    // at the income branch); unknown roots fall back to the expense branch.
    picker.setTypeRoot(budgetBranchRootId(dataset, row.budgetItemId))
    picker.selectedId = row.budgetItemId
    layout.addWidget(picker, 1)
    // The 2026-12-11 mockups' order: the primary action on the left, accent-styled and default.
    val buttons = QHBoxLayout()
    val select = QPushButton(AppStrings.OK)
    select.applyAccentButtonStyle(defaultButton = true)
    select.clicked.connect(QMetaObject.Slot0 { dialog.accept() })
    buttons.addWidget(select)
    val cancel = QPushButton(Strings.CANCEL)
    cancel.clicked.connect(QMetaObject.Slot0 { dialog.reject() })
    buttons.addWidget(cancel)
    layout.addLayout(buttons)
    val accepted = dialog.exec() == QDialog.DialogCode.Accepted.value()
    if (accepted) row.budgetItemId = picker.selectedId
    return accepted
}

internal fun showReceiptImageDialog(
    parent: QWidget,
    imagePath: String?,
) {
    if (imagePath == null) return
    val pixmap = QPixmap(imagePath)
    if (pixmap.isNull) return
    val viewer = QDialog(parent)
    viewer.setWindowTitle(Strings.RECEIPT_SHOW_IMAGE.removeSuffix("…"))
    viewer.resize(IMAGE_VIEWER_WIDTH, IMAGE_VIEWER_HEIGHT)
    val layout = QVBoxLayout(viewer)
    val label = QLabel()
    label.setPixmap(pixmap)
    val scroll = QScrollArea()
    scroll.setWidget(label)
    layout.addWidget(scroll)
    viewer.exec()
}

internal fun agentOriginText(
    dataset: Dataset,
    origin: kalita.agent.api.ReceiptLine?,
): String =
    if (origin == null) {
        Strings.RECEIPT_AGENT_ADDED
    } else {
        budgetPath(dataset, origin.budgetItemId) ?: "—"
    }

/**
 * Styled summary box at the bottom of the receipt review dialog showing whole-receipt duplicate
 * findings («Повтор:» / «Раскрытие:»), matching the 2026-12-12 dark/light theme mockup.
 */
internal class ReceiptDuplicatesBox {
    val widget =
        QFrame().apply {
            setObjectName("receiptDuplicatesBox")
            setVisible(false)
        }
    private val layout =
        QVBoxLayout(widget).apply {
            setContentsMargins(
                DUPLICATES_BOX_PADDING,
                DUPLICATES_BOX_PADDING,
                DUPLICATES_BOX_PADDING,
                DUPLICATES_BOX_PADDING,
            )
            setSpacing(DUPLICATES_BOX_SPACING)
        }
    private val header =
        QLabel(Strings.DUPLICATES_RECEIPT_HEADER).apply {
            setWordWrap(true)
        }
    private val linesLayout = QVBoxLayout().apply { setSpacing(DUPLICATES_BOX_SPACING) }

    init {
        layout.addWidget(header)
        layout.addLayout(linesLayout)
    }

    fun render(
        dataset: Dataset,
        report: DuplicateReport?,
        receiptLineCount: Int,
    ) {
        clearLayout(linesLayout)
        val lines = report?.let { ReceiptDuplicateTexts.lines(dataset, it, receiptLineCount) }.orEmpty()
        if (lines.isEmpty()) {
            widget.setVisible(false)
            return
        }
        widget.setStyleSheet(
            "#receiptDuplicatesBox { " +
                "background-color: ${duplicatesBoxBackgroundColor()}; " +
                "border: 1px solid ${duplicatesBoxBorderColor()}; " +
                "border-radius: 3px; " +
                "}",
        )
        header.setStyleSheet("color: ${mutedTextColor()};")
        for (line in lines) {
            val labelColor =
                when (line.kind) {
                    ReceiptDuplicateKind.REPEAT -> repeatLabelColor()
                    ReceiptDuplicateKind.EXPAND -> successTextColor()
                }
            val row =
                QLabel(
                    "<span style=\"color:$labelColor;\">${escapeHtml(line.label)}</span>" +
                        "&nbsp; ${escapeHtml(line.text)}",
                ).apply {
                    setTextFormat(Qt.TextFormat.RichText)
                    setWordWrap(true)
                    setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
                }
            linesLayout.addWidget(row)
        }
        if (report?.truncated == true) {
            val truncated =
                QLabel(Strings.DUPLICATES_TRUNCATED).apply {
                    setWordWrap(true)
                    setStyleSheet("color: ${mutedTextColor()};")
                }
            linesLayout.addWidget(truncated)
        }
        widget.setVisible(true)
    }

    internal fun renderedTexts(): List<String> =
        (0 until linesLayout.count()).mapNotNull { index ->
            (linesLayout.itemAt(index)?.widget() as? QLabel)?.text()
        }

    private fun clearLayout(target: QLayout) {
        while (target.count() > 0) {
            val child = target.takeAt(0)?.widget()
            if (child != null) {
                child.setVisible(false)
                child.setParent(null)
            }
        }
    }

    private fun escapeHtml(text: String): String =
        text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
}
