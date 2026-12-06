// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QSize
import io.qt.gui.QResizeEvent
import io.qt.widgets.QCheckBox
import io.qt.widgets.QDialog
import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QListWidget
import io.qt.widgets.QPushButton
import io.qt.widgets.QSizePolicy
import io.qt.widgets.QToolBar
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.JournalColumn
import kalita.presentation.Strings

/** "Видимость столбцов" dialog (`Ctrl+D`, §6.2/FR-41): a checkbox per [JournalColumn]. */
internal class ColumnVisibilityDialog(
    parent: QWidget?,
    hidden: Set<JournalColumn>,
) : QDialog(parent) {
    private val checks: Map<JournalColumn, QCheckBox> =
        JournalColumn.entries.associateWith { QCheckBox(Strings.columnName(it)).apply { setChecked(it !in hidden) } }

    init {
        setWindowTitle(Strings.COLUMN_VISIBILITY_TITLE)
        val layout = QVBoxLayout(this)
        for (column in JournalColumn.entries) layout.addWidget(checks.getValue(column))
        val buttons =
            QDialogButtonBox(
                QDialogButtonBox.StandardButtons(
                    QDialogButtonBox.StandardButton.Ok,
                    QDialogButtonBox.StandardButton.Cancel,
                ),
            )
        buttons.accepted.connect(this::accept)
        buttons.rejected.connect(this::reject)
        layout.addWidget(buttons)
    }

    fun hiddenColumns(): Set<JournalColumn> =
        JournalColumn.entries.filterNotTo(HashSet()) {
            checks.getValue(it).isChecked()
        }
}

/** Dialog listing saved named views (§6.2 "«Вид»", FR-43), with delete — mirrors `LoadFilterDialog`. */
internal class LoadViewDialog(
    parent: QWidget?,
    private val settings: AppSettings,
) : QDialog(parent) {
    private val list = QListWidget()
    private var views: List<SavedView> = emptyList()

    init {
        setWindowTitle(Strings.LOAD_VIEW_TITLE)
        val layout = QVBoxLayout(this)
        layout.addWidget(list, 1)
        refresh()

        val deleteButton = QPushButton(Strings.DELETE)
        deleteButton.clicked.connect(QMetaObject.Slot0 { onDelete() })
        layout.addWidget(deleteButton)

        val buttons =
            QDialogButtonBox(
                QDialogButtonBox.StandardButtons(
                    QDialogButtonBox.StandardButton.Ok,
                    QDialogButtonBox.StandardButton.Cancel,
                ),
            )
        buttons.accepted.connect(this::accept)
        buttons.rejected.connect(this::reject)
        layout.addWidget(buttons)
    }

    private fun refresh() {
        views = settings.savedViews
        list.clear()
        if (views.isEmpty()) {
            list.addItem(Strings.NO_SAVED_VIEWS)
            return
        }
        for (v in views) list.addItem(v.name)
    }

    private fun onDelete() {
        val v = views.getOrNull(list.currentRow()) ?: return
        settings.removeSavedView(v.name)
        refresh()
    }

    fun selectedView(): SavedView? = views.getOrNull(list.currentRow())
}

/**
 * Hosts a [QToolBar] without a layout manager between it and the parent [QVBoxLayout], so
 * [QToolBarLayout] cannot propagate a ~900+ px horizontal floor while still overflowing cleanly
 * into its built-in «» extension menu when narrowed.
 */
internal class CollapsibleToolbarHost(
    private val toolbar: QToolBar,
) : QWidget() {
    init {
        toolbar.setParent(this)
        setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Fixed)
    }

    override fun resizeEvent(event: QResizeEvent?) {
        super.resizeEvent(event)
        toolbar.setGeometry(0, 0, width(), height())
    }

    override fun sizeHint(): QSize = toolbar.sizeHint()

    override fun minimumSizeHint(): QSize = QSize(TOOLBAR_MIN_WIDTH, toolbar.sizeHint().height())

    private companion object {
        const val TOOLBAR_MIN_WIDTH = 120
    }
}
