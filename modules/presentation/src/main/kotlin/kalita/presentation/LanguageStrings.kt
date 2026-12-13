// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl

/** Strings for the language switcher, single-file translation installer, and `.pot` export. */
object LanguageStrings {
    val MENU_LANGUAGE by str("language.menu", "Language…")
    val DIALOG_TITLE by str("language.dialog_title", "Interface language")
    val SUBTITLE by str(
        "language.subtitle",
        "Choose the interface language or install a translation file (.po).",
    )
    val SYSTEM_DEFAULT by str("language.system_default", "System default (auto)")
    val COL_LANGUAGE by str("language.col_language", "Language")
    val COL_CODE by str("language.col_code", "Code")
    val COL_SOURCE by str("language.col_source", "Source")
    val COL_COVERAGE by str("language.col_coverage", "Translated")
    val SOURCE_BUILTIN by str("language.source_builtin", "Built-in")
    val SOURCE_INSTALLED by str("language.source_installed", "Installed file")
    val SOURCE_OVERRIDE by str("language.source_override", "Custom override")
    val INSTALL_FROM_FILE by str("language.install_button", "Install from file…")
    val REMOVE_TRANSLATION by str("language.remove_button", "Remove")
    val EXPORT_TEMPLATE by str("language.export_pot", "Save template (.pot)…")
    val TRANSLATORS_HINT by str(
        "language.translators_hint",
        "Translators can translate a .pot template in Poedit and share a single .po file " +
            "(see docs/translating.md).",
    )
    val FILE_FILTER_PO by str("language.file_filter_po", "Translation files (*.po);;All files (*)")
    val FILE_FILTER_POT by str("language.file_filter_pot", "Translation template (*.pot);;All files (*)")
    val INSTALL_PICKER_TITLE by str("language.install_picker_title", "Select translation file (.po)")
    val EXPORT_PICKER_TITLE by str("language.export_picker_title", "Save translation template")
    val ENTER_CODE_TITLE by str("language.enter_code_title", "Language information")
    val ENTER_CODE_PROMPT by str(
        "language.enter_code_prompt",
        "This file does not specify a Language header. Enter a language code (e.g. fr, de, es):",
    )
    val ENTER_NAME_PROMPT by str("language.enter_name_prompt", "Language name (optional):")
    val INSTALL_ERROR_TITLE by str("language.install_error_title", "Cannot install translation")

    private val tplSystemOption by tpl("language.system_resolved", "System default ({language})")
    private val tplCoverage by tpl("language.coverage_value", "{percent}% ({translated}/{total})")
    private val tplInstalledAsk by tpl(
        "language.installed_prompt",
        "Installed {name} ({code}): {translated} of {total} strings translated ({percent}%).\n\n" +
            "Switch interface to this language now?",
    )
    private val tplConfirmRemove by tpl(
        "language.confirm_remove",
        "Remove installed translation \"{name}\" ({code})?",
    )
    private val tplExported by tpl("language.pot_exported", "Template saved to:\n{path}")
    private val tplWarningLoad by tpl(
        "language.load_warning",
        "Could not load external translation {file}: {reason}",
    )

    fun systemResolved(languageLabel: String): String = tplSystemOption.format("language" to languageLabel)

    fun coverageText(
        percent: Int,
        translated: Int,
        total: Int,
    ): String = tplCoverage.format("percent" to percent, "translated" to translated, "total" to total)

    fun installedPrompt(
        name: String,
        code: String,
        translated: Int,
        total: Int,
        percent: Int,
    ): String =
        tplInstalledAsk.format(
            "name" to name,
            "code" to code,
            "translated" to translated,
            "total" to total,
            "percent" to percent,
        )

    fun confirmRemove(
        name: String,
        code: String,
    ): String = tplConfirmRemove.format("name" to name, "code" to code)

    fun potExported(path: String): String = tplExported.format("path" to path)

    fun loadWarning(
        fileName: String,
        reason: String,
    ): String = tplWarningLoad.format("file" to fileName, "reason" to reason)
}
