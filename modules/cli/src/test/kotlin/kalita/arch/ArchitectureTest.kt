// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.arch

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.verify.assertFalse
import io.kotest.matchers.collections.shouldNotBeEmpty
import org.junit.jupiter.api.Test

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
            .filter { "/modules/core/" in normalizedPath(it.path) }
            .assertFalse { file ->
                forbidden.any { prefix -> file.hasImport { it.name.startsWith(prefix) } }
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
}
