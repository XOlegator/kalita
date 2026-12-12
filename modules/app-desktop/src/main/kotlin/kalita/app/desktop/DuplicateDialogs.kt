// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QDate
import io.qt.core.QMetaObject
import io.qt.core.Qt
import io.qt.widgets.QCheckBox
import io.qt.widgets.QDateEdit
import io.qt.widgets.QDialog
import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QDoubleSpinBox
import io.qt.widgets.QFormLayout
import io.qt.widgets.QGroupBox
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QLayout
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QRadioButton
import io.qt.widgets.QScrollArea
import io.qt.widgets.QSpinBox
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.DuplicateAction
import kalita.core.DuplicateCheckMode
import kalita.core.DuplicateCheckOptions
import kalita.core.DuplicateFinding
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.EnrichChange
import kalita.presentation.DuplicateStrings
import kalita.presentation.DuplicateTexts
import kalita.presentation.Strings
import java.math.BigDecimal
import java.time.LocalDate

/**
 * The universal duplicate-resolution window (dev_plan.md «Контроль дублей»): one question per
 * finding — which journal rows look like the draft, and what to do about it. Every answer goes
 * into [DuplicateSession]; when nothing is left the caller reads [DuplicateSession.plan] and
 * writes everything as one change set.
 */
internal class DuplicateConflictDialog(
    parent: QWidget?,
    private val dataset: kalita.core.Dataset,
    private val session: DuplicateSession,
) : QDialog(parent) {
    enum class Result { Applied, Later, Cancelled }

    private var outcome = Result.Cancelled
    private val info = QLabel()
    private val actionsLayout = QVBoxLayout()
    private val enrichHint = QLabel(Strings.DUPLICATES_ENRICH)
    private val enrichLayout = QVBoxLayout()

    // What the window shows for the current question — left open for its test to drive it like a person would.
    internal val progress = QLabel()
    internal val okButton = QPushButton(Strings.APPLY)
    internal val laterButton = QPushButton(Strings.RECEIPT_LATER)
    internal var radios = emptyList<Pair<QRadioButton, DuplicateAction>>()
        private set
    internal var checks = emptyList<Pair<QCheckBox, EnrichChange>>()
        private set
    private var current: DuplicateFinding? = null

    init {
        setWindowTitle(Strings.DUPLICATES_TITLE)
        resize(CONFLICT_DIALOG_WIDTH, CONFLICT_DIALOG_HEIGHT)
        val layout = QVBoxLayout(this)
        // Everything the person reads sits in one scroll area, so a long group of rows or many
        // fields to fill in never pushes the buttons off the screen.
        val content = QWidget()
        val body = QVBoxLayout(content)
        body.addWidget(progress)
        info.setWordWrap(true)
        info.setTextFormat(Qt.TextFormat.PlainText)
        body.addWidget(info)
        body.addWidget(QLabel(Strings.DUPLICATES_QUESTION))
        body.addLayout(actionsLayout)
        enrichHint.setWordWrap(true)
        body.addWidget(enrichHint)
        body.addLayout(enrichLayout)
        body.addStretch(1)
        val scroll = QScrollArea()
        scroll.setWidgetResizable(true)
        scroll.setWidget(content)
        layout.addWidget(scroll, 1)
        okButton.setDefault(true)
        okButton.clicked.connect(QMetaObject.Slot1<Boolean> { onOk() })
        laterButton.clicked.connect(
            QMetaObject.Slot1<Boolean> {
                outcome = Result.Later
                accept()
            },
        )
        val cancel = QPushButton(Strings.CANCEL)
        cancel.clicked.connect(
            QMetaObject.Slot1<Boolean> {
                outcome = Result.Cancelled
                accept()
            },
        )
        val buttons = QHBoxLayout()
        buttons.addWidget(okButton)
        buttons.addWidget(laterButton)
        buttons.addStretch(1)
        buttons.addWidget(cancel)
        layout.addLayout(buttons)
    }

    /**
     * Shows the findings one by one; [Result.Applied] means every answer is in [session] — also
     * when there was nothing left to ask, in which case the window never opens.
     */
    fun run(): Result {
        if (!prepare()) return Result.Applied
        exec()
        return outcome
    }

    /** Lays the first finding out without running the window; `false` when there is nothing to ask. */
    internal fun prepare(): Boolean {
        val first = session.next() ?: return false
        showFinding(first)
        return true
    }

    private fun showFinding(finding: DuplicateFinding?) {
        if (finding == null) {
            outcome = Result.Applied
            accept()
            return
        }
        current = finding
        progress.setText(
            if (session.total >
                1
            ) {
                DuplicateStrings.duplicatesProgress(session.number, session.total)
            } else {
                ""
            },
        )
        progress.setVisible(session.total > 1)
        info.setText(DuplicateTexts.finding(dataset, session.candidates, finding))
        val actions = session.actions(finding).filterNot { it == DuplicateAction.DISCARD }
        clearLayout(actionsLayout)
        // «Оставить и дополнить» is the cautious answer for repeats; expanding one sparse row into
        // a receipt's lines defaults to «Заменить» (so the sparse row is replaced by the breakdown).
        val expandReceipt =
            session.source == DuplicateSource.RECEIPT &&
                finding.rows.size == 1 &&
                finding.candidates.size > 1
        val default =
            when {
                expandReceipt -> actions.firstOrNull { it == DuplicateAction.REPLACE }
                else -> actions.firstOrNull { it == DuplicateAction.KEEP_OLD }
            } ?: actions.firstOrNull { it == DuplicateAction.KEEP_BOTH }
                ?: actions.firstOrNull()
        radios =
            actions.map { action ->
                QRadioButton(DuplicateStrings.duplicateActionLabel(action)).also { radio ->
                    radio.setChecked(action == default)
                    actionsLayout.addWidget(radio)
                } to action
            }
        // Each box keeps its own change: two rows may well take the same text and must still be ticked apart.
        checks =
            session.changes(finding).map { change ->
                QCheckBox(DuplicateTexts.change(dataset, change)).also { check ->
                    check.setChecked(change.suggested)
                    enrichLayout.addWidget(check)
                } to change
            }
        enrichHint.setVisible(checks.isNotEmpty())
        laterButton.setVisible(actions.contains(DuplicateAction.LATER))
    }

    private fun onOk() {
        val finding = current ?: return
        val action = radios.firstOrNull { it.first.isChecked }?.second ?: return
        session.decide(finding, action, checks.filter { it.first.isChecked }.map { it.second })
        showFinding(session.next())
    }

    private fun clearLayout(layout: QLayout) {
        while (layout.count() > 0) {
            val item = layout.takeAt(0)
            // Hidden widgets are skipped by the layout; the dialog's own lifetime frees them.
            item?.widget()?.setVisible(false)
        }
    }
}

/** The period the journal check opens on: the last month by the calendar, whatever today's day of month is. */
internal fun initialScanPeriod(today: LocalDate): ClosedRange<LocalDate> = today.minusMonths(1)..today

/** The «Контроль дублей…» settings: the check mode and how far amounts and dates may drift. */
internal class DuplicateSettingsDialog(
    private val controller: AppController,
    parent: QWidget?,
) : QDialog(parent) {
    private val onSave = QRadioButton(Strings.DUPLICATES_MODE_ON_SAVE)
    private val manual = QRadioButton(Strings.DUPLICATES_MODE_MANUAL)
    private val tolerance = QDoubleSpinBox()
    private val days = QSpinBox()

    init {
        setWindowTitle(Strings.DUPLICATES_TITLE)
        resize(SETTINGS_DIALOG_WIDTH, SETTINGS_DIALOG_HEIGHT)
        val options = controller.duplicateOptions()
        val layout = QVBoxLayout(this)
        val form = QFormLayout()
        form.addRow(QLabel(Strings.DUPLICATES_MODE))
        (if (options.mode == DuplicateCheckMode.ON_SAVE) onSave else manual).setChecked(true)
        form.addRow(onSave)
        form.addRow(manual)
        tolerance.setDecimals(2)
        tolerance.setRange(
            0.0,
            kalita.core.DuplicateSearch.MAX_AMOUNT_TOLERANCE
                .toDouble(),
        )
        tolerance.setSingleStep(1.0)
        tolerance.setValue(options.amountTolerance.toDouble())
        form.addRow(Strings.DUPLICATES_TOLERANCE, tolerance)
        days.setRange(0, MAX_DAYS_WINDOW)
        days.setValue(options.daysWindow)
        form.addRow(Strings.DUPLICATES_DAYS, days)
        layout.addLayout(form)
        layout.addStretch(1)
        val buttons =
            QDialogButtonBox(
                QDialogButtonBox.StandardButtons(
                    QDialogButtonBox.StandardButton.Ok,
                    QDialogButtonBox.StandardButton.Cancel,
                ),
            )
        buttons.button(QDialogButtonBox.StandardButton.Cancel)?.setText(Strings.CANCEL)
        buttons.accepted.connect(this::accept)
        buttons.rejected.connect(this::reject)
        layout.addWidget(buttons)
    }

    override fun accept() {
        val mode = if (onSave.isChecked) DuplicateCheckMode.ON_SAVE else DuplicateCheckMode.MANUAL
        controller.setDuplicateOptions(DuplicateCheckOptions(mode, BigDecimal.valueOf(tolerance.value()), days.value()))
        super.accept()
    }
}

/** «Проверить дубли за период…»: a period, then the journal rows that look like one purchase entered twice. */
internal class DuplicateScanDialog(
    private val controller: AppController,
    parent: QWidget?,
) : QDialog(parent) {
    private val from = QDateEdit()
    private val to = QDateEdit()
    private val status = QLabel()
    private val results = QVBoxLayout()
    private val resultsWidget = QWidget()

    /** One box per group of look-alike rows; «Оставить» hides a box and the count line follows. */
    private val boxes = ArrayList<QGroupBox>()
    private var truncated = false

    init {
        setWindowTitle(Strings.DUPLICATES_SCAN_MENU.removeSuffix("…"))
        resize(SCAN_DIALOG_WIDTH, SCAN_DIALOG_HEIGHT)
        // The last month by the calendar, not «this day of the previous one»: on the 29th–31st that
        // would name a day the previous month does not have.
        val initial = initialScanPeriod(LocalDate.now())
        from.setCalendarPopup(true)
        from.setDate(QDate(initial.start.year, initial.start.monthValue, initial.start.dayOfMonth))
        to.setCalendarPopup(true)
        to.setDate(QDate(initial.endInclusive.year, initial.endInclusive.monthValue, initial.endInclusive.dayOfMonth))
        val period = QHBoxLayout()
        period.addWidget(QLabel(Strings.DUPLICATES_PERIOD))
        period.addWidget(from)
        period.addWidget(QLabel("—"))
        period.addWidget(to)
        val scan = QPushButton(Strings.DUPLICATES_SCAN)
        scan.clicked.connect(QMetaObject.Slot1<Boolean> { doScan() })
        period.addWidget(scan)
        period.addStretch(1)
        val outer = QVBoxLayout(this)
        outer.addLayout(period)
        status.setWordWrap(true)
        outer.addWidget(status)
        resultsWidget.setLayout(results)
        val scroll = QScrollArea()
        scroll.setWidgetResizable(true)
        scroll.setWidget(resultsWidget)
        outer.addWidget(scroll, 1)
        doScan()
    }

    private fun doScan() {
        val f = from.date().let { LocalDate.of(it.year(), it.month(), it.day()) }
        val t = to.date().let { LocalDate.of(it.year(), it.month(), it.day()) }
        clearLayout(results)
        boxes.clear()
        if (f.isAfter(t)) {
            status.setText(Strings.DUPLICATES_PERIOD_REVERSED)
            return
        }
        val scan = runScan(f, t) ?: return
        truncated = scan.truncated
        val dataset = controller.currentDatabase()
        if (!scan.clean && dataset != null) {
            scan.groups.forEach { addGroupBox(dataset, it) }
            results.addStretch(1)
        }
        updateStatus()
    }

    private fun runScan(
        f: LocalDate,
        t: LocalDate,
    ): kalita.core.DuplicateScan? =
        try {
            controller.scanDuplicates(f, t)
        } catch (e: IllegalArgumentException) {
            status.setText(e.message ?: e.toString())
            null
        } catch (e: IllegalStateException) {
            status.setText(e.message ?: e.toString())
            null
        }

    private fun addGroupBox(
        dataset: kalita.core.Dataset,
        group: kalita.core.DuplicateGroup,
    ) {
        val firstDate =
            group.rows
                .firstOrNull()
                ?.date
                ?.let(kalita.presentation.Formatter::date) ?: "—"
        val lastDate =
            group.rows
                .lastOrNull()
                ?.date
                ?.let(kalita.presentation.Formatter::date)
                .orEmpty()
        val box = QGroupBox("$firstDate — $lastDate")
        val layout = QVBoxLayout(box)
        for (row in group.rows) {
            val suffix = if (row.id in group.suggested) "  ← ${Strings.DUPLICATES_LESS_DETAIL}" else ""
            val label = QLabel(DuplicateTexts.row(dataset, kalita.core.DuplicateOperation(row, false, false)) + suffix)
            label.setWordWrap(true)
            layout.addWidget(label)
        }
        for (link in group.links) {
            layout.addWidget(
                QLabel(
                    "  " + link.right.joinToString(" + ", "#${link.left} = ") { "#$it" } +
                        " · " + DuplicateStrings.duplicateDiff(link.difference),
                ),
            )
        }
        val buttons = QHBoxLayout()
        val suggested = group.suggested.toList().sorted()
        if (suggested.isNotEmpty()) {
            val delete = QPushButton(DuplicateStrings.duplicatesDeleteSuggested(suggested))
            delete.clicked.connect(QMetaObject.Slot1<Boolean> { confirmDeleteSuggested(suggested) })
            buttons.addWidget(delete)
        }
        val keep = QPushButton(Strings.DUPLICATES_KEEP)
        keep.clicked.connect(
            QMetaObject.Slot1<Boolean> {
                box.setVisible(false)
                updateStatus()
            },
        )
        buttons.addWidget(keep)
        buttons.addStretch(1)
        layout.addLayout(buttons)
        results.addWidget(box)
        boxes += box
    }

    private fun confirmDeleteSuggested(suggested: List<Long>) {
        if (QMessageBox.question(
                this,
                Strings.DUPLICATES_TITLE,
                DuplicateStrings.duplicatesDeleteSuggested(suggested) + "?",
            ) == QMessageBox.StandardButton.Yes
        ) {
            val result = controller.softDeleteOperations(suggested)
            if (result is kalita.storage.api.SubmitResult.Failed) {
                QMessageBox.warning(this, Strings.DUPLICATES_TITLE, result.reason)
            }
            doScan()
        }
    }

    private fun updateStatus() {
        val left = boxes.count { !it.isHidden }
        val text =
            when {
                left > 0 -> DuplicateStrings.duplicatesFound(left)
                boxes.isEmpty() -> Strings.DUPLICATES_NONE
                else -> Strings.DUPLICATES_ALL_REVIEWED
            }
        status.setText(text + if (truncated) " " + Strings.DUPLICATES_TRUNCATED else "")
    }

    private fun clearLayout(layout: QLayout) {
        while (layout.count() > 0) {
            val item = layout.takeAt(0)
            // Hidden widgets are skipped by the layout; the dialog's own lifetime frees them.
            item?.widget()?.setVisible(false)
        }
    }
}

private const val CONFLICT_DIALOG_WIDTH = 780
private const val CONFLICT_DIALOG_HEIGHT = 480
private const val SETTINGS_DIALOG_WIDTH = 480
private const val SETTINGS_DIALOG_HEIGHT = 240
private const val MAX_DAYS_WINDOW = 31
private const val SCAN_DIALOG_WIDTH = 860
private const val SCAN_DIALOG_HEIGHT = 620
