// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.gui.QPixmap
import io.qt.widgets.QDialog
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QPushButton
import io.qt.widgets.QScrollArea
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.agent.api.ReceiptReviewModel
import kalita.agent.api.budgetPath
import kalita.core.Dataset
import kalita.core.OperationKind
import kalita.presentation.Strings
import java.math.BigDecimal

private const val ITEM_PICKER_WIDTH = 400
private const val ITEM_PICKER_HEIGHT = 500
private const val IMAGE_VIEWER_WIDTH = 700
private const val IMAGE_VIEWER_HEIGHT = 800

internal fun parseReceiptAmount(s: String): BigDecimal? =
    s
        .replace(" ", "")
        .replace(",", ".")
        .trim()
        .toBigDecimalOrNull()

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
    picker.setTypeRoot(
        dataset.operationTypes
            .firstOrNull { !it.deleted && it.kind == OperationKind.Expense }
            ?.budgetRootId,
    )
    picker.selectedId = row.budgetItemId
    layout.addWidget(picker, 1)
    val buttons = QHBoxLayout()
    val cancel = QPushButton(Strings.CANCEL)
    cancel.clicked.connect(QMetaObject.Slot0 { dialog.reject() })
    buttons.addWidget(cancel)
    val select = QPushButton("OK")
    select.clicked.connect(QMetaObject.Slot0 { dialog.accept() })
    buttons.addWidget(select)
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
