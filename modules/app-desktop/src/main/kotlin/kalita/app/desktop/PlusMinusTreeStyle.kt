// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QRect
import io.qt.gui.QColor
import io.qt.gui.QPainter
import io.qt.gui.QPalette
import io.qt.gui.QPen
import io.qt.widgets.QProxyStyle
import io.qt.widgets.QStyle
import io.qt.widgets.QStyleOption
import io.qt.widgets.QWidget

/**
 * Expand/collapse markers drawn as small "＋"/"−" boxes, the original X-Cash tree look the owner
 * asked for and the approved operation-form mockups show (2026-12-08) — instead of the platform
 * style's arrows. Branch connector lines are not drawn at all, same clean look as the mockups.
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
        val palette = option.palette()
        val signPen = QPen(palette.color(QPalette.ColorRole.WindowText)).apply { setWidth(SIGN_PEN_WIDTH) }
        val framePen = QPen(frameColor(palette)).apply { setWidth(FRAME_PEN_WIDTH) }
        val canvas = checkNotNull(painter)
        canvas.save()
        canvas.setRenderHint(QPainter.RenderHint.Antialiasing, true)
        canvas.setPen(framePen)
        canvas.setBrush(palette.color(QPalette.ColorRole.Button))
        canvas.drawRoundedRect(box, BOX_RADIUS.toDouble(), BOX_RADIUS.toDouble())
        canvas.setPen(signPen)
        val midX = box.center().x()
        val midY = box.center().y()
        val half = HALF_SIGN
        canvas.drawLine(midX - half, midY, midX + half, midY)
        if (!option.state().testFlag(QStyle.StateFlag.State_Open)) {
            canvas.drawLine(midX, midY - half, midX, midY + half)
        }
        canvas.restore()
    }

    /** A translucent text-color frame, so the box stays visible on both themes' row backgrounds. */
    private fun frameColor(palette: QPalette): QColor =
        QColor(palette.color(QPalette.ColorRole.WindowText)).apply { setAlpha(FRAME_ALPHA) }

    private companion object {
        const val BOX = 10
        const val BOX_RADIUS = 2
        const val HALF_SIGN = 2
        const val SIGN_PEN_WIDTH = 1
        const val FRAME_PEN_WIDTH = 1
        const val FRAME_ALPHA = 120
    }
}
