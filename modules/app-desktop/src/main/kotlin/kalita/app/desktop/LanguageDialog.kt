// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.Qt
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QDialog
import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QFileDialog
import io.qt.widgets.QFormLayout
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QHeaderView
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QTableWidget
import io.qt.widgets.QTableWidgetItem
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.i18n.ExternalTranslations
import kalita.i18n.I18n
import kalita.i18n.InstallOutcome
import kalita.i18n.LanguageOption
import kalita.presentation.KalitaTranslations
import kalita.presentation.LanguageStrings
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Dialog for switching the interface language, installing a single external `.po` translation file,
 * removing installed translations, and saving a `.pot` template for translators (`View → Language…`).
 */
internal class LanguageDialog(
    parent: QWidget?,
    private val settings: AppSettings,
) : QDialog(parent) {
    internal val table = QTableWidget()
    internal val installButton = QPushButton(LanguageStrings.INSTALL_FROM_FILE)
    internal val removeButton = QPushButton(LanguageStrings.REMOVE_TRANSLATION)
    internal val exportPotButton = QPushButton(LanguageStrings.EXPORT_TEMPLATE)
    internal val buttonBox =
        QDialogButtonBox(
            QDialogButtonBox.StandardButtons(
                QDialogButtonBox.StandardButton.Ok,
                QDialogButtonBox.StandardButton.Cancel,
            ),
        ).localizeStandardButtons()

    private val initialChoice = settings.language
    private var optionsByCode: Map<String, LanguageOption> = emptyMap()
    private var switchedByInstall = false

    val selectedCode: String
        get() {
            val row = table.currentRow()
            return if (row < 0) {
                I18n.SYSTEM_LANGUAGE
            } else {
                table.item(row, COL_IDX_NAME)?.data(Qt.ItemDataRole.UserRole) as? String ?: I18n.SYSTEM_LANGUAGE
            }
        }

    init {
        KalitaTranslations.ensureInitialized()
        setupUi()
        reloadRows(initialChoice)
    }

    internal fun selectedRowCode(): String = selectedCode

    internal fun reloadRows(selectCode: String? = null) {
        val options = I18n.availableLanguages()
        optionsByCode = options.associateBy { it.code }
        table.setRowCount(options.size + 1)

        val sysCode = I18n.resolvedSystemLanguageCode
        val sysName = optionsByCode[sysCode]?.nativeName ?: sysCode
        val putCell = { r: Int, c: Int, text: String -> table.setItem(r, c, QTableWidgetItem(text)) }
        table.setItem(
            0,
            COL_IDX_NAME,
            QTableWidgetItem(LanguageStrings.systemResolved(sysName)).also {
                it.setData(Qt.ItemDataRole.UserRole, I18n.SYSTEM_LANGUAGE)
            },
        )
        putCell(0, COL_IDX_CODE, "auto")
        putCell(0, COL_IDX_SOURCE, "")
        putCell(0, COL_IDX_COVERAGE, "")

        options.forEachIndexed { idx, opt ->
            val r = idx + 1
            val source =
                when {
                    opt.overridesBuiltIn -> LanguageStrings.SOURCE_OVERRIDE
                    opt.builtIn -> LanguageStrings.SOURCE_BUILTIN
                    else -> LanguageStrings.SOURCE_INSTALLED
                }
            val cov = LanguageStrings.coverageText(opt.completenessPercent, opt.translatedCount, opt.totalCount)
            table.setItem(
                r,
                COL_IDX_NAME,
                QTableWidgetItem(opt.nativeName).also {
                    it.setData(Qt.ItemDataRole.UserRole, opt.code)
                },
            )
            putCell(r, COL_IDX_CODE, opt.code)
            putCell(r, COL_IDX_SOURCE, source)
            putCell(r, COL_IDX_COVERAGE, cov)
        }

        val target = selectCode ?: I18n.SYSTEM_LANGUAGE
        val selectedRow =
            (0 until table.rowCount()).firstOrNull {
                table.item(it, COL_IDX_NAME)?.data(Qt.ItemDataRole.UserRole) == target
            } ?: 0
        table.selectRow(selectedRow)
        val opt = optionsByCode[selectedCode]
        removeButton.setEnabled(opt != null && (!opt.builtIn || opt.overridesBuiltIn))
    }

    internal fun installFromPath(
        source: Path,
        codePrompt: (String, String) -> Pair<String, String>? = { code, name ->
            promptLanguageCodeDialog(this, code, name)
        },
        askSwitch: (LanguageOption) -> Boolean = { opt ->
            askLocalizedYesNo(
                this,
                opt.nativeName,
                LanguageStrings.installedPrompt(
                    opt.nativeName,
                    opt.code,
                    opt.translatedCount,
                    opt.totalCount,
                    opt.completenessPercent,
                ),
            )
        },
    ): Boolean {
        var outcome = ExternalTranslations.installFile(source, settings.translationsDir)
        if (outcome is InstallOutcome.NeedsLanguageCode) {
            codePrompt(outcome.suggestedCode, outcome.suggestedName)?.let { (code, name) ->
                outcome =
                    ExternalTranslations.installFile(
                        source,
                        settings.translationsDir,
                        overrideCode = code,
                        overrideName = name.takeIf { it.isNotBlank() },
                    )
            }
        }
        var switched = false
        when (val finalOutcome = outcome) {
            is InstallOutcome.Installed -> {
                val installed = finalOutcome.option
                reloadRows(installed.code)
                if (askSwitch(installed)) {
                    settings.language = installed.code
                    I18n.setLanguage(installed.code)
                    switchedByInstall = true
                    switched = true
                    accept()
                }
            }
            is InstallOutcome.NeedsLanguageCode -> Unit
            is InstallOutcome.Invalid ->
                QMessageBox.warning(
                    this,
                    LanguageStrings.INSTALL_ERROR_TITLE,
                    finalOutcome.reason,
                )
        }
        return switched
    }

    internal fun removeSelected(
        confirm: (LanguageOption) -> Boolean = { opt ->
            askLocalizedYesNo(
                this,
                LanguageStrings.REMOVE_TRANSLATION,
                LanguageStrings.confirmRemove(opt.nativeName, opt.code),
            )
        },
    ): Boolean {
        val option = optionsByCode[selectedCode]?.takeIf { !it.builtIn || it.overridesBuiltIn }
        var removed = false
        if (option != null && confirm(option)) {
            removed = ExternalTranslations.remove(option.code, settings.translationsDir)
            val stillPresent = I18n.availableLanguages().any { it.code == option.code }
            if (removed && settings.language == option.code && !stillPresent) {
                settings.language = I18n.SYSTEM_LANGUAGE
                I18n.setLanguage(I18n.SYSTEM_LANGUAGE)
                switchedByInstall = true
            }
            reloadRows(I18n.SYSTEM_LANGUAGE)
        }
        return removed
    }

    internal fun exportPotTo(target: Path) {
        val version = javaClass.`package`?.implementationVersion ?: "1.0"
        Files.writeString(target, KalitaTranslations.exportPot(version), StandardCharsets.UTF_8)
    }

    internal fun applySelectedAndAccept() {
        val chosen = selectedCode
        settings.language = chosen
        I18n.setLanguage(chosen)
        accept()
    }

    private fun setupUi() {
        setWindowTitle(LanguageStrings.DIALOG_TITLE)
        resize(DIALOG_WIDTH, DIALOG_HEIGHT)
        val layout = QVBoxLayout(this)
        layout.addWidget(QLabel(LanguageStrings.SUBTITLE))

        table.setColumnCount(COLUMN_COUNT)
        table.setHorizontalHeaderLabels(
            listOf(
                LanguageStrings.COL_LANGUAGE,
                LanguageStrings.COL_CODE,
                LanguageStrings.COL_SOURCE,
                LanguageStrings.COL_COVERAGE,
            ),
        )
        table.verticalHeader()?.setVisible(false)
        table.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        table.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        table.setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
        table.horizontalHeader()?.setSectionResizeMode(COL_IDX_NAME, QHeaderView.ResizeMode.Stretch)
        table.horizontalHeader()?.setStretchLastSection(true)
        table.itemSelectionChanged.connect(
            QMetaObject.Slot0 {
                val opt = optionsByCode[selectedCode]
                removeButton.setEnabled(opt != null && (!opt.builtIn || opt.overridesBuiltIn))
            },
        )
        table.cellDoubleClicked.connect(QMetaObject.Slot2<Int, Int> { _, _ -> applySelectedAndAccept() })
        layout.addWidget(table, 1)

        val actions = QHBoxLayout()
        installButton.clicked.connect(QMetaObject.Slot0 { pickFileToInstall() })
        removeButton.clicked.connect(QMetaObject.Slot0 { removeSelected() })
        exportPotButton.clicked.connect(QMetaObject.Slot0 { pickPotExportPath() })
        actions.addWidget(installButton)
        actions.addWidget(removeButton)
        actions.addStretch()
        actions.addWidget(exportPotButton)
        layout.addLayout(actions)

        val hint = QLabel(LanguageStrings.TRANSLATORS_HINT)
        hint.setWordWrap(true)
        hint.setStyleSheet("color: palette(placeholderText);")
        layout.addWidget(hint)

        buttonBox.accepted.connect(QMetaObject.Slot0 { applySelectedAndAccept() })
        buttonBox.rejected.connect(QMetaObject.Slot0 { reject() })
        layout.addWidget(buttonBox)
    }

    private fun pickFileToInstall() {
        val picked =
            QFileDialog.getOpenFileName(
                this,
                LanguageStrings.INSTALL_PICKER_TITLE,
                System.getProperty("user.home"),
                LanguageStrings.FILE_FILTER_PO,
            )
        picked?.result?.takeIf { it.isNotEmpty() }?.let { installFromPath(File(it).toPath()) }
    }

    private fun pickPotExportPath() {
        val defaultPath = Path.of(System.getProperty("user.home"), "kalita.pot").toString()
        val picked =
            QFileDialog.getSaveFileName(
                this,
                LanguageStrings.EXPORT_PICKER_TITLE,
                defaultPath,
                LanguageStrings.FILE_FILTER_POT,
            )
        picked?.result?.takeIf { it.isNotEmpty() }?.let { path ->
            val target = File(path).toPath()
            exportPotTo(target)
            QMessageBox.information(
                this,
                LanguageStrings.EXPORT_TEMPLATE,
                LanguageStrings.potExported(target.toString()),
            )
        }
    }

    internal companion object {
        private const val DIALOG_WIDTH = 620
        private const val DIALOG_HEIGHT = 400
        private const val COLUMN_COUNT = 4
        private const val COL_IDX_NAME = 0
        private const val COL_IDX_CODE = 1
        private const val COL_IDX_SOURCE = 2
        private const val COL_IDX_COVERAGE = 3

        fun pickAndApply(
            parent: QWidget,
            settings: AppSettings,
        ): Boolean {
            val previousCode = I18n.activeLanguageCode
            val dialog = LanguageDialog(parent, settings)
            val result = dialog.exec()
            return (result == QDialog.DialogCode.Accepted.value() || dialog.switchedByInstall) &&
                I18n.activeLanguageCode != previousCode
        }
    }
}

private fun promptLanguageCodeDialog(
    parent: QWidget,
    suggestedCode: String,
    suggestedName: String,
): Pair<String, String>? {
    val dialog = QDialog(parent)
    dialog.setWindowTitle(LanguageStrings.ENTER_CODE_TITLE)
    val layout = QVBoxLayout(dialog)
    layout.addWidget(QLabel(LanguageStrings.ENTER_CODE_PROMPT))

    val codeEdit = QLineEdit(suggestedCode)
    val nameEdit = QLineEdit(suggestedName)
    val form = QFormLayout()
    form.addRow(LanguageStrings.COL_CODE, codeEdit)
    form.addRow(LanguageStrings.ENTER_NAME_PROMPT, nameEdit)
    layout.addLayout(form)

    val buttons =
        QDialogButtonBox(
            QDialogButtonBox.StandardButtons(
                QDialogButtonBox.StandardButton.Ok,
                QDialogButtonBox.StandardButton.Cancel,
            ),
        ).localizeStandardButtons()
    buttons.accepted.connect(QMetaObject.Slot0 { if (codeEdit.text().isNotBlank()) dialog.accept() })
    buttons.rejected.connect(QMetaObject.Slot0 { dialog.reject() })
    layout.addWidget(buttons)

    return if (dialog.exec() == QDialog.DialogCode.Accepted.value()) {
        codeEdit.text().trim() to nameEdit.text().trim()
    } else {
        null
    }
}
