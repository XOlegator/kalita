// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QLineF
import io.qt.core.QRect
import io.qt.core.QRectF
import io.qt.core.Qt
import io.qt.gui.QColor
import io.qt.gui.QPainter
import io.qt.gui.QPen
import io.qt.widgets.QProxyStyle
import io.qt.widgets.QStyle
import io.qt.widgets.QStyleOption
import io.qt.widgets.QWidget

/**
 * Expand/collapse markers drawn as small "＋"/"−" boxes, the original X-Cash tree look the owner
 * asked for and the approved operation-form mockups show (2026-12-08; accent highlight of
 * 2026-12-11) — instead of the platform style's arrows. Branch connector lines are not drawn at
 * all, same clean look as the mockups.
 *
 * Applied per-view ([QTreeView.setStyle] in [BudgetItemPicker]), so the rest of the app keeps
 * its native styling.
 */
internal class PlusMinusTreeStyle : QProxyStyle() {
    override fun drawPrimitive(
        element: QStyle.PrimitiveElement,
        option: QStyleOption?,
        painter: QPainter?,
        widget: QWidget?,
    ) {
        if (element != QStyle.PrimitiveElement.PE_IndicatorBranch) {
            super.drawPrimitive(element, option, painter, widget)
            return
        }
        if (option?.state()?.testFlag(QStyle.StateFlag.State_Children) != true) return // no branch lines

        val cell = option.rect()
        val box = QRect(0, 0, BOX, BOX)
        box.moveCenter(cell.center())
        val canvas = checkNotNull(painter)
        canvas.save()
        canvas.setRenderHint(QPainter.RenderHint.Antialiasing, true)
        // The approved mockups of 2026-12-11: a translucent teal box with the accent sign, like
        // the amount field's calculator button — palette shades, so both themes stay native.
        canvas.setPen(Qt.PenStyle.NoPen)
        canvas.setBrush(fillColor())
        canvas.drawRoundedRect(QRectF(box), BOX_RADIUS.toDouble(), BOX_RADIUS.toDouble())
        // Odd box size + floating-point center + FlatCap keeps a 1 px stroke on one exact pixel
        // row/column with equal margins on all sides (QRect.center() truncates on even boxes).
        val signPen =
            QPen(QColor(accentTextColor())).apply {
                setWidthF(SIGN_PEN_WIDTH)
                setCapStyle(Qt.PenCapStyle.FlatCap)
            }
        canvas.setPen(signPen)
        val midX = box.x() + box.width() / 2.0
        val midY = box.y() + box.height() / 2.0
        canvas.drawLine(QLineF(midX - HALF_SIGN, midY, midX + HALF_SIGN, midY))
        if (!option.state().testFlag(QStyle.StateFlag.State_Open)) {
            canvas.drawLine(QLineF(midX, midY - HALF_SIGN, midX, midY + HALF_SIGN))
        }
        canvas.restore()
    }

    /** A translucent accent fill, visible on both themes' row backgrounds. */
    private fun fillColor(): QColor = QColor(accentBorderColor()).apply { setAlpha(FILL_ALPHA) }

    private companion object {
        const val BOX = 11
        const val BOX_RADIUS = 2
        const val HALF_SIGN = 2.5
        const val SIGN_PEN_WIDTH = 1.0
        const val FILL_ALPHA = 50
    }
}
