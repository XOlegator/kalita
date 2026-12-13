// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QDate
import io.qt.core.QMetaObject
import io.qt.widgets.QButtonGroup
import io.qt.widgets.QCheckBox
import io.qt.widgets.QDateEdit
import io.qt.widgets.QFrame
import io.qt.widgets.QGridLayout
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QRadioButton
import io.qt.widgets.QToolButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.DateAnchor
import kalita.core.DateBound
import kalita.core.DateCondition
import kalita.core.DateInterval
import kalita.core.FilterCondition
import kalita.presentation.DesktopStrings
import kalita.presentation.Strings
import java.time.LocalDate
import java.time.YearMonth

private const val STEPPER_WIDTH = 22
private const val STEPPER_BTN_HEIGHT = 12
private const val ROW_DIVIDER = 3
private const val ROW_INTERVAL = 4
private const val GRID_SPAN_ALL = 4
private const val GRID_SPAN_BOUNDS = 3
private const val COL_TO_EDIT = 3

/**
 * Date field editor modeled after xCash (Penpot «Desktop · Фильтр (Дата)»):
 * 4 radio modes (Квартал, Месяц, День, Интервал), per-period «Текущий» flags, ▲/▼ steppers,
 * С/По relative helpers, and toggleable «Интервальные периоды» multi-range list on the right.
 */
internal class DateFieldEditor :
    QWidget(),
    FieldEditor {
    override val widget: QWidget get() = this

    private val modeGroup = QButtonGroup(this)
    internal val quarterRadio = QRadioButton(Strings.DATE_QUARTER)
    internal val monthRadio = QRadioButton(Strings.DATE_MONTH)
    internal val dayRadio = QRadioButton(Strings.DATE_DAY)
    internal val intervalRadio = QRadioButton(Strings.DATE_INTERVAL)

    internal val quarterEdit = QLineEdit().apply { setReadOnly(true) }
    internal val quarterUpBtn = QToolButton().apply { setText("▲") }
    internal val quarterDownBtn = QToolButton().apply { setText("▼") }
    internal val quarterCurrentCheck = QCheckBox(Strings.DATE_CURRENT)
    private var quarterValue: Pair<Int, Int> = quarterOf(LocalDate.now())

    internal val monthEdit = QLineEdit().apply { setReadOnly(true) }
    internal val monthUpBtn = QToolButton().apply { setText("▲") }
    internal val monthDownBtn = QToolButton().apply { setText("▼") }
    internal val monthCurrentCheck = QCheckBox(Strings.DATE_CURRENT)
    private var monthValue: YearMonth = YearMonth.now()

    internal val dayEdit = QDateEdit()
    internal val dayCurrentCheck = QCheckBox(Strings.DATE_CURRENT)
    private var syncingControls = false

    internal val fromControl = IntervalBoundControl(DateAnchor.MonthStart) { intervalRadio.setChecked(true) }
    internal val toControl = IntervalBoundControl(DateAnchor.Today) { intervalRadio.setChecked(true) }

    internal val emptyCheck = QCheckBox(Strings.FLAG_EMPTY)
    internal val invertedCheck = QCheckBox(Strings.FLAG_INVERTED)
    internal val multiModeCheck = QCheckBox(Strings.DATE_MULTI_INTERVALS)
    internal val multiPanel = MultiIntervalPanel(::activeSingleInterval)

    init {
        listOf(quarterRadio, monthRadio, dayRadio, intervalRadio).forEach(modeGroup::addButton)
        dayEdit.setCalendarPopup(true)
        dayEdit.setDisplayFormat(DATE_DISPLAY_FORMAT)

        val root = QHBoxLayout(this)
        root.setContentsMargins(0, 0, 0, 0)
        val leftColumn = QVBoxLayout()
        leftColumn.addLayout(buildControlsGrid())
        val flagsRow = QHBoxLayout()
        flagsRow.addWidget(emptyCheck)
        flagsRow.addWidget(invertedCheck)
        flagsRow.addWidget(multiModeCheck)
        flagsRow.addStretch()
        leftColumn.addLayout(flagsRow)
        leftColumn.addStretch()
        root.addLayout(leftColumn, 1)
        root.addWidget(multiPanel)

        wireSignals()
        reset()
    }

    private fun buildControlsGrid(): QGridLayout {
        val grid = QGridLayout()
        grid.addWidget(quarterRadio, 0, 0)
        grid.addLayout(stepperRow(quarterEdit, quarterUpBtn, quarterDownBtn), 0, 1)
        grid.addWidget(quarterCurrentCheck, 0, 2)

        grid.addWidget(monthRadio, 1, 0)
        grid.addLayout(stepperRow(monthEdit, monthUpBtn, monthDownBtn), 1, 1)
        grid.addWidget(monthCurrentCheck, 1, 2)

        grid.addWidget(dayRadio, 2, 0)
        grid.addWidget(dayEdit, 2, 1)
        grid.addWidget(dayCurrentCheck, 2, 2)

        val divider = QFrame().apply { setFrameShape(QFrame.Shape.HLine) }
        grid.addWidget(divider, ROW_DIVIDER, 0, 1, GRID_SPAN_ALL)

        grid.addWidget(intervalRadio, ROW_INTERVAL, 0)
        val bounds = QGridLayout()
        bounds.addWidget(QLabel(Strings.FROM_DATE), 0, 0)
        bounds.addWidget(fromControl.dateEdit, 0, 1)
        bounds.addWidget(fromControl.presetCombo, 1, 1)
        bounds.addWidget(QLabel(Strings.TO_DATE), 0, 2)
        bounds.addWidget(toControl.dateEdit, 0, COL_TO_EDIT)
        bounds.addWidget(toControl.presetCombo, 1, COL_TO_EDIT)
        grid.addLayout(bounds, ROW_INTERVAL, 1, 2, GRID_SPAN_BOUNDS)
        return grid
    }

    private fun stepperRow(
        field: QLineEdit,
        up: QToolButton,
        down: QToolButton,
    ): QHBoxLayout {
        val row = QHBoxLayout()
        row.setSpacing(2)
        row.addWidget(field, 1)
        val arrows = QVBoxLayout()
        arrows.setSpacing(0)
        arrows.setContentsMargins(0, 0, 0, 0)
        for (btn in listOf(up, down)) {
            btn.setFixedSize(STEPPER_WIDTH, STEPPER_BTN_HEIGHT)
            arrows.addWidget(btn)
        }
        row.addLayout(arrows)
        return row
    }

    private fun wireSignals() {
        quarterUpBtn.clicked.connect(QMetaObject.Slot1<Boolean> { stepPeriod(quarterDelta = 1) })
        quarterDownBtn.clicked.connect(QMetaObject.Slot1<Boolean> { stepPeriod(quarterDelta = -1) })
        quarterCurrentCheck.toggled.connect(
            QMetaObject.Slot1<Boolean> { checked ->
                if (!syncingControls) quarterRadio.setChecked(true)
                if (checked) quarterValue = quarterOf(LocalDate.now())
                refreshPeriodTexts()
            },
        )
        monthUpBtn.clicked.connect(QMetaObject.Slot1<Boolean> { stepPeriod(monthDelta = 1) })
        monthDownBtn.clicked.connect(QMetaObject.Slot1<Boolean> { stepPeriod(monthDelta = -1) })
        monthCurrentCheck.toggled.connect(
            QMetaObject.Slot1<Boolean> { checked ->
                if (!syncingControls) monthRadio.setChecked(true)
                if (checked) monthValue = YearMonth.now()
                refreshPeriodTexts()
            },
        )
        dayEdit.dateChanged.connect(QMetaObject.Slot1<QDate> { if (!syncingControls) dayRadio.setChecked(true) })
        dayCurrentCheck.toggled.connect(
            QMetaObject.Slot1<Boolean> { checked ->
                if (!syncingControls) dayRadio.setChecked(true)
                if (checked) {
                    syncingControls = true
                    dayEdit.setDate(toQDate(LocalDate.now()))
                    syncingControls = false
                }
                refreshPeriodTexts()
            },
        )
        multiModeCheck.toggled.connect(QMetaObject.Slot1<Boolean> { checked -> multiPanel.setVisible(checked) })
    }

    private fun stepPeriod(
        quarterDelta: Int = 0,
        monthDelta: Int = 0,
    ) {
        if (quarterDelta != 0) {
            quarterRadio.setChecked(true)
            quarterValue = stepQuarter(quarterValue.first, quarterValue.second, quarterDelta)
        }
        if (monthDelta != 0) {
            monthRadio.setChecked(true)
            monthValue = monthValue.plusMonths(monthDelta.toLong())
        }
        refreshPeriodTexts()
    }

    private fun refreshPeriodTexts() {
        quarterEdit.setText(DesktopStrings.quarterLabel(quarterValue.second, quarterValue.first))
        val qEnabled = !quarterCurrentCheck.isChecked()
        quarterEdit.setEnabled(qEnabled)
        quarterUpBtn.setEnabled(qEnabled)
        quarterDownBtn.setEnabled(qEnabled)

        monthEdit.setText("${localizedMonthName(monthValue.monthValue)} ${monthValue.year}")
        val mEnabled = !monthCurrentCheck.isChecked()
        monthEdit.setEnabled(mEnabled)
        monthUpBtn.setEnabled(mEnabled)
        monthDownBtn.setEnabled(mEnabled)

        dayEdit.setEnabled(!dayCurrentCheck.isChecked())
    }

    private fun activeSingleInterval(): DateInterval =
        when {
            quarterRadio.isChecked() ->
                if (quarterCurrentCheck.isChecked()) {
                    DateInterval.CURRENT_QUARTER
                } else {
                    DateInterval.quarter(quarterValue.first, quarterValue.second)
                }
            monthRadio.isChecked() ->
                if (monthCurrentCheck.isChecked()) {
                    DateInterval.CURRENT_MONTH
                } else {
                    DateInterval.month(monthValue.year, monthValue.monthValue)
                }
            dayRadio.isChecked() ->
                if (dayCurrentCheck.isChecked()) {
                    DateInterval.TODAY
                } else {
                    DateInterval.day(fromQDate(dayEdit.date()))
                }
            else -> DateInterval(fromControl.toBound(), toControl.toBound())
        }

    override fun buildCondition(): FilterCondition {
        val intervals =
            if (multiModeCheck.isChecked()) {
                multiPanel.currentIntervals().ifEmpty { listOf(activeSingleInterval()) }
            } else {
                listOf(activeSingleInterval())
            }
        return DateCondition(intervals, emptyCheck.isChecked(), invertedCheck.isChecked())
    }

    override fun loadCondition(condition: FilterCondition) {
        condition as DateCondition
        emptyCheck.setChecked(condition.includeEmpty)
        invertedCheck.setChecked(condition.inverted)
        multiPanel.clearAll()
        if (condition.intervals.size > 1) {
            multiModeCheck.setChecked(true)
            condition.intervals.forEach(multiPanel::add)
            return
        }
        multiModeCheck.setChecked(false)
        condition.intervals.firstOrNull()?.let(::loadSingleInterval)
    }

    private fun loadSingleInterval(interval: DateInterval) {
        syncingControls = true
        try {
            when (interval) {
                DateInterval.CURRENT_QUARTER -> {
                    quarterRadio.setChecked(true)
                    quarterCurrentCheck.setChecked(true)
                    quarterValue = quarterOf(LocalDate.now())
                }
                DateInterval.CURRENT_MONTH -> {
                    monthRadio.setChecked(true)
                    monthCurrentCheck.setChecked(true)
                    monthValue = YearMonth.now()
                }
                DateInterval.TODAY -> {
                    dayRadio.setChecked(true)
                    dayCurrentCheck.setChecked(true)
                    dayEdit.setDate(toQDate(LocalDate.now()))
                }
                else -> loadFixedOrCustomInterval(interval)
            }
        } finally {
            syncingControls = false
            refreshPeriodTexts()
        }
    }

    private fun loadFixedOrCustomInterval(interval: DateInterval) {
        val fromFixed = (interval.from as? DateBound.Fixed)?.date
        val toFixed = (interval.to as? DateBound.Fixed)?.date
        val fixedQuarter = matchFixedQuarter(fromFixed, toFixed)
        val fixedMonth = matchFixedMonth(fromFixed, toFixed)
        when {
            fixedQuarter != null -> {
                quarterRadio.setChecked(true)
                quarterCurrentCheck.setChecked(false)
                quarterValue = fixedQuarter
            }
            fixedMonth != null -> {
                monthRadio.setChecked(true)
                monthCurrentCheck.setChecked(false)
                monthValue = fixedMonth
            }
            fromFixed != null && fromFixed == toFixed -> {
                dayRadio.setChecked(true)
                dayCurrentCheck.setChecked(false)
                dayEdit.setDate(toQDate(fromFixed))
            }
            else -> {
                intervalRadio.setChecked(true)
                fromControl.loadBound(interval.from)
                toControl.loadBound(interval.to)
            }
        }
    }

    override fun reset() {
        syncingControls = true
        try {
            val now = LocalDate.now()
            emptyCheck.setChecked(false)
            invertedCheck.setChecked(false)
            multiModeCheck.setChecked(false)
            multiPanel.clearAll()

            quarterValue = quarterOf(now)
            quarterCurrentCheck.setChecked(false)
            monthValue = YearMonth.now()
            monthCurrentCheck.setChecked(true)
            monthRadio.setChecked(true)
            dayEdit.setDate(toQDate(now))
            dayCurrentCheck.setChecked(false)
            fromControl.applyAnchor(DateAnchor.MonthStart)
            toControl.applyAnchor(DateAnchor.Today)
        } finally {
            syncingControls = false
            refreshPeriodTexts()
        }
    }
}
