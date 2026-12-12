// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.qt.core.QRect
import io.qt.gui.QColor
import io.qt.gui.QImage
import io.qt.gui.QPainter
import io.qt.widgets.QApplication
import io.qt.widgets.QStyle
import io.qt.widgets.QStyleOptionViewItem
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PlusMinusTreeStyleTest {
    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    private data class Bounds(
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
    ) {
        val width: Int get() = maxX - minX + 1
        val height: Int get() = maxY - minY + 1
    }

    private fun renderBranch(
        cellSize: Int,
        hasChildren: Boolean,
        expanded: Boolean,
    ): QImage {
        val image = QImage(cellSize, cellSize, QImage.Format.Format_ARGB32)
        image.fill(QColor(0, 0, 0, 0))
        val style = PlusMinusTreeStyle()
        val option =
            QStyleOptionViewItem().apply {
                setRect(QRect(0, 0, cellSize, cellSize))
                val state = QStyle.State()
                if (hasChildren) state.setFlag(QStyle.StateFlag.State_Children, true)
                if (expanded) state.setFlag(QStyle.StateFlag.State_Open, true)
                setState(state)
            }
        val painter = QPainter(image)
        style.drawPrimitive(QStyle.PrimitiveElement.PE_IndicatorBranch, option, painter, null)
        painter.end()
        return image
    }

    private fun findBounds(
        image: QImage,
        predicate: (QColor) -> Boolean,
    ): Bounds? {
        var minX = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var minY = Int.MAX_VALUE
        var maxY = Int.MIN_VALUE
        for (y in 0 until image.height()) {
            for (x in 0 until image.width()) {
                if (predicate(image.pixelColor(x, y))) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX < minX) null else Bounds(minX, maxX, minY, maxY)
    }

    private fun assertCenteredSign(
        cellSize: Int,
        expanded: Boolean,
    ) {
        val image = renderBranch(cellSize = cellSize, hasChildren = true, expanded = expanded)
        val box = checkNotNull(findBounds(image) { it.alpha() > 0 })
        val sign = checkNotNull(findBounds(image) { it.alpha() == FULL_ALPHA })

        box.width shouldBe BOX_SIZE
        box.height shouldBe BOX_SIZE

        // Equal padding on opposite sides of the sign inside the box.
        (sign.minX - box.minX) shouldBe (box.maxX - sign.maxX)
        (sign.minY - box.minY) shouldBe (box.maxY - sign.maxY)

        // The horizontal bar sits on one crisp middle row; for "+", the vertical bar sits on one middle column.
        val signColor = QColor(accentTextColor())
        val midY = (box.minY + box.maxY) / 2
        val midX = (box.minX + box.maxX) / 2
        val horizontalRowPixels = (box.minX..box.maxX).filter { x -> image.pixelColor(x, midY) == signColor }
        horizontalRowPixels shouldHaveSize SIGN_LENGTH
        if (expanded) {
            sign.height shouldBe 1
            sign.minY shouldBe midY
        } else {
            val verticalColPixels = (box.minY..box.maxY).filter { y -> image.pixelColor(midX, y) == signColor }
            verticalColPixels shouldHaveSize SIGN_LENGTH
        }
    }

    @Test
    fun `plus and minus signs are centered with equal margins on even and odd cells`() {
        for (cellSize in listOf(EVEN_CELL, ODD_CELL)) {
            assertCenteredSign(cellSize = cellSize, expanded = false)
            assertCenteredSign(cellSize = cellSize, expanded = true)
        }
    }

    @Test
    fun `leaf branches without children draw nothing`() {
        val image = renderBranch(cellSize = EVEN_CELL, hasChildren = false, expanded = false)
        findBounds(image) { it.alpha() > 0 } shouldBe null
    }

    private companion object {
        const val BOX_SIZE = 11
        const val SIGN_LENGTH = 5
        const val FULL_ALPHA = 255
        const val EVEN_CELL = 20
        const val ODD_CELL = 21
    }
}
