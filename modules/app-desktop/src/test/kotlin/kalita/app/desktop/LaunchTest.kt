// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kalita.i18n.I18n
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** The launcher's decision before Qt starts (dev_plan.md §12.12: one binary, CLI and GUI). */
class LaunchTest {
    @BeforeEach
    fun forceEnglish() {
        I18n.setLanguage(I18n.SOURCE_LANGUAGE)
    }

    @AfterEach
    fun resetLanguage() {
        I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
    }

    private fun launch(vararg args: String) = launchOf(args.toList()) { 7 }

    @Test
    fun `CLI subcommands and options go to the CLI whole, with its exit code`() {
        launch("mcp", "--db", "x.mdb") shouldBe Launch.Cli(7)
        launch("op", "list", "--json") shouldBe Launch.Cli(7)
        launch("version") shouldBe Launch.Cli(7)
        launch("--version") shouldBe Launch.Cli(7)
        launch("-V") shouldBe Launch.Cli(7)
        launch("--help") shouldBe Launch.Cli(7)
        launch("-h") shouldBe Launch.Cli(7)
        // The CLI sees every argument, not only the first.
        val seen = ArrayList<List<String>>()
        launchOf(listOf("inbox", "list", "--json", "--db", "x.mdb")) {
            seen += it
            0
        } shouldBe Launch.Cli(0)
        seen.single() shouldBe listOf("inbox", "list", "--json", "--db", "x.mdb")
    }

    @Test
    fun `an unknown long option is refused with a hint, not a second window`() {
        // Regression: before, `kalita --version` (or any other unknown `--option`) started the GUI,
        // which opened the last database and sat on a warning while the caller waited.
        val refused = launch("--verison").shouldBeInstanceOf<Launch.Refused>()
        refused.message shouldContain "\"--verison\""
        refused.message shouldContain "--help"
        launch("-platform", "offscreen", "--no-such-flag").shouldBeInstanceOf<Launch.Refused>()
    }

    @Test
    fun `no arguments, Qt flags and the self-test start the GUI`() {
        launch() shouldBe Launch.Gui
        launch("-platform", "offscreen") shouldBe Launch.Gui
        launch("--self-test") shouldBe Launch.Gui
        launch("-platform", "offscreen", "--self-test") shouldBe Launch.Gui
    }
}
