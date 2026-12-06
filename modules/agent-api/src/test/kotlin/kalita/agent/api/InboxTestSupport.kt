// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.agent.api

import kalita.core.DuplicateAction
import kalita.core.DuplicateCandidate
import kalita.core.DuplicatePlan
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.core.Operation
import kalita.core.OperationDraft
import kalita.presentation.Strings
import kalita.storage.api.Table
import kalita.storage.local.ChangeHistory
import java.math.BigDecimal
import java.nio.file.Path
import java.time.LocalDate

internal fun inboxDraft(ids: DemoIds) =
    OperationDraft(
        date = LocalDate.of(2026, 1, 5),
        amount = BigDecimal("350.00"),
        currencyId = ids.currencyRub,
        budgetItemId = ids.budgetCafe,
        typeId = ids.typeExpense,
        accountFrom = ids.accountCard,
        comment = "coffee",
    )

internal fun AgentSession.journalRow(
    ids: DemoIds,
    amount: String,
    comment: String?,
    day: LocalDate = LocalDate.of(2026, 1, 5),
    account: Long = ids.accountCard,
): Operation {
    val before = dataset.operations.mapTo(HashSet()) { it.id }
    val row =
        OperationDraft(
            date = day,
            amount = BigDecimal(amount),
            currencyId = ids.currencyRub,
            budgetItemId = ids.budgetCafe,
            typeId = ids.typeExpense,
            comment = comment,
            accountFrom = account,
        )
    submit("journal row", "test") { it.insert(Table.Operations, it.nextTempKey(), draftToColumns(row)) }
    return dataset.operations.single { it.id !in before }
}

internal fun AgentSession.twinAndDraft(
    ids: DemoIds,
    twinComment: String? = null,
): Pair<Operation, InboxEntry> =
    journalRow(ids, "350.00", twinComment) to InboxStore(dataDirectory).add(inboxDraft(ids), "agent:test", "request")

internal fun AgentSession.liveCount() = dataset.operations.count { !it.deleted }

internal fun AgentSession.historyEntries() = ChangeHistory(java.io.File(dataDirectory, "history.jsonl")).read()

internal fun withInboxSession(
    dir: Path,
    name: String,
    block: (AgentSession, DemoIds) -> Unit,
) {
    val file = dir.resolve("$name.mdb").toFile()
    val ids = buildDemoFixture(file)
    AgentSession.open(file).use { block(it, ids) }
}

internal fun answeredPlan(
    session: AgentSession,
    entry: InboxEntry,
    action: DuplicateAction,
): DuplicatePlan {
    val tool = ApproveInboxTool(session)
    val duplicates =
        DuplicateSession(
            listOf(DuplicateCandidate(Strings.INBOX_DRAFT, tool.pendingDraft(entry.id)!!)),
            tool.duplicateReport(entry.id)!!,
            DuplicateSource.INBOX,
        )
    var finding = duplicates.next()
    while (finding != null) {
        duplicates.decide(finding, action)
        finding = duplicates.next()
    }
    return duplicates.plan()
}
