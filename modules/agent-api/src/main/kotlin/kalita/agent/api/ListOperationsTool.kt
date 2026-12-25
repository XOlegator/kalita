// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.AmountCondition
import kalita.core.CurrencyCatalog
import kalita.core.Dataset
import kalita.core.DateBound
import kalita.core.DateCondition
import kalita.core.DateInterval
import kalita.core.FilterCondition
import kalita.core.JournalFilter
import kalita.core.JournalQuery
import kalita.core.RateService
import kalita.core.RefCondition
import kalita.core.RefField
import kalita.core.TextCondition
import kalita.core.TextField
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.time.LocalDate

private const val DEFAULT_LIMIT = 50
private const val MAX_LIMIT = 500

data class ListOperationsQuery(
    val dateFrom: LocalDate? = null,
    val dateTo: LocalDate? = null,
    val budgetItemIds: Set<Long> = emptySet(),
    val accountIds: Set<Long> = emptySet(),
    val currencyIds: Set<Long> = emptySet(),
    val counterpartyIds: Set<Long> = emptySet(),
    val typeIds: Set<Long> = emptySet(),
    val amountMin: BigDecimal? = null,
    val amountMax: BigDecimal? = null,
    val commentSubstring: String? = null,
    val offset: Int = 0,
    val limit: Int = DEFAULT_LIMIT,
    val reductionCurrencyId: Long? = null,
    val today: LocalDate = LocalDate.now(),
)

/**
 * `list_operations` (dev_plan.md §12.13): wraps [JournalQuery] with plain parameters instead of the
 * filter panel's full JSON — the caller (the CLI today) resolves names to ids via [ResolveTool]
 * first, the same split of responsibility as [AddOperationsTool].
 */
class ListOperationsTool(
    private val dataset: Dataset,
) {
    fun execute(query: ListOperationsQuery = ListOperationsQuery()): JsonObject {
        val rates = RateService.of(dataset)
        val conditions = buildFilterConditions(query)
        val rows =
            JournalQuery(dataset, rates).run(
                JournalFilter(conditions),
                today = query.today,
                reductionCurrencyId = query.reductionCurrencyId ?: rates.baseCurrencyId,
            )
        val cappedLimit = query.limit.coerceIn(1, MAX_LIMIT)
        val page = rows.drop(query.offset.coerceAtLeast(0)).take(cappedLimit)
        val (sumSigned, sumConverted) = aggregateSums(rows)
        val result = PageResult(rows.size, page, sumSigned, sumConverted)
        return buildResultJson(query.offset, cappedLimit, result)
    }

    private class PageResult(
        val totalCount: Int,
        val page: List<kalita.core.JournalRow>,
        val sumSigned: BigDecimal,
        val sumConverted: BigDecimal,
    )

    private fun buildFilterConditions(query: ListOperationsQuery): List<FilterCondition> =
        buildList {
            if (query.dateFrom != null || query.dateTo != null) {
                add(
                    DateCondition(
                        listOf(
                            DateInterval(query.dateFrom?.let(DateBound::Fixed), query.dateTo?.let(DateBound::Fixed)),
                        ),
                    ),
                )
            }
            if (query.budgetItemIds.isNotEmpty()) {
                add(RefCondition(RefField.BudgetItem, query.budgetItemIds, withDescendants = true))
            }
            if (query.accountIds.isNotEmpty()) add(RefCondition(RefField.Account, query.accountIds))
            if (query.currencyIds.isNotEmpty()) add(RefCondition(RefField.Currency, query.currencyIds))
            if (query.counterpartyIds.isNotEmpty()) add(RefCondition(RefField.Counterparty, query.counterpartyIds))
            if (query.typeIds.isNotEmpty()) add(RefCondition(RefField.OperationType, query.typeIds))
            if (query.amountMin != null ||
                query.amountMax != null
            ) {
                add(AmountCondition(query.amountMin, query.amountMax))
            }
            if (!query.commentSubstring.isNullOrBlank()) add(TextCondition(TextField.Comment, query.commentSubstring))
        }

    private fun aggregateSums(rows: List<kalita.core.JournalRow>): Pair<BigDecimal, BigDecimal> {
        var sumSigned = BigDecimal.ZERO
        var sumConverted = BigDecimal.ZERO
        for (row in rows) {
            row.values.signedAmount?.let { sumSigned += it }
            row.values.convertedAmount?.let { sumConverted += it }
        }
        return sumSigned to sumConverted
    }

    private fun buildResultJson(
        offset: Int,
        cappedLimit: Int,
        result: PageResult,
    ): JsonObject =
        buildJsonObject {
            put("totalCount", result.totalCount)
            put("offset", offset)
            put("limit", cappedLimit)
            put(
                "rows",
                JsonArray(
                    result.page.map { row ->
                        val op = row.operation
                        buildJsonObject {
                            put("id", op.id)
                            putDate("date", op.date)
                            putAmount("amount", row.values.signedAmount)
                            putAmount("convertedAmount", row.values.convertedAmount)
                            put("currency", dataset.currency(op.currencyId)?.name)
                            put(
                                "currencyCode",
                                CurrencyCatalog.codeFor(dataset.currency(op.currencyId)?.name),
                            )
                            put("budgetItem", dataset.budgetItem(op.budgetItemId)?.name)
                            put("operationType", dataset.operationType(op.typeId)?.name)
                            put("counterparty", dataset.counterparty(op.counterpartyId)?.name)
                            put("accountFrom", dataset.account(op.accountFrom)?.name)
                            put("accountTo", dataset.account(op.accountTo)?.name)
                            put("comment", op.comment)
                        }
                    },
                ),
            )
            put(
                "aggregate",
                buildJsonObject {
                    putAmount("sumAmount", result.sumSigned)
                    putAmount("sumConvertedAmount", result.sumConverted)
                },
            )
        }
}
