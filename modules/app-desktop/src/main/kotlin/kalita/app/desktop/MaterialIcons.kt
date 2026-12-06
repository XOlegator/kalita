// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.Qt
import io.qt.gui.QColor
import io.qt.gui.QIcon
import io.qt.gui.QPainter
import io.qt.gui.QPainterPath
import io.qt.gui.QPalette
import io.qt.gui.QPixmap
import io.qt.widgets.QApplication

private val SVG_TOKEN_REGEX = Regex("""[A-Za-z]|[-+]?\d*\.?\d+""")
private const val VIEWBOX_SIZE = 960.0
private const val RENDER_PX = 32

/** Renders Google Material Symbols Outlined paths (`0 -960 960 960` viewBox) into [QIcon]s. */
internal object MaterialIcons {
    fun icon(
        id: String,
        color: QColor = defaultColor(),
    ): QIcon {
        val d = MaterialIconData.paths[id] ?: MaterialIconData.paths.getValue(SavedFilter.DEFAULT_FILTER_ICON_ID)
        val pixmap = QPixmap(RENDER_PX, RENDER_PX)
        pixmap.fill(QColor(0, 0, 0, 0))
        val painter = QPainter(pixmap)
        try {
            painter.setRenderHint(QPainter.RenderHint.Antialiasing, true)
            painter.setPen(Qt.PenStyle.NoPen)
            painter.setBrush(color)
            val scale = RENDER_PX / VIEWBOX_SIZE
            painter.scale(scale, scale)
            painter.translate(0.0, VIEWBOX_SIZE)
            painter.drawPath(parseSvgPath(d))
        } finally {
            painter.end()
        }
        return QIcon(pixmap)
    }

    private fun defaultColor(): QColor = QApplication.palette().color(QPalette.ColorRole.ButtonText)
}

private class PathCursor(
    private val tokens: List<String>,
) {
    var index = 0
    var cx = 0.0
    var cy = 0.0
    var sx = 0.0
    var sy = 0.0
    var qx: Double? = null
    var lastQy = 0.0

    fun hasMoreNumbers(): Boolean = index < tokens.size && !tokens[index][0].isLetter()

    fun nextDouble(): Double = tokens[index++].toDouble()

    fun nextCommand(): Char = tokens[index++][0]

    fun hasNext(): Boolean = index < tokens.size

    fun isNextCommand(): Boolean = tokens[index][0].isLetter()
}

private fun parseSvgPath(d: String): QPainterPath {
    val path = QPainterPath()
    path.setFillRule(Qt.FillRule.WindingFill)
    val cursor = PathCursor(SVG_TOKEN_REGEX.findAll(d).map { it.value }.toList())
    var cmd = 'M'
    while (cursor.hasNext()) {
        if (cursor.isNextCommand()) cmd = cursor.nextCommand()
        cmd = applySvgCommand(path, cursor, cmd)
    }
    return path
}

private fun applySvgCommand(
    path: QPainterPath,
    c: PathCursor,
    cmd: Char,
): Char =
    when (cmd) {
        'M', 'm' -> applyMoveCommand(path, c, cmd == 'm')
        'L', 'l', 'H', 'h', 'V', 'v' -> {
            applyLineCommand(path, c, cmd)
            cmd
        }
        'Q', 'q' -> {
            applyQuadCommand(path, c, cmd == 'q')
            cmd
        }
        'T', 't' -> {
            applySmoothQuadCommand(path, c, cmd == 't')
            cmd
        }
        'Z', 'z' -> {
            path.closeSubpath()
            c.cx = c.sx
            c.cy = c.sy
            c.qx = null
            cmd
        }
        else -> cmd
    }

private fun applyMoveCommand(
    path: QPainterPath,
    c: PathCursor,
    relative: Boolean,
): Char {
    var first = true
    while (c.hasMoreNumbers()) {
        val nx = c.nextDouble() + if (relative) c.cx else 0.0
        val ny = c.nextDouble() + if (relative) c.cy else 0.0
        c.cx = nx
        c.cy = ny
        if (first) {
            c.sx = nx
            c.sy = ny
            path.moveTo(nx, ny)
            first = false
        } else {
            path.lineTo(nx, ny)
        }
    }
    c.qx = null
    return if (relative) 'l' else 'L'
}

private fun applyLineCommand(
    path: QPainterPath,
    c: PathCursor,
    cmd: Char,
) {
    while (c.hasMoreNumbers()) {
        when (cmd) {
            'L', 'l' -> {
                val rel = cmd == 'l'
                c.cx = c.nextDouble() + if (rel) c.cx else 0.0
                c.cy = c.nextDouble() + if (rel) c.cy else 0.0
            }
            'H', 'h' -> c.cx = c.nextDouble() + if (cmd == 'h') c.cx else 0.0
            'V', 'v' -> c.cy = c.nextDouble() + if (cmd == 'v') c.cy else 0.0
        }
        path.lineTo(c.cx, c.cy)
    }
    c.qx = null
}

private fun applyQuadCommand(
    path: QPainterPath,
    c: PathCursor,
    relative: Boolean,
) {
    while (c.hasMoreNumbers()) {
        val x1 = c.nextDouble() + if (relative) c.cx else 0.0
        val y1 = c.nextDouble() + if (relative) c.cy else 0.0
        val x2 = c.nextDouble() + if (relative) c.cx else 0.0
        val y2 = c.nextDouble() + if (relative) c.cy else 0.0
        path.quadTo(x1, y1, x2, y2)
        c.qx = x1
        c.lastQy = y1
        c.cx = x2
        c.cy = y2
    }
}

private fun applySmoothQuadCommand(
    path: QPainterPath,
    c: PathCursor,
    relative: Boolean,
) {
    while (c.hasMoreNumbers()) {
        val x2 = c.nextDouble() + if (relative) c.cx else 0.0
        val y2 = c.nextDouble() + if (relative) c.cy else 0.0
        val prevQx = c.qx
        val x1 = if (prevQx != null) 2.0 * c.cx - prevQx else c.cx
        val y1 = if (prevQx != null) 2.0 * c.cy - c.lastQy else c.cy
        path.quadTo(x1, y1, x2, y2)
        c.qx = x1
        c.lastQy = y1
        c.cx = x2
        c.cy = y2
    }
}
