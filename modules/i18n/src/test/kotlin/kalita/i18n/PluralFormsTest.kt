// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PluralFormsTest {
    @Test
    fun `evaluates slavic 3-form plural header accurately`() {
        val header =
            "nplurals=3; plural=(n%10==1 && n%100!=11 ? 0 : " +
                "n%10>=2 && n%10<=4 && (n%100<10 || n%100>=20) ? 1 : 2);"
        val spec = PluralForms.parseHeader(header)
        spec.nplurals shouldBe 3
        spec.selector.select(0) shouldBe 2
        spec.selector.select(1) shouldBe 0
        spec.selector.select(2) shouldBe 1
        spec.selector.select(4) shouldBe 1
        spec.selector.select(5) shouldBe 2
        spec.selector.select(11) shouldBe 2
        spec.selector.select(12) shouldBe 2
        spec.selector.select(21) shouldBe 0
        spec.selector.select(24) shouldBe 1
        spec.selector.select(111) shouldBe 2
    }

    @Test
    fun `evaluates french, english, and japanese headers and fallbacks`() {
        val fr = PluralForms.parseHeader("nplurals=2; plural=(n > 1);")
        fr.selector.select(0) shouldBe 0
        fr.selector.select(1) shouldBe 0
        fr.selector.select(2) shouldBe 1

        val en = PluralForms.defaultForLanguage("en")
        en.selector.select(0) shouldBe 1
        en.selector.select(1) shouldBe 0
        en.selector.select(2) shouldBe 1

        val ja = PluralForms.defaultForLanguage("ja")
        ja.nplurals shouldBe 1
        ja.selector.select(5) shouldBe 0

        val pl = PluralForms.defaultForLanguage("pl")
        pl.selector.select(1) shouldBe 0
        pl.selector.select(2) shouldBe 1
        pl.selector.select(5) shouldBe 2

        val cs = PluralForms.defaultForLanguage("cs")
        cs.selector.select(1) shouldBe 0
        cs.selector.select(3) shouldBe 1
        cs.selector.select(5) shouldBe 2
    }

    @Test
    fun `falls back gracefully on malformed plural header`() {
        val spec = PluralForms.parseHeader("nplurals=3; plural=??;", "ru")
        spec.nplurals shouldBe 3
        spec.selector.select(21) shouldBe 0
        spec.selector.select(23) shouldBe 1
        spec.selector.select(25) shouldBe 2
    }
}
