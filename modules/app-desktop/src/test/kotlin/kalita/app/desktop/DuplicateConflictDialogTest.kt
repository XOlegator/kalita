// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.qt.core.QMetaObject
import io.qt.core.QTimer
import io.qt.widgets.QApplication
import kalita.core.Account
import kalita.core.BudgetItem
import kalita.core.Dataset
import kalita.core.Dictionaries
import kalita.core.DuplicateAction
import kalita.core.DuplicateCandidate
import kalita.core.DuplicateFinding
import kalita.core.DuplicateOperation
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.EnrichField
import kalita.core.Operation
import kalita.core.OperationDraft
import kalita.core.OperationType
import kalita.core.ReceiptDuplicateCheck
import kalita.i18n.I18n
import kalita.presentation.Strings
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.math.BigDecimal
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The universal duplicate window's own flow under Qt's offscreen platform, driven the way
 * [ReconcileConfigDialogTest] drives its dialog: the steps a person would take run from inside the
 * window's event loop, one per timer tick, and the answers are read back from the session.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DuplicateConflictDialogTest {
    private val day = LocalDate.of(2026, 1, 5)
    private val draft = OperationDraft(day, BigDecimal("100.00"), 1, typeId = 2, accountFrom = 3, comment = "coffee")

    private fun row(
        id: Long,
        amount: String = "100.00",
        comment: String? = null,
    ) = Operation(id, day, BigDecimal(amount), 1, null, 2, comment = comment, accountFrom = 3)

    /** One draft against one journal row without its comment. */
    private fun singleSession() =
        DuplicateSession(
            listOf(DuplicateCandidate(Strings.INBOX_DRAFT, draft)),
            DuplicateReport(
                listOf(DuplicateFinding(listOf(0), listOf(DuplicateOperation(row(10), false, false)), BigDecimal.ZERO)),
                false,
            ),
            DuplicateSource.INBOX,
        )

    @BeforeAll
    fun qt() {
        QApplication.initialize(arrayOf("test", "-platform", "offscreen"))
    }

    @BeforeEach
    fun forceEnglish() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun resetLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @AfterAll
    fun done() {
        QApplication.shutdown()
    }

    /**
     * Runs [dialog]'s window, performing [steps] inside its event loop one timer tick after another.
     * A step that fails, or a window nobody closes, ends the run instead of hanging the suite.
     */
    private fun drive(
        dialog: DuplicateConflictDialog,
        vararg steps: () -> Unit,
    ): DuplicateConflictDialog.Result {
        val pending = ArrayDeque(steps.toList())
        var failure: Throwable? = null
        val timedOut = AtomicBoolean(false)
        val watchdog =
            QTimer().apply {
                setSingleShot(true)
                timeout.connect(
                    QMetaObject.Slot0 {
                        timedOut.set(true)
                        dialog.reject()
                    },
                )
                start(30_000)
            }
        val timer = QTimer()
        timer.timeout.connect(
            QMetaObject.Slot0 {
                val step = pending.removeFirstOrNull() ?: return@Slot0
                try {
                    step()
                } catch (t: Throwable) {
                    failure = t
                    dialog.reject()
                }
            },
        )
        timer.start(0)
        val result = dialog.run()
        timer.stop()
        watchdog.stop()
        failure?.let { throw it }
        timedOut.get() shouldBe false
        return result
    }

    @Test
    fun `nothing left to ask is applied at once, without opening the window`() {
        val session =
            DuplicateSession(
                listOf(DuplicateCandidate(Strings.INBOX_DRAFT, draft)),
                DuplicateReport(emptyList(), false),
                DuplicateSource.INBOX,
            )

        // No step at all: had the window opened, only the watchdog could have closed it.
        drive(DuplicateConflictDialog(null, Dataset(), session)) shouldBe DuplicateConflictDialog.Result.Applied
    }

    @Test
    fun `the cautious answer is the default and only the fields left ticked reach the plan`() {
        // A receipt's two lines (70 + 30) against a day's two rows (60 + 40) without comments: two
        // fields to fill in that read exactly alike — they must still be told apart by their box.
        val drafts =
            listOf(
                DuplicateCandidate("Операция 1", draft.copy(amount = BigDecimal("70"))),
                DuplicateCandidate("Операция 2", draft.copy(amount = BigDecimal("30"))),
            )
        val rows =
            listOf(
                DuplicateOperation(row(10, "60.00"), false, false),
                DuplicateOperation(row(11, "40.00"), false, false),
            )
        val session =
            DuplicateSession(
                drafts,
                DuplicateReport(listOf(DuplicateFinding(listOf(0, 1), rows, BigDecimal.ZERO)), false),
                DuplicateSource.RECEIPT,
            )
        val dialog = DuplicateConflictDialog(null, Dataset(), session)

        var keptRow: Long? = null
        val result =
            drive(
                dialog,
                {
                    dialog.progress.text() shouldBe ""
                    dialog.radios.map { it.second } shouldBe
                        listOf(
                            DuplicateAction.REPLACE,
                            DuplicateAction.KEEP_OLD,
                            DuplicateAction.KEEP_BOTH,
                            DuplicateAction.LATER,
                        )
                    dialog.radios.single { it.first.isChecked }.second shouldBe DuplicateAction.KEEP_OLD
                    dialog.checks.map { it.first.text() } shouldBe listOf("Comment: coffee", "Comment: coffee")
                    // The person wants only one of the two rows filled in.
                    dialog.checks[0].first.setChecked(false)
                    keptRow =
                        dialog.checks
                            .single { it.first.isChecked }
                            .second.rowId
                    dialog.okButton.click()
                },
            )

        result shouldBe DuplicateConflictDialog.Result.Applied
        val plan = session.plan()
        plan.inserts shouldBe emptySet()
        plan.softDeletes shouldBe emptySet()
        plan.updates.keys shouldBe setOf(checkNotNull(keptRow))
        plan.updates.getValue(checkNotNull(keptRow)) shouldBe mapOf(EnrichField.COMMENT to "coffee")
    }

    @Test
    fun `later and cancel both step back without an answer`() {
        val later = DuplicateConflictDialog(null, Dataset(), singleSession())
        drive(later, { later.laterButton.click() }) shouldBe DuplicateConflictDialog.Result.Later

        val cancelled = DuplicateConflictDialog(null, Dataset(), singleSession())
        drive(cancelled, { cancelled.reject() }) shouldBe DuplicateConflictDialog.Result.Cancelled
    }

    @Test
    fun `every question is asked in turn and the answers end up in one plan`() {
        val drafts =
            listOf(
                DuplicateCandidate("Черновик 1", draft),
                DuplicateCandidate("Черновик 2", draft.copy(amount = BigDecimal("50"))),
            )
        val report =
            DuplicateReport(
                listOf(
                    DuplicateFinding(listOf(0), listOf(DuplicateOperation(row(10), false, false)), BigDecimal.ZERO),
                    DuplicateFinding(
                        listOf(1),
                        listOf(DuplicateOperation(row(11, "50.00"), false, false)),
                        BigDecimal.ZERO,
                    ),
                ),
                false,
            )
        val session = DuplicateSession(drafts, report, DuplicateSource.INBOX)
        val dialog = DuplicateConflictDialog(null, Dataset(), session)
        val asked = ArrayList<String>()

        val result =
            drive(
                dialog,
                {
                    asked += dialog.progress.text()
                    dialog.radios
                        .single { it.second == DuplicateAction.KEEP_OLD }
                        .first
                        .click()
                    dialog.okButton.click()
                },
                {
                    asked += dialog.progress.text()
                    dialog.radios
                        .single { it.second == DuplicateAction.REPLACE }
                        .first
                        .click()
                    dialog.okButton.click()
                },
            )

        result shouldBe DuplicateConflictDialog.Result.Applied
        asked shouldBe listOf("Question 1 of 2", "Question 2 of 2")
        session.plan() shouldBe
            DuplicatePlan(
                inserts = setOf(1),
                softDeletes = setOf(11L),
                updates = mapOf(10L to mapOf(EnrichField.COMMENT to "coffee")),
            )
    }

    @Test
    fun `expanding a single sparse journal row into receipt lines defaults to replace`() {
        val drafts =
            listOf(
                DuplicateCandidate("Операция 1", draft.copy(amount = BigDecimal("70"))),
                DuplicateCandidate("Операция 2", draft.copy(amount = BigDecimal("30"))),
            )
        val rows = listOf(DuplicateOperation(row(10, "100.00"), false, false))
        val session =
            DuplicateSession(
                drafts,
                DuplicateReport(listOf(DuplicateFinding(listOf(0, 1), rows, BigDecimal.ZERO)), false),
                DuplicateSource.RECEIPT,
            )
        val dialog = DuplicateConflictDialog(null, Dataset(), session)
        val result =
            drive(
                dialog,
                {
                    dialog.radios.single { it.first.isChecked }.second shouldBe DuplicateAction.REPLACE
                    dialog.okButton.click()
                },
            )
        result shouldBe DuplicateConflictDialog.Result.Applied
        session.plan() shouldBe DuplicatePlan(inserts = setOf(0, 1), softDeletes = setOf(10L))
    }

    @Test
    fun `receipt duplicates box stays hidden when clean and renders repeat and expand rows`() {
        val ds =
            Dataset(
                operations =
                    listOf(
                        row(101, "40.00").copy(comment = "UNIVEREXPORT: a"),
                        row(102, "60.00").copy(comment = "UNIVEREXPORT: b"),
                        row(46408, "100.00").copy(budgetItemId = 10L),
                    ),
                dictionaries =
                    Dictionaries(
                        operationTypes = listOf(OperationType(2, "Расход", null, -1)),
                        accounts = listOf(Account(3, "Муж")),
                        budgetItems = listOf(BudgetItem(10L, null, "Молочные продукты", null)),
                    ),
            )
        val drafts =
            listOf(
                DuplicateCandidate("Операция 1", draft.copy(amount = BigDecimal("70"), accountFrom = 3)),
                DuplicateCandidate("Операция 2", draft.copy(amount = BigDecimal("30"), accountFrom = 3)),
            )
        val box = ReceiptDuplicatesBox()
        box.render(ds, ReceiptDuplicateCheck.check(ds, emptyList()), receiptLineCount = 2)
        box.widget.isHidden shouldBe true

        val report = ReceiptDuplicateCheck.check(ds, drafts)
        box.render(ds, report, receiptLineCount = 2)
        box.widget.isHidden shouldBe false
        val labels = box.renderedTexts()
        labels.size shouldBe 2
        labels[0].contains(Strings.DUPLICATES_REPEAT_LABEL) shouldBe true
        labels[0].contains("receipt already entered by line items, saving again is not recommended.") shouldBe true
        labels[1].contains(Strings.DUPLICATES_EXPAND_LABEL) shouldBe true
        labels[1].contains("entry #46408") shouldBe true
        labels[1].contains("will be expanded into individual lines of this receipt.") shouldBe true
    }
}

class DuplicateScanPeriodTest {
    @Test
    fun `the journal check opens on the last month by the calendar, whatever the day of month`() {
        initialScanPeriod(LocalDate.of(2026, 11, 29)).start shouldBe LocalDate.of(2026, 10, 29)
        // The 30th and 31st of a day the previous month does not have — never an invalid date.
        initialScanPeriod(LocalDate.of(2026, 3, 31)).start shouldBe LocalDate.of(2026, 2, 28)
        initialScanPeriod(LocalDate.of(2024, 3, 31)).start shouldBe LocalDate.of(2024, 2, 29)
        initialScanPeriod(LocalDate.of(2027, 5, 31)).start shouldBe LocalDate.of(2027, 4, 30)
        initialScanPeriod(LocalDate.of(2026, 12, 31)) shouldBe (LocalDate.of(2026, 11, 30)..LocalDate.of(2026, 12, 31))
    }
}
