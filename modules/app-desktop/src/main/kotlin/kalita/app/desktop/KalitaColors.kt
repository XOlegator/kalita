// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.Qt
import io.qt.gui.QColor
import io.qt.gui.QGuiApplication
import io.qt.gui.QPalette
import io.qt.widgets.QAbstractButton
import io.qt.widgets.QPushButton
import io.qt.widgets.QToolButton

/**
 * Theme-aware colors shared by the desktop widgets ([JournalTableModel] rows, the operation
 * form's accent buttons, the quick calculator's "Ok"/"C"). Read per call the same way
 * [JournalTableModel] reads them, so a palette switch mid-session is picked up on redraw.
 */

internal fun isDarkColorScheme(): Boolean = QGuiApplication.styleHints()?.colorScheme() == Qt.ColorScheme.Dark

/** Kalita's teal brand accent (the approved operation-form mockups of 2026-12-08). */
internal fun accentTextColor(): String = if (isDarkColorScheme()) "#7CD8D6" else "#0F6B68"

/** The accent's border shade — "Сохранить", the calculator's "Ok". */
internal fun accentBorderColor(): String = if (isDarkColorScheme()) "#4EA8A6" else "#3D8B89"

/** Danger red — the calculator's "C". */
internal fun dangerTextColor(): String = if (isDarkColorScheme()) "#E06C75" else "#B00020"

/** Positive green — matching totals and receipt-expansion hints. */
internal fun successTextColor(): String = if (isDarkColorScheme()) "#72C987" else "#2E7D32"

/** Coral/red label for repeated itemized receipts («Повтор:»). */
internal fun repeatLabelColor(): String = if (isDarkColorScheme()) "#E78284" else "#B00020"

/** Muted secondary label color. */
internal fun mutedTextColor(): String = if (isDarkColorScheme()) "#9090AB" else "#5C6370"

/** Duplicate summary container colors in the receipt review dialog (2026-12-12 mockup). */
internal fun duplicatesBoxBackgroundColor(): String = if (isDarkColorScheme()) "#181926" else "#F4F5F7"

internal fun duplicatesBoxBorderColor(): String = if (isDarkColorScheme()) "#363A4F" else "#D0D7DE"

internal val INCOME_BG_LIGHT = QColor(214, 245, 214)
internal val INCOME_BG_DARK = QColor(38, 69, 38)
internal val TRANSFER_BG_LIGHT = QColor(230, 220, 250)
internal val TRANSFER_BG_DARK = QColor(62, 48, 82)

/** Text on an accent-filled button (the 2026-12-11 mockups: dark teal button, near-black label). */
internal fun accentButtonTextColor(): String = if (isDarkColorScheme()) "#1E2030" else "#FFFFFF"

/**
 * Native emphasis for primary action buttons («Сохранить», «Сохранить и выйти», «Сохранить в базу»,
 * and «Добавить» on the journal toolbar), the approved mockups of 2026-12-11: the button keeps
 * being drawn by the platform style — only the palette roles the style uses for the button face,
 * its text/icon and the default-button highlight switch to Kalita's teal. No stylesheets, so
 * shape, paddings, hover and keyboard behaviour stay the system theme's own, in dark and light
 * themes alike; styles that ignore the palette roles simply render a normal system button.
 *
 * For a [QPushButton], [defaultButton] marks the primary dialog action; for a [QToolButton],
 * auto-raise is disabled so the toolbar paints its accent fill at rest.
 */
internal fun QAbstractButton.applyAccentButtonStyle(defaultButton: Boolean = false) {
    val accent = QColor(accentBorderColor())
    setPalette(
        palette().also { pal ->
            pal.setColor(QPalette.ColorRole.Button, accent)
            pal.setColor(QPalette.ColorRole.ButtonText, QColor(accentButtonTextColor()))
            pal.setColor(QPalette.ColorRole.Highlight, accent)
            pal.setColor(QPalette.ColorRole.Accent, accent)
        },
    )
    when (this) {
        is QPushButton -> setDefault(defaultButton)
        is QToolButton -> setAutoRaise(false)
    }
}
