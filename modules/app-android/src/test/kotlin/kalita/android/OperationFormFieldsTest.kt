// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class OperationFormFieldsTest {
    @Test
    fun `toggleShortcutSection expands one at a time and collapses on repeat tap`() {
        var active: ShortcutSection? = null

        active = toggleShortcutSection(active, ShortcutSection.Recent)
        active shouldBe ShortcutSection.Recent

        active = toggleShortcutSection(active, ShortcutSection.Frequent)
        active shouldBe ShortcutSection.Frequent

        active = toggleShortcutSection(active, ShortcutSection.Frequent)
        active shouldBe null
    }

    @Test
    fun `acceptAmountInput allows 2 or up to 4 decimals and rejects 5 decimals`() {
        acceptAmountInput("285,00") shouldBe ("285,00" to BigDecimal("285.00"))
        acceptAmountInput("285.00") shouldBe ("285.00" to BigDecimal("285.00"))
        acceptAmountInput("12,3456") shouldBe ("12,3456" to BigDecimal("12.3456"))
        acceptAmountInput("12.3456") shouldBe ("12.3456" to BigDecimal("12.3456"))
        acceptAmountInput("1 234,56") shouldBe ("1234,56" to BigDecimal("1234.56"))
        acceptAmountInput("12.") shouldBe ("12." to BigDecimal("12"))
        acceptAmountInput(".") shouldBe ("." to null)
        acceptAmountInput("") shouldBe ("" to null)

        acceptAmountInput("12,34567") shouldBe null
        acceptAmountInput("12.34567") shouldBe null
        acceptAmountInput("abc") shouldBe null
        acceptAmountInput("-5") shouldBe null
    }

    @Test
    fun `amountMatchesDraft compares numerically and preserves partial input`() {
        amountMatchesDraft("285,", BigDecimal("285.0000")) shouldBe true
        amountMatchesDraft("285,00", BigDecimal("285.0000")) shouldBe true
        amountMatchesDraft("12,3456", BigDecimal("12.3456")) shouldBe true
        amountMatchesDraft(".", null) shouldBe true
        amountMatchesDraft("", null) shouldBe true

        amountMatchesDraft("285,00", null) shouldBe false
        amountMatchesDraft("", BigDecimal("285.0000")) shouldBe false
        amountMatchesDraft("285,00", BigDecimal("300.0000")) shouldBe false
    }
}
