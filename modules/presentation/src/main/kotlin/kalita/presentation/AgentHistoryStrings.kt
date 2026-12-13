// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl
import kalita.presentation.MsgRegistry.tplPlural

/** Localized ChangeSet history descriptions recorded by MCP/agent and CLI tools. */
object AgentHistoryStrings {
    val RECEIPT_ITEM_FALLBACK by str("agent_history.receipt_item_fallback", "Item")
    val NOUN_ACCOUNT by str("agent_history.noun_account", "account")
    val NOUN_CATEGORY by str("agent_history.noun_category", "category")
    val NOUN_COUNTERPARTY by str("agent_history.noun_counterparty", "counterparty")
    val NOUN_CURRENCY by str("agent_history.noun_currency", "currency")

    private val tplUndo by tpl("agent_history.undo", "Agent ({device}): undo \"{description}\"")
    private val tplAddedOps by tplPlural(
        "agent_history.added_ops",
        "Agent ({device}): added {count} operation",
        "Agent ({device}): added {count} operations",
    )
    private val tplInboxConfirmedOne by tpl(
        "agent_history.inbox_confirmed_one",
        "Agent ({device}): confirmed operation from Inbox",
    )
    private val tplInboxConfirmedMany by tplPlural(
        "agent_history.inbox_confirmed_many",
        "Agent ({device}): confirmed {count} operation from Inbox",
        "Agent ({device}): confirmed {count} operations from Inbox",
    )
    private val tplInboxDuplicateOne by tpl(
        "agent_history.inbox_duplicate_one",
        "Agent ({device}): draft from Inbox already exists in journal",
    )
    private val tplInboxDuplicateMany by tplPlural(
        "agent_history.inbox_duplicate_many",
        "Agent ({device}): {count} draft from Inbox already exists in journal",
        "Agent ({device}): {count} drafts from Inbox already exist in journal",
    )
    private val tplReplacedSuffix by tplPlural(
        "agent_history.replaced_suffix",
        "; replaced {count} entry",
        "; replaced {count} entries",
    )
    private val tplSupplementedSuffix by tplPlural(
        "agent_history.supplemented_suffix",
        "; supplemented {count} entry",
        "; supplemented {count} entries",
    )
    private val tplUpdatedOp by tpl("agent_history.updated_op", "Agent ({device}): updated operation")
    private val tplDeletedOp by tpl("agent_history.deleted_op", "Agent ({device}): deleted operation")
    private val tplRestoredOp by tpl("agent_history.restored_op", "Agent ({device}): restored operation")
    private val tplAddedDict by tpl(
        "agent_history.added_dict",
        "Agent ({device}): added {kind} \"{name}\"",
    )
    private val tplLoadRates by tpl("history.load_rates_source", "Download exchange rates ({source})")
    private val tplCurrencyCodeChanged by tpl(
        "history.currency_code",
        "Currency code \"{name}\": {oldCode} → {newCode}",
    )
    private val tplRateNote by tpl("rates.source_note", "Rate fetched from \"{source}\" on {date}.")

    fun undo(
        device: String,
        description: String,
    ): String = tplUndo.format("device" to device, "description" to description)

    fun addedOperations(
        device: String,
        count: Int,
    ): String = tplAddedOps.format(count, "device" to device, "count" to count)

    fun inboxBatch(
        device: String,
        totalCount: Int,
        writtenCount: Int,
        replacedCount: Int,
        supplementedCount: Int,
    ): String =
        buildString {
            append(
                when {
                    totalCount == 1 && writtenCount > 0 -> tplInboxConfirmedOne.format("device" to device)
                    totalCount == 1 -> tplInboxDuplicateOne.format("device" to device)
                    writtenCount > 0 ->
                        tplInboxConfirmedMany.format(writtenCount, "device" to device, "count" to writtenCount)
                    else -> tplInboxDuplicateMany.format(totalCount, "device" to device, "count" to totalCount)
                },
            )
            if (replacedCount > 0) append(tplReplacedSuffix.format(replacedCount, "count" to replacedCount))
            if (supplementedCount > 0) {
                append(tplSupplementedSuffix.format(supplementedCount, "count" to supplementedCount))
            }
        }

    fun updatedOperation(device: String): String = tplUpdatedOp.format("device" to device)

    fun deletedOperation(device: String): String = tplDeletedOp.format("device" to device)

    fun restoredOperation(device: String): String = tplRestoredOp.format("device" to device)

    fun addedDictionaryItem(
        device: String,
        kindNoun: String,
        name: String,
    ): String = tplAddedDict.format("device" to device, "kind" to kindNoun, "name" to name)

    fun loadRates(source: String): String = tplLoadRates.format("source" to source)

    fun currencyCodeChanged(
        name: String,
        oldCode: String?,
        newCode: String,
    ): String =
        tplCurrencyCodeChanged.format(
            "name" to name,
            "oldCode" to (oldCode ?: "—"),
            "newCode" to newCode,
        )

    fun rateNote(
        source: String,
        date: String,
    ): String = tplRateNote.format("source" to source, "date" to date)
}
