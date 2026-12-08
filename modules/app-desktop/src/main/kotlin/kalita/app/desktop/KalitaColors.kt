// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.Qt
import io.qt.gui.QGuiApplication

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
