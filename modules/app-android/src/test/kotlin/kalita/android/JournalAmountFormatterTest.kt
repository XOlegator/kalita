// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class JournalAmountFormatterTest {
    @Test
    fun `rounds amounts away from zero and preserves integer grouping`() {
        journalAmount(BigDecimal("-89.99")) shouldBe "-90"
        journalAmount(BigDecimal("89.01")) shouldBe "90"
        journalAmount(BigDecimal("-1000.00")) shouldBe "-1\u00a0000"
        journalAmount(BigDecimal("0")) shouldBe "0"
    }
}
