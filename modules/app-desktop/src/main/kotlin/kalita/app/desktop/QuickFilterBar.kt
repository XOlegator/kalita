// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QSize
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QToolButton
import io.qt.widgets.QWidget
import kalita.presentation.AppStrings

private const val BAR_ICON_SIZE = 18
private const val BAR_H_MARGIN = 6
private const val BAR_V_MARGIN = 2
private const val BAR_SPACING = 4

/**
 * Compact icon strip inside «Доходы/Расходы» showing quick filters with `showInJournal == true`.
 * Allows toggling quick filters even when both «Фильтр» and «Быстрый фильтр» docks are hidden.
 */
internal class QuickFilterBar(
    parent: QWidget? = null,
    private val onToggle: (String) -> Unit,
) : QWidget(parent) {
    private val buttonsLayout = QHBoxLayout()
    internal val buttonsByName = LinkedHashMap<String, QToolButton>()
    var onItemsUpdated: ((Boolean) -> Unit)? = null

    init {
        val layout = QHBoxLayout(this)
        layout.setContentsMargins(BAR_H_MARGIN, BAR_V_MARGIN, BAR_H_MARGIN, BAR_V_MARGIN)
        layout.setSpacing(BAR_SPACING)
        buttonsLayout.setContentsMargins(0, 0, 0, 0)
        buttonsLayout.setSpacing(BAR_SPACING)

        layout.addWidget(QLabel(AppStrings.QUICK_FILTERS_LABEL))
        layout.addLayout(buttonsLayout)
    }

    /** Rebuilds the strip buttons from [items] and hides the bar when empty. */
    fun refresh(items: List<QuickFilterBarItem>) {
        for (button in buttonsByName.values) {
            buttonsLayout.removeWidget(button)
            button.hide()
            button.setParent(null)
        }
        buttonsByName.clear()

        for (item in items) {
            val button = QToolButton(this)
            button.setIcon(MaterialIcons.icon(item.iconId))
            button.setIconSize(QSize(BAR_ICON_SIZE, BAR_ICON_SIZE))
            button.setCheckable(true)
            button.setChecked(item.active)
            button.setAutoRaise(true)
            button.setToolTip(item.name)
            val filterName = item.name
            button.clicked.connect(QMetaObject.Slot0 { onToggle(filterName) })
            buttonsLayout.addWidget(button)
            buttonsByName[filterName] = button
        }
        onItemsUpdated?.invoke(items.isNotEmpty())
    }
}
