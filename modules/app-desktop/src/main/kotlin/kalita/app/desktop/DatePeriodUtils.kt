// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QDate
import io.qt.core.QMetaObject
import io.qt.widgets.QComboBox
import io.qt.widgets.QDateEdit
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QListWidget
import io.qt.widgets.QToolButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.DateAnchor
import kalita.core.DateBound
import kalita.core.DateInterval
import kalita.i18n.I18n
import kalita.presentation.AppStrings
import kalita.presentation.Formatter
import kalita.presentation.Strings
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters

internal fun localizedMonthName(monthValue: Int): String {
    val locale = I18n.currentLocale
    return Month.of(monthValue).getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { ch ->
        if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
    }
}

internal fun intervalPresets(): List<Pair<DateAnchor, String>> =
    listOf(
        DateAnchor.Today to Strings.DATE_ANCHOR_TODAY,
        DateAnchor.YearStart to Strings.DATE_ANCHOR_YEAR_START,
        DateAnchor.QuarterStart to Strings.DATE_ANCHOR_QUARTER_START,
        DateAnchor.MonthStart to Strings.DATE_ANCHOR_MONTH_START,
        DateAnchor.WeekStart to Strings.DATE_ANCHOR_WEEK_START,
    )

internal const val QUARTERS_PER_YEAR = 4
internal const val MONTHS_PER_QUARTER = 3
internal const val DATE_DISPLAY_FORMAT = "dd.MM.yyyy"
private const val MULTI_LIST_MIN_WIDTH = 200

internal fun toQDate(date: LocalDate): QDate = QDate(date.year, date.monthValue, date.dayOfMonth)

internal fun fromQDate(qd: QDate): LocalDate = LocalDate.of(qd.year(), qd.month(), qd.day())

internal fun quarterOf(date: LocalDate): Pair<Int, Int> = date.year to ((date.monthValue - 1) / MONTHS_PER_QUARTER + 1)

internal fun stepQuarter(
    year: Int,
    quarter: Int,
    delta: Int,
): Pair<Int, Int> {
    val total = year * QUARTERS_PER_YEAR + (quarter - 1) + delta
    val newYear = Math.floorDiv(total, QUARTERS_PER_YEAR)
    val newQuarter = Math.floorMod(total, QUARTERS_PER_YEAR) + 1
    return newYear to newQuarter
}

internal fun formatIntervalLabel(
    interval: DateInterval,
    today: LocalDate = LocalDate.now(),
): String {
    val from = interval.from?.resolve(today)?.let(Formatter::date) ?: "…"
    val to = interval.to?.resolve(today)?.let(Formatter::date) ?: "…"
    return "$from — $to"
}

internal fun matchFixedQuarter(
    from: LocalDate?,
    to: LocalDate?,
): Pair<Int, Int>? {
    if (from == null || to == null || from.dayOfMonth != 1) return null
    val isQuarterStart = from.monthValue in listOf(1, 4, 7, 10)
    val expectedEnd = from.plusMonths(MONTHS_PER_QUARTER - 1L).with(TemporalAdjusters.lastDayOfMonth())
    return if (isQuarterStart && to == expectedEnd) {
        from.year to ((from.monthValue - 1) / MONTHS_PER_QUARTER + 1)
    } else {
        null
    }
}

internal fun matchFixedMonth(
    from: LocalDate?,
    to: LocalDate?,
): YearMonth? {
    if (from == null || to == null || from.dayOfMonth != 1) return null
    val expectedEnd = from.with(TemporalAdjusters.lastDayOfMonth())
    return if (to == expectedEnd) YearMonth.of(from.year, from.monthValue) else null
}

/** Pairs a [QDateEdit] with the 5 relative preset shortcuts («Сегодня», «Начало года», …). */
internal class IntervalBoundControl(
    defaultAnchor: DateAnchor,
    onTouched: () -> Unit,
) {
    val dateEdit = QDateEdit()
    val presetCombo = QComboBox()
    var relativeAnchor: DateAnchor? = defaultAnchor
        private set
    private var updating = false

    private val presets = intervalPresets()

    init {
        dateEdit.setCalendarPopup(true)
        dateEdit.setDisplayFormat(DATE_DISPLAY_FORMAT)
        for ((_, label) in presets) presetCombo.addItem(label)
        dateEdit.dateChanged.connect(
            QMetaObject.Slot1<QDate> {
                if (!updating) {
                    relativeAnchor = null
                    updating = true
                    presetCombo.setCurrentIndex(-1)
                    updating = false
                    onTouched()
                }
            },
        )
        presetCombo.currentIndexChanged.connect(
            QMetaObject.Slot1<Int> { index ->
                if (!updating && index in presets.indices) {
                    applyAnchor(presets[index].first)
                    onTouched()
                }
            },
        )
        applyAnchor(defaultAnchor)
    }

    fun applyAnchor(anchor: DateAnchor) {
        updating = true
        relativeAnchor = anchor
        presetCombo.setCurrentIndex(presets.indexOfFirst { it.first == anchor })
        dateEdit.setDate(toQDate(anchor.resolve(LocalDate.now())))
        updating = false
    }

    fun loadBound(bound: DateBound?) {
        updating = true
        when (bound) {
            is DateBound.Relative -> {
                relativeAnchor = bound.anchor
                presetCombo.setCurrentIndex(presets.indexOfFirst { it.first == bound.anchor })
                dateEdit.setDate(toQDate(bound.anchor.resolve(LocalDate.now())))
            }
            is DateBound.Fixed -> {
                relativeAnchor = null
                presetCombo.setCurrentIndex(-1)
                dateEdit.setDate(toQDate(bound.date))
            }
            null -> {
                relativeAnchor = null
                presetCombo.setCurrentIndex(-1)
            }
        }
        updating = false
    }

    fun toBound(): DateBound =
        relativeAnchor?.let { DateBound.Relative(it) } ?: DateBound.Fixed(fromQDate(dateEdit.date()))
}

/** Right-hand «Интервальные периоды» list + `>` / `<` transfer buttons. */
internal class MultiIntervalPanel(
    onRequestActiveInterval: () -> DateInterval,
) : QWidget() {
    val list = QListWidget()
    private val items = mutableListOf<DateInterval>()
    internal val addBtn =
        QToolButton().apply {
            setText(">")
            setToolTip(AppStrings.DATE_ADD_INTERVAL_TIP)
            clicked.connect(QMetaObject.Slot1<Boolean> { add(onRequestActiveInterval()) })
        }
    internal val removeBtn =
        QToolButton().apply {
            setText("<")
            setToolTip(AppStrings.DATE_REMOVE_INTERVAL_TIP)
            clicked.connect(QMetaObject.Slot1<Boolean> { removeSelected() })
        }

    init {
        val layout = QHBoxLayout(this)
        layout.setContentsMargins(0, 0, 0, 0)
        val transferCol = QVBoxLayout()
        transferCol.addStretch()
        transferCol.addWidget(addBtn)
        transferCol.addWidget(removeBtn)
        transferCol.addStretch()
        layout.addLayout(transferCol)
        list.setMinimumWidth(MULTI_LIST_MIN_WIDTH)
        layout.addWidget(list, 1)
        setVisible(false)
    }

    fun add(interval: DateInterval) {
        items.add(interval)
        list.addItem(formatIntervalLabel(interval))
    }

    fun removeSelected() {
        val row = list.currentRow()
        if (row in items.indices) {
            items.removeAt(row)
            list.takeItem(row)
        }
    }

    fun clearAll() {
        items.clear()
        list.clear()
    }

    fun currentIntervals(): List<DateInterval> = items.toList()
}
