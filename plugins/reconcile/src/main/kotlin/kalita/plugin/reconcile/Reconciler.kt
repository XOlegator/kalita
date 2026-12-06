// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.reconcile

import kalita.core.Dataset
import kalita.core.Operation
import kalita.core.OperationDraft
import kalita.core.OperationKind
import kalita.core.RateService
import kalita.plugin.api.BankTransaction
import kalita.plugin.api.Categorizer
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Tunables of dev_plan.md §11.3 step 1. A receipt is usually entered on the day of purchase while
 * the card posts it later, so the window reaches further back than forward: a journal row dated
 * up to [daysBefore] before the bank's value date, or up to [daysAfter] after it, is a candidate.
 */
data class ReconcileConfig(
    val daysBefore: Int = 5,
    val daysAfter: Int = 2,
    /** Largest group of journal rows tried for a [Proposal.Sum] (an itemized receipt rarely has more). */
    val maxGroupSize: Int = 8,
    /** Candidate rows per date considered for a group — subset search is exponential past this. */
    val maxGroupCandidates: Int = 24,
    /**
     * §11.3 step 4: a journal row in another currency than the statement still matches by
     * amount if its value converted at the journal's rates on its date is within this fraction
     * of the bank amount (0.01 = 1 %). Negative disables the cross-currency match.
     */
    val rateTolerance: Double = 0.01,
    /**
     * Absolute amount difference that still counts as the same purchase, in currency units
     * (a shop forgiving small change, kopecks lost in conversion) — widens the exact match, the
     * group sums and the «similar elsewhere» rows alike.
     */
    val amountTolerance: BigDecimal = BigDecimal.ZERO,
)

/** What the reconciler proposes for one not-yet-linked bank transaction (dev_plan.md §11.3, §11.4). */
sealed interface Proposal {
    val transaction: BankTransaction

    /**
     * One journal row with the same amount in the window; [alternatives] are the other equal-amount
     * rows further off by date.
     */
    data class Exact(
        override val transaction: BankTransaction,
        val operation: Operation,
        val alternatives: List<Operation>,
    ) : Proposal

    /** Several rows of one day adding up to the bank amount — a receipt split by budget item. */
    data class Sum(
        override val transaction: BankTransaction,
        val operations: List<Operation>,
    ) : Proposal

    /**
     * Nothing matched on the mapped account: [draft] is the new operation to create (dated by the
     * bank, categorized from history). [similarElsewhere] are unmatched rows with the same
     * amount in the window **on another account** — most likely the same purchase entered with
     * the wrong «Счёт-Откуда» by hand; the user may move one instead of creating a duplicate.
     */
    data class New(
        override val transaction: BankTransaction,
        val draft: OperationDraft,
        val similarElsewhere: List<Operation>,
    ) : Proposal
}

data class ReconciliationReport(
    val proposals: List<Proposal>,
    /** Journal rows on the mapped account inside the statement's period that no bank line claimed (§11.3 step 6). */
    val notInBank: List<Operation>,
    val skippedAlreadyLinked: Int,
    val skippedPending: Int,
    val period: ClosedRange<LocalDate>?,
) {
    val exact: List<Proposal.Exact> get() = proposals.filterIsInstance<Proposal.Exact>()
    val sums: List<Proposal.Sum> get() = proposals.filterIsInstance<Proposal.Sum>()
    val new: List<Proposal.New> get() = proposals.filterIsInstance<Proposal.New>()
}

/**
 * dev_plan.md §11.3 over an in-memory [Dataset]. Pure: reads the journal, never writes it (FR-B4);
 * the shell turns the user's decisions into one change set afterwards ([ReconcileWriter]).
 *
 * Greedy in statement order, oldest first: a journal row claimed by one bank line (exact or as
 * part of a group) is not offered to the next one, so two identical bank lines (two coffees)
 * take two different journal rows rather than both pointing at the first.
 */
class Reconciler(
    private val dataset: Dataset,
    private val config: ReconcileConfig = ReconcileConfig(),
    private val categorizer: Categorizer? = null,
) {
    private val rates = RateService.of(dataset)

    suspend fun reconcile(
        transactions: List<BankTransaction>,
        accountId: Long,
        currencyId: Long,
        alreadyLinkedTransactions: Set<String>,
        alreadyLinkedRows: Set<Long>,
    ): ReconciliationReport {
        val posted = transactions.filter { it.status == BankTransaction.Status.Posted }
        val skippedPending = transactions.size - posted.size
        val fresh =
            posted
                .filter { it.key !in alreadyLinkedTransactions }
                .sortedWith(compareBy({ it.postedAt }, { it.externalId }))
        val skippedLinked = posted.size - fresh.size

        val consumed = HashSet<Long>(alreadyLinkedRows)
        val proposals = fresh.map { resolveTransaction(it, accountId, currencyId, consumed) }
        val period =
            posted.takeIf { it.isNotEmpty() }?.let { txs ->
                txs.minOf { it.postedAt }..txs.maxOf { it.postedAt }
            }
        val notInBank = computeNotInBank(period, accountId, currencyId, consumed)
        return ReconciliationReport(proposals, notInBank, skippedLinked, skippedPending, period)
    }

    private suspend fun resolveTransaction(
        tx: BankTransaction,
        accountId: Long,
        currencyId: Long,
        consumed: MutableSet<Long>,
    ): Proposal {
        val side = sideOf(tx)
        val window = windowOf(tx.postedAt)
        val amount = tx.amount.abs()
        val scope = MatchScope(accountId, currencyId, window, consumed)
        val onAccount = candidates(side, accountId, currencyId, window, consumed)
        val exact = findExactMatches(tx, side, onAccount, scope, amount)
        val group = if (exact.isEmpty()) findGroup(onAccount, amount) else null
        return when {
            exact.isNotEmpty() -> {
                consumed += exact[0].id
                Proposal.Exact(tx, exact[0], exact.drop(1))
            }
            group != null -> {
                consumed += group.map { it.id }
                Proposal.Sum(tx, group)
            }
            else -> {
                val elsewhere = findElsewhere(side, scope, amount, tx.postedAt)
                Proposal.New(tx, draftFor(tx, side, accountId, currencyId), elsewhere)
            }
        }
    }

    private fun findExactMatches(
        tx: BankTransaction,
        side: Side,
        onAccount: List<Operation>,
        scope: MatchScope,
        amount: BigDecimal,
    ): List<Operation> {
        val sameCurrency =
            onAccount
                .filter { sameAmount(it, amount, config.amountTolerance) }
                .sortedWith(nearest(tx.postedAt))
        // Same-currency rows always rank above converted ones:
        // an equal amount is a firmer match than a rate guess.
        val foreign =
            foreignCandidates(side, scope.accountId, scope.currencyId, scope.window, scope.consumed)
                .filter { matchesByRate(it, rates, config.rateTolerance, scope.currencyId, amount) }
                .sortedWith(nearest(tx.postedAt))
        return sameCurrency + foreign
    }

    private fun findElsewhere(
        side: Side,
        scope: MatchScope,
        amount: BigDecimal,
        postedAt: LocalDate,
    ): List<Operation> =
        dataset.operations
            .asSequence()
            .filter { op ->
                !op.deleted &&
                    op.id !in scope.consumed &&
                    op.currencyId == scope.currencyId &&
                    op.date?.let { it in scope.window } == true
            }.filter { op ->
                dataset.operationType(op.typeId)?.kind == side.kind && accountOnSide(op, side) != scope.accountId
            }.filter { sameAmount(it, amount, config.amountTolerance) }
            .sortedWith(nearest(postedAt))
            .toList()

    private fun computeNotInBank(
        period: ClosedRange<LocalDate>?,
        accountId: Long,
        currencyId: Long,
        consumed: Set<Long>,
    ): List<Operation> {
        if (period == null) return emptyList()
        val wide =
            period.start.minusDays(config.daysBefore.toLong())..period.endInclusive.plusDays(config.daysAfter.toLong())
        return dataset.operations
            .asSequence()
            .filter { op ->
                !op.deleted &&
                    op.id !in consumed &&
                    op.currencyId == currencyId &&
                    op.date?.let { it in wide } == true
            }.filter { it.accountFrom == accountId || it.accountTo == accountId }
            .filter { dataset.operationType(it.typeId)?.kind != null }
            .sortedBy { it.date }
            .toList()
    }

    private fun windowOf(posted: LocalDate) =
        posted.minusDays(config.daysBefore.toLong())..posted.plusDays(config.daysAfter.toLong())

    private fun candidates(
        side: Side,
        accountId: Long,
        currencyId: Long,
        window: ClosedRange<LocalDate>,
        consumed: Set<Long>,
    ): List<Operation> =
        dataset.operations.filter { op ->
            !op.deleted &&
                op.id !in consumed &&
                op.currencyId == currencyId &&
                op.amount != null &&
                op.date?.let { it in window } == true &&
                accountOnSide(op, side) == accountId &&
                dataset.operationType(op.typeId)?.kind.let { it == side.kind || it == OperationKind.Transfer }
        }

    /** Rows on the account and side in the window whose currency differs from the statement's (§11.3 step 4). */
    private fun foreignCandidates(
        side: Side,
        accountId: Long,
        currencyId: Long,
        window: ClosedRange<LocalDate>,
        consumed: Set<Long>,
    ): List<Operation> =
        if (config.rateTolerance < 0) {
            emptyList()
        } else {
            dataset.operations.filter { op ->
                !op.deleted &&
                    op.id !in consumed &&
                    op.currencyId != null &&
                    op.currencyId != currencyId &&
                    op.amount != null &&
                    op.date?.let { it in window } == true &&
                    accountOnSide(op, side) == accountId &&
                    dataset.operationType(op.typeId)?.kind.let { it == side.kind || it == OperationKind.Transfer }
            }
        }

    /**
     * §11.3 step 3: a same-day group whose amounts add up to the bank amount (within
     * [ReconcileConfig.amountTolerance]). Days nearest to the value date first; within a day, the
     * smallest group, preferring rows sharing one «Кто/Кому».
     */
    private fun findGroup(
        candidates: List<Operation>,
        amount: BigDecimal,
    ): List<Operation>? {
        val byDate = candidates.mapNotNull { op -> op.date?.let { it to op } }.groupBy({ it.first }, { it.second })
        var best: List<Operation>? = null
        for (date in byDate.keys.sortedBy { it }) {
            val pick = bestGroupForDate(byDate.getValue(date), amount, config)
            if (pick != null && (best == null || pick.size < best.size)) {
                best = pick
                if (best.size == 2) break
            }
        }
        return best
    }

    private suspend fun draftFor(
        tx: BankTransaction,
        side: Side,
        accountId: Long,
        currencyId: Long,
    ): OperationDraft {
        val type = dataset.operationTypes.firstOrNull { !it.deleted && it.kind == side.kind }
        val suggestion = categorizer?.suggest(tx.description, tx.merchant, tx.mcc)?.firstOrNull()
        return OperationDraft(
            date = tx.postedAt,
            amount = tx.amount.abs(),
            currencyId = currencyId,
            budgetItemId = suggestion?.budgetItemId,
            typeId = type?.id,
            comment = tx.description,
            counterpartyId = suggestion?.counterpartyId,
            accountFrom = if (side.from) accountId else null,
            accountTo = if (side.from) null else accountId,
        )
    }
}

private const val MAX_SUBSET_RESULTS = 64

private class MatchScope(
    val accountId: Long,
    val currencyId: Long,
    val window: ClosedRange<LocalDate>,
    val consumed: Set<Long>,
)

/**
 * Which journal side a bank line lives on: money out is an expense from the account (or a transfer
 * out of it), money in is income to it.
 */
private class Side(
    val kind: OperationKind,
    val from: Boolean,
)

private fun sideOf(tx: BankTransaction) =
    if (tx.amount.signum() < 0) {
        Side(OperationKind.Expense, from = true)
    } else {
        Side(OperationKind.Income, from = false)
    }

private fun accountOnSide(
    op: Operation,
    side: Side,
): Long? = if (side.from) op.accountFrom else op.accountTo

/**
 * The row's amount in the statement currency at the rate of its date is within
 * [ReconcileConfig.rateTolerance] of [amount].
 */
private fun matchesByRate(
    op: Operation,
    rates: RateService,
    rateTolerance: Double,
    currencyId: Long,
    amount: BigDecimal,
): Boolean {
    val opAmount = op.amount
    val rate = if (opAmount != null) rates.cross(op.currencyId, currencyId, op.date) else null
    if (opAmount == null || rate == null) return false
    val converted = opAmount.multiply(rate)
    val allowed = amount.multiply(BigDecimal.valueOf(rateTolerance))
    return converted.subtract(amount).abs() <= allowed
}

private fun sameAmount(
    op: Operation,
    amount: BigDecimal,
    tolerance: BigDecimal,
): Boolean {
    val opAmount = op.amount ?: return false
    return opAmount.subtract(amount).abs() <= tolerance
}

private fun nearest(posted: LocalDate): Comparator<Operation> =
    compareBy<Operation> {
        kotlin.math.abs(
            java.time.temporal.ChronoUnit.DAYS
                .between(it.date, posted),
        )
    }.thenBy { it.id }

private fun bestGroupForDate(
    dayOperations: List<Operation>,
    amount: BigDecimal,
    config: ReconcileConfig,
): List<Operation>? {
    val tolerance = config.amountTolerance
    val rows =
        dayOperations
            .filter { op -> op.amount?.let { it <= amount + tolerance } == true }
            .sortedByDescending { it.amount }
            .take(config.maxGroupCandidates)
    val sum = rows.sumOf { it.amount ?: BigDecimal.ZERO }
    if (rows.size < 2 || sum < amount - tolerance) return null
    val found = subsets(rows, amount, config)
    return found
        .sortedWith(
            compareBy<List<Operation>> { it.size }.thenBy {
                it.map { op -> op.counterpartyId }.distinct().size
            },
        ).firstOrNull()
}

private fun subsets(
    rows: List<Operation>,
    target: BigDecimal,
    config: ReconcileConfig,
): List<List<Operation>> {
    val result = ArrayList<List<Operation>>()
    val chosen = ArrayList<Operation>()
    val tolerance = config.amountTolerance

    fun go(
        start: Int,
        remaining: BigDecimal,
    ) {
        // remaining never drifts below -tolerance: a row only joins while it still fits.
        if (remaining.abs() <= tolerance) {
            if (chosen.size >= 2) result += chosen.toList()
            return
        }
        if (chosen.size == config.maxGroupSize || result.size >= MAX_SUBSET_RESULTS) return
        for (i in start until rows.size) {
            val a = rows[i].amount ?: BigDecimal.ZERO
            if (a <= remaining + tolerance) {
                chosen += rows[i]
                go(i + 1, remaining - a)
                chosen.removeAt(chosen.size - 1)
            }
        }
    }
    go(0, target)
    return result
}
