// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale

/** Result of installing an external `.po` translation file into the user's config folder. */
sealed interface InstallOutcome {
    data class Installed(
        val option: LanguageOption,
    ) : InstallOutcome

    data class NeedsLanguageCode(
        val suggestedCode: String,
        val suggestedName: String,
    ) : InstallOutcome

    data class Invalid(
        val reason: String,
    ) : InstallOutcome
}

/** Manages loading, validating, installing, and removing external `.po` files on disk. */
object ExternalTranslations {
    private const val PO_EXT = ".po"
    private val VALID_LANG_CODE = Regex("""[a-z]{2,3}(-[A-Za-z0-9]{2,8})*""")

    /** Loads all valid `*.po` files from [dir], clearing previously loaded external bundles. */
    fun loadDirectory(dir: Path): List<ExternalLoadWarning> {
        I18n.updateExternalBundles(clearAll = true)
        if (!Files.isDirectory(dir)) return emptyList()
        val warnings = mutableListOf<ExternalLoadWarning>()
        Files.list(dir).use { stream ->
            stream
                .filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(PO_EXT, ignoreCase = true) }
                .sorted()
                .forEach { file -> tryLoadFile(file)?.let(warnings::add) }
        }
        return warnings
    }

    /**
     * Validates [sourceFile] and installs it atomically into [targetDir] as `<code>.po`.
     * If the `.po` file omits a `Language:` header and no [overrideCode] is supplied, returns
     * [InstallOutcome.NeedsLanguageCode] with a friendly suggestion derived from the filename.
     */
    fun installFile(
        sourceFile: Path,
        targetDir: Path,
        overrideCode: String? = null,
        overrideName: String? = null,
    ): InstallOutcome {
        val parsed = readAndParse(sourceFile)
        val catalog = parsed.getOrNull()
        return when {
            catalog == null ->
                InstallOutcome.Invalid(parsed.exceptionOrNull()?.message ?: "Cannot read translation file.")
            catalog.entries.isEmpty() ->
                InstallOutcome.Invalid("The translation file contains no message entries.")
            else -> finishInstall(sourceFile, targetDir, catalog, overrideCode, overrideName)
        }
    }

    /** Removes a user-installed external translation file by [code] from [targetDir]. */
    fun remove(
        code: String,
        targetDir: Path,
    ): Boolean {
        val normalized = normalizeTag(code)
        val file = targetDir.resolve("$normalized$PO_EXT")
        val deleted = Files.deleteIfExists(file)
        I18n.updateExternalBundles(removeCode = normalized)
        return deleted
    }

    private fun finishInstall(
        sourceFile: Path,
        targetDir: Path,
        catalog: PoCatalog,
        overrideCode: String?,
        overrideName: String?,
    ): InstallOutcome {
        val rawCode = overrideCode?.trim()?.takeIf { it.isNotEmpty() } ?: catalog.languageCode
        return if (rawCode == null) {
            val base =
                sourceFile.fileName
                    .toString()
                    .removeSuffix(PO_EXT)
                    .removeSuffix(".PO")
            val suggested = if (VALID_LANG_CODE.matches(normalizeTag(base))) normalizeTag(base) else ""
            val suggestedName = suggested.takeIf { it.isNotEmpty() }?.let(::defaultDisplayName).orEmpty()
            InstallOutcome.NeedsLanguageCode(suggested, suggestedName)
        } else {
            val code = normalizeTag(rawCode)
            if (!VALID_LANG_CODE.matches(code)) {
                InstallOutcome.Invalid("Invalid language code '$rawCode'. Expected e.g. 'fr', 'de', 'sr-Latn'.")
            } else {
                val name =
                    overrideName?.trim()?.takeIf { it.isNotEmpty() }
                        ?: catalog.languageName
                        ?: defaultDisplayName(code)
                val dest = targetDir.resolve("$code$PO_EXT")
                copyAtomically(sourceFile, dest)
                I18n.updateExternalBundles(add = buildBundle(code, name, catalog, dest))
                InstallOutcome.Installed(I18n.availableLanguages().first { it.code == code })
            }
        }
    }

    private fun tryLoadFile(file: Path): ExternalLoadWarning? {
        val outcome =
            runCatching {
                val text = Files.readString(file, StandardCharsets.UTF_8)
                val catalog = PoParser.parse(text)
                val fallbackCode =
                    file.fileName
                        .toString()
                        .removeSuffix(PO_EXT)
                        .removeSuffix(".PO")
                val code = normalizeTag(catalog.languageCode ?: fallbackCode)
                val name = catalog.languageName ?: defaultDisplayName(code)
                I18n.updateExternalBundles(add = buildBundle(code, name, catalog, file))
            }
        return outcome.exceptionOrNull()?.let { ex ->
            ExternalLoadWarning(file, ex.message ?: ex.javaClass.simpleName)
        }
    }

    private fun readAndParse(file: Path): Result<PoCatalog> =
        runCatching {
            require(Files.isRegularFile(file)) { "Translation file does not exist." }
            val text = Files.readString(file, StandardCharsets.UTF_8)
            PoParser.parse(text)
        }

    private fun buildBundle(
        code: String,
        nativeName: String,
        catalog: PoCatalog,
        file: Path,
    ): TranslationBundle =
        TranslationBundle(
            code = code,
            nativeName = nativeName,
            englishName = defaultEnglishName(code),
            catalog = catalog,
            pluralSpec = PluralForms.parseHeader(catalog.pluralFormsHeader, code),
            builtIn = false,
            filePath = file.toAbsolutePath().toString(),
        )

    private fun copyAtomically(
        source: Path,
        dest: Path,
    ) {
        Files.createDirectories(dest.parent)
        val tmp = Files.createTempFile(dest.parent, "kalita-i18n-", ".tmp")
        try {
            Files.copy(source, tmp, StandardCopyOption.REPLACE_EXISTING)
            Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (ex: IOException) {
            Files.deleteIfExists(tmp)
            throw ex
        }
    }

    private fun defaultDisplayName(code: String): String {
        val locale = Locale.forLanguageTag(code)
        val native = locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
        return native.ifBlank { code }
    }

    private fun defaultEnglishName(code: String): String {
        val locale = Locale.forLanguageTag(code)
        val english = locale.getDisplayName(Locale.ENGLISH)
        return english.ifBlank { code }
    }
}
