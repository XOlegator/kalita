// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.arch

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.verify.assertFalse
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * Module boundary checks (dev_plan.md §9.3): enforces layer isolation across the entire repo
 * using Konsist so platform/storage libraries never leak outside their designated modules.
 */
class ArchitectureTest {
    private val mainFiles =
        Konsist
            .scopeFromProject()
            .files
            .filter { file ->
                val p = file.path.replace('\\', '/')
                "/src/main/" in p || "/src/spannm/" in p || "/src/upstream/" in p
            }

    private fun normalizedPath(path: String): String = path.replace('\\', '/')

    @Test
    fun `project scope discovers production Kotlin files`() {
        mainFiles.shouldNotBeEmpty()
    }

    @Test
    fun `core stays pure Kotlin without IO, network, UI, or database libraries`() {
        val forbidden =
            listOf(
                "java.io.",
                "java.nio.",
                "java.net.",
                "okhttp3.",
                "io.qt.",
                "android.",
                "androidx.",
                "io.github.spannm.jackcess.",
                "com.healthmarketscience.jackcess.",
            )
        mainFiles
            .filter {
                val p = normalizedPath(it.path)
                "/modules/core/" in p || "/modules/i18n/" in p
            }.assertFalse { file ->
                val p = normalizedPath(file.path)
                val extra = if ("/modules/core/" in p) listOf("java.io.", "java.nio.") else emptyList()
                (forbidden.filterNot { it == "java.io." || it == "java.nio." } + extra)
                    .any { prefix -> file.hasImport { it.name.startsWith(prefix) } }
            }
    }

    @Test
    fun `jackcess is imported only in storage-mdb`() {
        mainFiles
            .filterNot { "/modules/storage-mdb/" in normalizedPath(it.path) }
            .assertFalse { file ->
                file.hasImport {
                    it.name.startsWith("io.github.spannm.jackcess.") ||
                        it.name.startsWith("com.healthmarketscience.jackcess.")
                }
            }
    }

    @Test
    fun `Qt is imported only in app-desktop`() {
        mainFiles
            .filterNot { "/modules/app-desktop/" in normalizedPath(it.path) }
            .assertFalse { file ->
                file.hasImport { it.name.startsWith("io.qt.") }
            }
    }

    @Test
    fun `Android and AndroidX are imported only in app-android`() {
        mainFiles
            .filterNot { "/modules/app-android/" in normalizedPath(it.path) }
            .assertFalse { file ->
                file.hasImport { it.name.startsWith("android.") || it.name.startsWith("androidx.") }
            }
    }

    @Test
    fun `shared modules and plugins never import desktop or android shells`() {
        val shellPrefixes = listOf("kalita.app.desktop.", "kalita.android.")
        mainFiles
            .filterNot {
                val p = normalizedPath(it.path)
                "/modules/app-desktop/" in p || "/modules/app-android/" in p
            }.assertFalse { file ->
                shellPrefixes.any { prefix -> file.hasImport { it.name.startsWith(prefix) } }
            }
    }

    @Test
    fun `plugins never depend on storage implementations, sync, plugin-host, or shells`() {
        val forbidden =
            listOf(
                "kalita.storage.mdb.",
                "kalita.storage.local.",
                "kalita.sync.",
                "kalita.plugin.host.",
                "kalita.app.",
                "kalita.android.",
            )
        mainFiles
            .filter { "/plugins/" in normalizedPath(it.path) }
            .assertFalse { file ->
                forbidden.any { prefix -> file.hasImport { it.name.startsWith(prefix) } }
            }
    }

    @Test
    fun `production code contains no hardcoded Cyrillic UI string literals outside data allowlists`() {
        val allowedSuffixes =
            setOf(
                "modules/agent-api/src/main/kotlin/kalita/agent/api/ReceiptCategorization.kt",
                "modules/agent-api/src/main/kotlin/kalita/agent/api/ReceiptProposals.kt",
                "modules/agent-api/src/main/kotlin/kalita/agent/api/SerbianReceiptDictionary.kt",
                "modules/core/src/main/kotlin/kalita/core/CurrencyCatalog.kt",
                "modules/presentation/src/main/kotlin/kalita/presentation/KalitaMessages.kt",
                "modules/storage-mdb/src/main/kotlin/kalita/storage/mdb/XCashFixture.kt",
                "modules/storage-mdb/src/main/kotlin/kalita/storage/mdb/XCashScenario.kt",
                "plugins/import-statement/src/main/kotlin/kalita/plugin/statement/CsvStatement.kt",
                "plugins/rates-cbr/src/main/kotlin/kalita/plugin/ratescbr/CbrRatesPlugin.kt",
            )
        val violations =
            mainFiles
                .filterNot { file ->
                    val path = normalizedPath(file.path)
                    allowedSuffixes.any { path.endsWith(it) }
                }.filter { file -> hasCyrillicInStringLiteral(file.text) }
                .map { normalizedPath(it.path) }
        violations.shouldBeEmpty()
    }

    @Test
    fun `every direct I18n key outside presentation catalog is present in kalita pot`() {
        val samplePath = Path.of(mainFiles.first().path)
        val projectRoot =
            generateSequence(samplePath.parent) { it.parent }
                .firstOrNull {
                    Files.isRegularFile(
                        it.resolve("modules/presentation/src/main/resources/i18n/kalita.pot"),
                    )
                }
        val potText =
            Files.readString(
                checkNotNull(projectRoot).resolve("modules/presentation/src/main/resources/i18n/kalita.pot"),
            )
        val potContexts = Regex("""msgctxt\s+"([^"]+)"""").findAll(potText).map { it.groupValues[1] }.toSet()
        val callRegex = Regex("""I18n\.t\(\s*"([^"$]+)"""")
        val missing =
            mainFiles
                .flatMap { file ->
                    callRegex.findAll(file.text).map { it.groupValues[1] }.filter { it !in potContexts }.map {
                        "${normalizedPath(file.path)} -> $it"
                    }
                }
        missing.shouldBeEmpty()
    }

    private fun hasCyrillicInStringLiteral(source: String): Boolean =
        tokenRegex.findAll(source).any { match ->
            match.groupValues.drop(1).any { part -> cyrillicRegex.containsMatchIn(part) }
        }

    private companion object {
        val tokenRegex =
            Regex(
                """/\*.*?\*/|//[^\n]*|\"\"\"(.*?)\"\"\"|\"((?:\\.|[^\"\\\n])*)\"|'((?:\\.|[^'\\\n])*)'""",
                RegexOption.DOT_MATCHES_ALL,
            )
        val cyrillicRegex = Regex("""[\u0400-\u04FF]""")
    }
}
