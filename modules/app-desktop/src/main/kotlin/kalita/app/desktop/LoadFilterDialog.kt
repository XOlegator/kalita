// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QSize
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QDialog
import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QListWidget
import io.qt.widgets.QListWidgetItem
import io.qt.widgets.QToolButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.Strings

private const val DIALOG_ICON_SIZE = 18
private const val DIALOG_WIDTH = 440
private const val DIALOG_HEIGHT = 320

/**
 * Saved filters dialog (Penpot «Desktop · Диалог «Загрузить фильтр»») with
 * icon-only actions for favorite star, quick-filter bolt, and deletion.
 */
internal class LoadFilterDialog(
    parent: QWidget?,
    private val settings: AppSettings,
) : QDialog(parent) {
    internal val listWidget = QListWidget(this)
    internal val favoriteButton = QToolButton(this)
    internal val quickButton = QToolButton(this)
    internal val deleteButton = QToolButton(this)
    private val buttonBox =
        QDialogButtonBox(
            QDialogButtonBox.StandardButton.Ok.combined(QDialogButtonBox.StandardButton.Cancel),
            this,
        ).localizeStandardButtons()
    private var filters: List<SavedFilter> = emptyList()

    init {
        setWindowTitle(Strings.LOAD_FILTER_TITLE)
        resize(DIALOG_WIDTH, DIALOG_HEIGHT)

        val layout = QVBoxLayout(this)
        listWidget.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        listWidget.currentRowChanged.connect(QMetaObject.Slot0 { updateActionButtons() })
        listWidget.itemDoubleClicked.connect(QMetaObject.Slot0 { if (currentFilter() != null) accept() })
        layout.addWidget(listWidget, 1)

        val bottomRow = QHBoxLayout()
        configureActionButton(favoriteButton, "star", Strings.FILTER_TOGGLE_FAVORITE, checkable = true) {
            toggleFavorite()
        }
        configureActionButton(quickButton, "bolt", Strings.FILTER_TOGGLE_QUICK, checkable = true) {
            toggleQuickFilter()
        }
        configureActionButton(deleteButton, "delete", Strings.FILTER_DELETE_TOOLTIP, checkable = false) {
            deleteSelected()
        }
        bottomRow.addWidget(favoriteButton)
        bottomRow.addWidget(quickButton)
        bottomRow.addWidget(deleteButton)
        bottomRow.addStretch(1)

        buttonBox.accepted.connect(this::accept)
        buttonBox.rejected.connect(this::reject)
        bottomRow.addWidget(buttonBox)
        layout.addLayout(bottomRow)

        refreshList()
    }

    fun selectedFilter(): SavedFilter? = currentFilter()

    private fun currentFilter(): SavedFilter? = filters.getOrNull(listWidget.currentRow())

    private fun configureActionButton(
        button: QToolButton,
        iconId: String,
        tooltip: String,
        checkable: Boolean,
        onClick: () -> Unit,
    ) {
        button.setIcon(MaterialIcons.icon(iconId))
        button.setIconSize(QSize(DIALOG_ICON_SIZE, DIALOG_ICON_SIZE))
        button.setCheckable(checkable)
        button.setAutoRaise(true)
        button.setToolTip(tooltip)
        button.clicked.connect(QMetaObject.Slot0 { onClick() })
    }

    private fun refreshList(selectName: String? = currentFilter()?.name) {
        filters = settings.savedFilters
        listWidget.clear()
        for (filter in filters) {
            val markers =
                buildList {
                    if (filter.favorite) add("★")
                    if (filter.quickFilter) add("⚡")
                }.joinToString(" ")
            val text = if (markers.isEmpty()) filter.name else "$markers ${filter.name}"
            listWidget.addItem(QListWidgetItem(text))
        }
        if (filters.isNotEmpty()) {
            val row = selectName?.let { name -> filters.indexOfFirst { it.name == name } }?.takeIf { it >= 0 } ?: 0
            listWidget.setCurrentRow(row.coerceAtMost(filters.lastIndex))
        }
        updateActionButtons()
    }

    private fun updateActionButtons() {
        val current = currentFilter()
        val hasSelection = current != null
        favoriteButton.setEnabled(hasSelection)
        quickButton.setEnabled(hasSelection)
        deleteButton.setEnabled(hasSelection)
        favoriteButton.setChecked(current?.favorite == true)
        quickButton.setChecked(current?.quickFilter == true)
        buttonBox.button(QDialogButtonBox.StandardButton.Ok)?.setEnabled(hasSelection)
    }

    private fun toggleFavorite() {
        val current = currentFilter() ?: return
        settings.updateSavedFilter(current.name) { it.copy(favorite = !it.favorite) }
        refreshList(current.name)
    }

    private fun toggleQuickFilter() {
        val current = currentFilter() ?: return
        settings.updateSavedFilter(current.name) { it.copy(quickFilter = !it.quickFilter) }
        refreshList(current.name)
    }

    private fun deleteSelected() {
        val current = currentFilter() ?: return
        settings.removeSavedFilter(current.name)
        refreshList()
    }
}
