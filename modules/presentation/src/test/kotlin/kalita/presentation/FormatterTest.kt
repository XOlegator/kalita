// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import io.kotest.matchers.shouldBe
import kalita.i18n.I18n
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

class FormatterTest {
    @AfterEach
    fun restoreLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    @Test
    fun `date formats as dd-MM-yyyy`() {
        Formatter.date(LocalDate.of(2026, 1, 6)) shouldBe "06.01.2026"
    }

    @Test
    fun `amount formats according to active language`() {
        KalitaTranslations.ensureBuiltInsLoaded()
        I18n.setLanguage("en")
        Formatter.amount(BigDecimal("64920.00")) shouldBe "64,920.00"
        Formatter.amount(BigDecimal("1234.5678")) shouldBe "1,234.57"
        Formatter.amount(BigDecimal.ZERO) shouldBe "0.00"
        Formatter.rate(BigDecimal("28.7825")) shouldBe "28.7825"
        Formatter.rate(BigDecimal("1.00")) shouldBe "1"

        I18n.setLanguage("ru")
        Formatter.amount(BigDecimal("64920.00")) shouldBe "64\u00a0920,00"
        Formatter.amount(BigDecimal("1234.5678")) shouldBe "1\u00a0234,57"
        Formatter.amount(BigDecimal.ZERO) shouldBe "0,00"
        Formatter.rate(BigDecimal("28.7825")) shouldBe "28,7825"
        Formatter.rate(BigDecimal("1.00")) shouldBe "1"

        I18n.setLanguage("sr")
        Formatter.amount(BigDecimal("64920.00")) shouldBe "64.920,00"
    }

    @Test
    fun `whole amount rounds magnitude up without decimals`() {
        I18n.setLanguage("en")
        Formatter.amount(BigDecimal("1234.00"), scale = 0, roundingMode = RoundingMode.UP) shouldBe "1,234"
        Formatter.amount(BigDecimal("1234.01"), scale = 0, roundingMode = RoundingMode.UP) shouldBe "1,235"
        Formatter.amount(BigDecimal("-150.00"), scale = 0, roundingMode = RoundingMode.UP) shouldBe "-150"
        Formatter.amount(BigDecimal("-150.01"), scale = 0, roundingMode = RoundingMode.UP) shouldBe "-151"
        Formatter.amount(BigDecimal("-0.01"), scale = 0, roundingMode = RoundingMode.UP) shouldBe "-1"
        Formatter.amount(BigDecimal.ZERO, scale = 0, roundingMode = RoundingMode.UP) shouldBe "0"
    }

    @Test
    fun `parseAmount reads back all locale formats`() {
        I18n.setLanguage("ru")
        Formatter.parseAmount(Formatter.amount(BigDecimal("1203.39"))) shouldBe BigDecimal("1203.39")
        I18n.setLanguage("en")
        Formatter.parseAmount(Formatter.amount(BigDecimal("12345678.90"))) shouldBe BigDecimal("12345678.90")
        Formatter.parseAmount("1.203,39") shouldBe BigDecimal("1203.39")
        Formatter.parseAmount("1\u00a0203,39") shouldBe BigDecimal("1203.39")
        Formatter.parseAmount("1 203,39") shouldBe BigDecimal("1203.39")
        Formatter.parseAmount("1203.39") shouldBe BigDecimal("1203.39")
        Formatter.parseAmount("1203,39") shouldBe BigDecimal("1203.39")
        Formatter.parseAmount("  350 ") shouldBe BigDecimal("350")
        Formatter.parseAmount("") shouldBe null
        Formatter.parseAmount("abc") shouldBe null
    }

    @Test
    fun `editableAmount shows 2 decimals by default and keeps up to 4 significant decimals`() {
        KalitaTranslations.ensureBuiltInsLoaded()
        I18n.setLanguage("ru")
        Formatter.editableAmount(BigDecimal("285.0000")) shouldBe "285,00"
        Formatter.editableAmount(BigDecimal("20000.0000")) shouldBe "20000,00"
        Formatter.editableAmount(BigDecimal("12.3000")) shouldBe "12,30"
        Formatter.editableAmount(BigDecimal("12.3450")) shouldBe "12,345"
        Formatter.editableAmount(BigDecimal("12.3456")) shouldBe "12,3456"
        Formatter.editableAmount(BigDecimal("12.34567")) shouldBe "12,3457"
        Formatter.editableAmount(BigDecimal.ZERO) shouldBe "0,00"

        I18n.setLanguage("en")
        Formatter.editableAmount(BigDecimal("285.0000")) shouldBe "285.00"
        Formatter.editableAmount(BigDecimal("12.3456")) shouldBe "12.3456"

        Formatter.parseAmount(Formatter.editableAmount(BigDecimal("12.3456"))) shouldBe BigDecimal("12.3456")
    }
}
