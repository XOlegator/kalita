// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.core

import java.math.BigDecimal
import java.time.LocalDate

// Domain entities (dev_plan.md §9.7) over the application tables of appendix A. Every column but
// `id` may be NULL in the file, so everything the original's UI does not guarantee is nullable here:
// the domain reads whatever is stored and leaves validation to the editing path.

/** Who is making the change and when — drives the audit columns (Editor/Creator, DateEdit/DateCreate). */
data class AuditStamp(
    val userId: Int?,
    val timestamp: java.time.LocalDateTime,
)

/** Sign of an operation type, from `TypeOper.PlusMinus` — never from its id or name (dev_plan.md §4.3). */
enum class OperationKind { Income, Expense, Transfer }

data class OperationType(
    val id: Long,
    val name: String?,
    /** Root of this type's budget item subtree (`TypeOper.GroupBudget_ID`). */
    val budgetRootId: Long?,
    val plusMinus: Int?,
    val deleted: Boolean = false,
) {
    val kind: OperationKind?
        get() =
            when {
                plusMinus == null -> null
                plusMinus > 0 -> OperationKind.Income
                plusMinus < 0 -> OperationKind.Expense
                else -> OperationKind.Transfer
            }

    /** Factor of the journal's signed amount: transfers count as positive (dev_plan.md §5.2). */
    val sign: Int get() = if (plusMinus == null || plusMinus == 0) 1 else plusMinus.coerceIn(-1, 1)
}

data class BudgetItem(
    val id: Long,
    /** `null` for a root (dev_plan.md §4.1). */
    val parentId: Long?,
    val name: String?,
    val ord: Long?,
    val deleted: Boolean = false,
)

/**
 * Payment account (`Account`). [closedOn] is Kalita's own optional inclusive last active date, kept
 * outside `Data.mdb` in `DatabaseSettings` so the Jet4 schema stays compatible with X-Cash.
 */
data class Account(
    val id: Long,
    val name: String?,
    val deleted: Boolean = false,
    val closedOn: LocalDate? = null,
) {
    /**
     * Whether this account is active on at least one day of the date conditions in [filter]
     * (always `true` when [closedOn] is `null`, or when [filter] imposes no date bounds).
     */
    fun isActiveIn(
        filter: JournalFilter,
        today: LocalDate = LocalDate.now(),
    ): Boolean {
        val closing = closedOn
        val dateConditions = filter.conditions.filterIsInstance<DateCondition>()
        return closing == null ||
            dateConditions.isEmpty() ||
            dateConditions.all { cond ->
                cond.inverted || cond.intervals.any { it.overlapsThrough(closing, today) }
            }
    }
}

/** «Кто/Кому» (`People`). */
data class Counterparty(
    val id: Long,
    val name: String?,
    val deleted: Boolean = false,
)

data class Currency(
    val id: Long,
    val name: String?,
    /** Central bank code, e.g. `R01235` (`Currency.CB_ID`). */
    val cbId: String?,
    val deleted: Boolean = false,
)

/** Value of one unit of [currencyId] in the base currency on [date] (`Course`, dev_plan.md §5.5). */
data class Rate(
    val id: Long,
    val currencyId: Long?,
    val date: LocalDate?,
    val value: Double?,
    val deleted: Boolean = false,
)

/** One row of the income/expense journal (`DvizhenieDeneg`). [amount] is stored positive (dev_plan.md §5.1). */
data class Operation(
    val id: Long,
    val date: LocalDate?,
    val amount: BigDecimal?,
    val currencyId: Long?,
    val budgetItemId: Long?,
    val typeId: Long?,
    val comment: String? = null,
    val counterpartyId: Long? = null,
    val accountFrom: Long? = null,
    val accountTo: Long? = null,
    val deleted: Boolean = false,
)

/** Reference tables backing a [Dataset] (categories, accounts, people, currencies). */
data class Dictionaries(
    val operationTypes: List<OperationType> = emptyList(),
    val budgetItems: List<BudgetItem> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val counterparties: List<Counterparty> = emptyList(),
    val currencies: List<Currency> = emptyList(),
)

/**
 * Immutable domain view of one database (the application tables, soft-deleted rows included —
 * whether they are shown is up to the caller).
 */
class Dataset(
    val operations: List<Operation> = emptyList(),
    val dictionaries: Dictionaries = Dictionaries(),
    val rates: List<Rate> = emptyList(),
    /**
     * The base currency the user chose for this database, kept outside the file (the original
     * X-Cash has no such setting). `null` leaves it to [detectBaseCurrency]'s own rules.
     */
    val baseCurrencyOverride: Long? = null,
) {
    val operationTypes: List<OperationType> get() = dictionaries.operationTypes
    val budgetItems: List<BudgetItem> get() = dictionaries.budgetItems
    val accounts: List<Account> get() = dictionaries.accounts
    val counterparties: List<Counterparty> get() = dictionaries.counterparties
    val currencies: List<Currency> get() = dictionaries.currencies

    private val typesById = operationTypes.associateBy { it.id }
    private val currenciesById = currencies.associateBy { it.id }
    private val accountsById = accounts.associateBy { it.id }
    private val budgetItemsById = budgetItems.associateBy { it.id }
    private val counterpartiesById = counterparties.associateBy { it.id }

    fun operationType(id: Long?): OperationType? = id?.let(typesById::get)

    fun currency(id: Long?): Currency? = id?.let(currenciesById::get)

    fun account(id: Long?): Account? = id?.let(accountsById::get)

    fun budgetItem(id: Long?): BudgetItem? = id?.let(budgetItemsById::get)

    fun counterparty(id: Long?): Counterparty? = id?.let(counterpartiesById::get)

    /**
     * The base currency is the one rates are quoted in, so it has no rates of its own (dev_plan.md
     * §4.3 — never a hardcoded id). Normally exactly one live currency is like that.
     *
     * A real database often has several: a currency just added, or one whose rates were never
     * entered. The base is then the one of them the journal uses most — the currency the household
     * actually keeps its books in — provided it is strictly ahead of the others. `null` when even
     * that does not single one out. A base currency the user set explicitly
     * ([baseCurrencyOverride]) comes before all of this.
     */
    fun detectBaseCurrency(): Long? = explicitBaseCurrency() ?: detectImplicitBaseCurrency()

    private fun detectImplicitBaseCurrency(): Long? {
        val quoted = rates.filter { !it.deleted }.mapNotNullTo(HashSet()) { it.currencyId }
        val candidates = currencies.filter { !it.deleted && it.id !in quoted }.map { it.id }
        if (candidates.size <= 1) return candidates.singleOrNull()
        val use = HashMap<Long, Int>()
        for (op in operations) {
            val id = op.currencyId
            if (!op.deleted && id != null && id in candidates) use.merge(id, 1, Int::plus)
        }
        val ranked = use.entries.sortedByDescending { it.value }
        val first = ranked.firstOrNull()
        return first?.key?.takeIf { ranked.size == 1 || first.value > ranked[1].value }
    }

    /** [baseCurrencyOverride] while it still names a live currency — a deleted one no longer counts. */
    fun explicitBaseCurrency(): Long? =
        baseCurrencyOverride?.takeIf { id ->
            currencies.any { it.id == id && !it.deleted }
        }

    /** The same data with the base currency set by the user ([id]), or back to automatic (`null`). */
    fun withBaseCurrency(id: Long?): Dataset =
        if (id == baseCurrencyOverride) {
            this
        } else {
            Dataset(operations, dictionaries, rates, id)
        }

    /** The same data with per-account closing dates applied from Kalita's external settings. */
    fun withAccountClosingDates(dates: Map<Long, LocalDate>): Dataset {
        if (dates.isEmpty() && accounts.none { it.closedOn != null }) return this
        val updated = accounts.map { acc -> acc.copy(closedOn = dates[acc.id]) }
        return Dataset(
            operations,
            dictionaries.copy(accounts = updated),
            rates,
            baseCurrencyOverride,
        )
    }

    companion object {
        val EMPTY = Dataset()
    }
}
