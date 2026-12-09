// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

class FormatterTest {
    @Test
    fun `date formats as dd-MM-yyyy`() {
        Formatter.date(LocalDate.of(2026, 1, 6)) shouldBe "06.01.2026"
    }

    @Test
    fun `amount with space as thousands separator and comma as decimal`() {
        Formatter.amount(BigDecimal("64920.00")) shouldBe "64 920,00"
    }

    @Test
    fun `amount rounds to 2 decimal places`() {
        Formatter.amount(BigDecimal("1234.5678")) shouldBe "1 234,57"
    }

    @Test
    fun `rate with up to 4 decimal places`() {
        Formatter.rate(BigDecimal("28.7825")) shouldBe "28,7825"
    }

    @Test
    fun `rate trims trailing zeros`() {
        Formatter.rate(BigDecimal("1.00")) shouldBe "1"
    }

    @Test
    fun `zero amount`() {
        Formatter.amount(BigDecimal.ZERO) shouldBe "0,00"
    }

    @Test
    fun `whole amount rounds magnitude up without decimals`() {
        Formatter.amount(BigDecimal("1234.00"), scale = 0, roundingMode = RoundingMode.UP) shouldBe "1\u00a0234"
        Formatter.amount(BigDecimal("1234.01"), scale = 0, roundingMode = RoundingMode.UP) shouldBe "1\u00a0235"
        Formatter.amount(BigDecimal("-150.00"), scale = 0, roundingMode = RoundingMode.UP) shouldBe "-150"
        Formatter.amount(BigDecimal("-150.01"), scale = 0, roundingMode = RoundingMode.UP) shouldBe "-151"
        Formatter.amount(BigDecimal("-0.01"), scale = 0, roundingMode = RoundingMode.UP) shouldBe "-1"
        Formatter.amount(BigDecimal.ZERO, scale = 0, roundingMode = RoundingMode.UP) shouldBe "0"
    }

    @Test
    fun `parseAmount reads back what amount wrote, including the non-breaking space`() {
        Formatter.parseAmount(Formatter.amount(BigDecimal("1203.39"))) shouldBe BigDecimal("1203.39")
        Formatter.parseAmount(Formatter.amount(BigDecimal("12345678.90"))) shouldBe BigDecimal("12345678.90")
        Formatter.parseAmount("1\u00a0203,39") shouldBe BigDecimal("1203.39")
        Formatter.parseAmount("1 203,39") shouldBe BigDecimal("1203.39")
        Formatter.parseAmount("1203.39") shouldBe BigDecimal("1203.39")
        Formatter.parseAmount("1203,39") shouldBe BigDecimal("1203.39")
        Formatter.parseAmount("  350 ") shouldBe BigDecimal("350")
        Formatter.parseAmount("") shouldBe null
        Formatter.parseAmount("abc") shouldBe null
    }
}
