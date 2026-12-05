// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QSize
import io.qt.core.Qt
import io.qt.widgets.QAbstractScrollArea
import io.qt.widgets.QFormLayout
import io.qt.widgets.QFrame
import io.qt.widgets.QLabel
import io.qt.widgets.QLayout
import io.qt.widgets.QScrollArea
import io.qt.widgets.QSizePolicy
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.Dataset
import kalita.core.JournalColumn
import kalita.core.JournalRow
import kalita.presentation.JournalRowFormatter
import kalita.presentation.Strings

/**
 * «Информация» dock panel (dev_plan.md §6.2/FR-40): a card of the journal's current row.
 *
 * Wrapped in a [QScrollArea] with fixed size hints and word-wrapped, horizontally ignored value
 * labels so selecting rows with long comments or category paths never pushes the enclosing dock
 * wider or narrower against the user's chosen layout.
 */
class InformationPanel(parent: QWidget? = null) : QWidget(parent) {
    internal val valueLabels: Map<JournalColumn, QLabel> =
        JournalColumn.entries.associateWith {
            QLabel().apply {
                setWordWrap(true)
                setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Preferred)
                setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
            }
        }

    init {
        val content = QWidget()
        val form = QFormLayout(content)
        form.setFieldGrowthPolicy(QFormLayout.FieldGrowthPolicy.AllNonFixedFieldsGrow)
        for (column in JournalColumn.entries) {
            form.addRow("${Strings.columnName(column)}:", valueLabels.getValue(column))
        }

        val scrollArea = QScrollArea()
        scrollArea.setWidget(content)
        scrollArea.setWidgetResizable(true)
        scrollArea.setFrameShape(QFrame.Shape.NoFrame)
        scrollArea.setSizeAdjustPolicy(QAbstractScrollArea.SizeAdjustPolicy.AdjustIgnored)

        val outer = QVBoxLayout(this)
        outer.setContentsMargins(0, 0, 0, 0)
        outer.setSizeConstraint(QLayout.SizeConstraint.SetNoConstraint)
        outer.addWidget(scrollArea)

        showOperation(null, Dataset.EMPTY)
    }

    override fun sizeHint(): QSize = DEFAULT_SIZE_HINT

    override fun minimumSizeHint(): QSize = MINIMUM_SIZE_HINT

    fun showOperation(row: JournalRow?, dataset: Dataset) {
        for (column in JournalColumn.entries) {
            val text = row?.let { JournalRowFormatter.cellText(dataset, it, column) }.orEmpty()
            valueLabels.getValue(column).setText(text.ifEmpty { "—" })
        }
    }

    private companion object {
        val DEFAULT_SIZE_HINT = QSize(260, 320)
        val MINIMUM_SIZE_HINT = QSize(140, 100)
    }
}
