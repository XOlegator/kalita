// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.storage.mdb

import java.io.File

/**
 * Outcome counts from [runXCashWriteScenario] — verified against the real Microsoft Jet engine
 * in the `oracle-jet` CI cross-check via plain key=value sidecar files.
 */
data class ScenarioResult(
    val operations: Int,
    val groupBudget: Int,
    val accounts: Int,
    val courses: Int,
    val editedOperations: Int,
    val softDeletedOperations: Int,
    val nulledOperations: Int,
) {
    // key=value lines — plain enough for classic VBScript (no JSON parser) to read back in the
    // `oracle-jet` CI job, which checks the real Microsoft engine's counts against these.
    fun writeSidecar(file: File) {
        file.writeText(
            """
            operations=$operations
            groupBudget=$groupBudget
            accounts=$accounts
            courses=$courses
            editedOperations=$editedOperations
            softDeletedOperations=$softDeletedOperations
            nulledOperations=$nulledOperations

            """.trimIndent(),
        )
    }
}
