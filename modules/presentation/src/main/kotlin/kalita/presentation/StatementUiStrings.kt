// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl

/** Localized strings for statement import runners and CSV mapping dialogs. */
object StatementUiStrings {
    val STATEMENT_PENDING_MENU by str("plugins.pending_statements_menu", "Resume pending statements…")
    val STATEMENT_NO_PENDING by str("import.no_pending_statements", "No pending statements.")
    val STATEMENT_MANUAL_CSV_PROMPT by str("import.manual_csv_prompt", "Map CSV columns manually?")
    private val tplStatementOpenFilter by tpl("import.file_filter", "Statement ({filter});;All files (*)")
    private val tplStatementSaveInboxErr by tpl(
        "import.save_inbox_error",
        """
        Failed to save to inbox:
        {reason}
        """.trimIndent(),
    )
    private val tplStatementReadErr by tpl(
        "import.read_error",
        """
        Failed to read statement:
        {reason}
        """.trimIndent(),
    )
    private val tplStatementProcessErr by tpl(
        "import.process_error",
        """
        Statement processing error:
        {reason}
        """.trimIndent(),
    )
    private val tplStatementConflicts by tpl(
        "import.conflicts",
        "Data changed during import ({count}). Please retry the import.",
    )

    fun statementFileFilter(filter: String): String = tplStatementOpenFilter.format("filter" to filter)

    fun statementSaveInboxError(reason: String): String = tplStatementSaveInboxErr.format("reason" to reason)

    fun statementReadError(reason: String): String = tplStatementReadErr.format("reason" to reason)

    fun statementProcessError(reason: String): String = tplStatementProcessErr.format("reason" to reason)

    fun statementConflicts(count: Int): String = tplStatementConflicts.format("count" to count)
}
