// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QLocale
import io.qt.core.QMetaObject
import io.qt.widgets.QButtonGroup
import io.qt.widgets.QDialog
import io.qt.widgets.QFileDialog
import io.qt.widgets.QFrame
import io.qt.widgets.QGridLayout
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QPushButton
import io.qt.widgets.QRadioButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.i18n.I18n
import kalita.presentation.AppStrings
import kalita.presentation.OnboardingStrings
import kalita.presentation.Strings
import kalita.storage.mdb.NewDatabasePaths
import kalita.storage.mdb.NewDatabaseTemplate
import kalita.storage.mdb.StarterTemplates
import java.io.File

/** Parameters confirmed by the user in [CreateDatabaseDialog]. */
internal data class CreateDatabaseChoice(
    val template: NewDatabaseTemplate,
    val languageCode: String,
    val localTargetFile: File?,
)

/**
 * Desktop dialog for configuring a brand-new X-Cash-compatible `Data.mdb` (approved Penpot board D2):
 * - informs the user that language affects both UI and starter database elements (with inline Change button),
 * - lets the user pick Recommended (with live 3-column preview) or Clean template,
 * - allocates a safe timestamped subfolder so an existing `Data.mdb` is never overwritten.
 */
internal class CreateDatabaseDialog(
    parent: QWidget?,
    private val settings: AppSettings,
    private val remotePath: String? = null,
    private val showBackButton: Boolean = false,
) : QDialog(parent) {
    var resultChoice: CreateDatabaseChoice? = null
        private set

    var wentBack: Boolean = false
        private set

    var languageChanged: Boolean = false
        private set

    internal val recommendedRadio = QRadioButton()
    internal val cleanRadio = QRadioButton()
    internal val folderEdit = QLineEdit()
    internal val browseButton = QPushButton()
    internal val changeLanguageButton = QPushButton()
    internal val createButton = QPushButton()
    internal val backButton = QPushButton()
    internal val cancelButton = QPushButton()

    private val languageHeaderLabel = QLabel()
    private val languageInfoLabel = QLabel()
    private val templateSectionLabel = QLabel()
    private val recommendedBadgeLabel = QLabel()
    private val recommendedDescLabel = QLabel()
    private val currenciesTitleLabel = QLabel()
    private val currenciesListLabel = QLabel()
    private val accountsTitleLabel = QLabel()
    private val accountsListLabel = QLabel()
    private val itemsTitleLabel = QLabel()
    private val itemsListLabel = QLabel()
    private val cleanDescLabel = QLabel()
    private val locationSectionLabel = QLabel()
    private val folderLabel = QLabel()
    private val targetFileLabel = QLabel()
    private val safeNoteLabel = QLabel()

    init {
        resize(DIALOG_WIDTH, DIALOG_HEIGHT)
        setupUi()
        if (remotePath == null) {
            folderEdit.setText(defaultNewDatabaseDirectory(settings).absolutePath)
        }
        applyTranslationsAndPreview()
    }

    internal fun resolvedTargetFile(): File {
        val raw = folderEdit.text().trim()
        val chosenDir = if (raw.isEmpty()) defaultNewDatabaseDirectory(settings) else File(raw)
        return NewDatabasePaths.resolveSafeTargetInDirectory(chosenDir)
    }

    private fun setupUi() {
        val root = QVBoxLayout(this)
        root.setSpacing(LAYOUT_SPACING)
        root.addWidget(buildLanguageBanner())
        root.addLayout(buildTemplateSection())
        root.addLayout(buildLocationSection())
        root.addStretch(1)
        root.addLayout(buildButtons())
    }

    private fun buildLanguageBanner(): QFrame {
        val frame = QFrame()
        frame.setFrameShape(QFrame.Shape.StyledPanel)
        val box = QVBoxLayout(frame)
        val top = QHBoxLayout()
        languageHeaderLabel.setStyleSheet("color: ${accentTextColor()}; font-weight: bold;")
        changeLanguageButton.clicked.connect(QMetaObject.Slot0 { onChangeLanguage() })
        top.addWidget(languageHeaderLabel, 1)
        top.addWidget(changeLanguageButton)
        box.addLayout(top)

        languageInfoLabel.setWordWrap(true)
        languageInfoLabel.setStyleSheet("font-size: 11px;")
        box.addWidget(languageInfoLabel)
        return frame
    }

    private fun buildTemplateSection(): QVBoxLayout {
        val section = QVBoxLayout()
        templateSectionLabel.setStyleSheet("color: ${mutedTextColor()}; font-weight: bold;")
        section.addWidget(templateSectionLabel)

        val group = QButtonGroup(this)
        group.addButton(recommendedRadio)
        group.addButton(cleanRadio)
        recommendedRadio.setChecked(true)

        section.addWidget(buildRecommendedCard())
        val cleanCard = QFrame().apply { setFrameShape(QFrame.Shape.StyledPanel) }
        val cleanBox = QVBoxLayout(cleanCard)
        cleanBox.addWidget(cleanRadio)
        cleanDescLabel.setWordWrap(true)
        cleanDescLabel.setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        cleanBox.addWidget(cleanDescLabel)
        section.addWidget(cleanCard)
        return section
    }

    private fun buildRecommendedCard(): QFrame {
        val card = QFrame()
        card.setFrameShape(QFrame.Shape.StyledPanel)
        val box = QVBoxLayout(card)
        val titleRow = QHBoxLayout()
        recommendedBadgeLabel.setStyleSheet("color: ${accentTextColor()}; font-size: 11px; font-weight: bold;")
        titleRow.addWidget(recommendedRadio)
        titleRow.addWidget(recommendedBadgeLabel)
        titleRow.addStretch(1)
        box.addLayout(titleRow)

        recommendedDescLabel.setWordWrap(true)
        recommendedDescLabel.setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        box.addWidget(recommendedDescLabel)

        val previewFrame = QFrame()
        previewFrame.setFrameShape(QFrame.Shape.Box)
        val grid = QGridLayout(previewFrame)
        currenciesTitleLabel.setStyleSheet("color: ${accentTextColor()}; font-weight: bold; font-size: 11px;")
        accountsTitleLabel.setStyleSheet("color: ${accentTextColor()}; font-weight: bold; font-size: 11px;")
        itemsTitleLabel.setStyleSheet("color: ${accentTextColor()}; font-weight: bold; font-size: 11px;")
        currenciesListLabel.setWordWrap(true)
        accountsListLabel.setWordWrap(true)
        itemsListLabel.setWordWrap(true)
        grid.addWidget(currenciesTitleLabel, 0, 0)
        grid.addWidget(accountsTitleLabel, 0, 1)
        grid.addWidget(itemsTitleLabel, 0, 2)
        grid.addWidget(currenciesListLabel, 1, 0)
        grid.addWidget(accountsListLabel, 1, 1)
        grid.addWidget(itemsListLabel, 1, 2)
        box.addWidget(previewFrame)
        return card
    }

    private fun buildLocationSection(): QVBoxLayout {
        val section = QVBoxLayout()
        locationSectionLabel.setStyleSheet("color: ${mutedTextColor()}; font-weight: bold;")
        section.addWidget(locationSectionLabel)

        val frame = QFrame()
        frame.setFrameShape(QFrame.Shape.StyledPanel)
        val box = QVBoxLayout(frame)
        if (remotePath == null) {
            val row = QHBoxLayout()
            row.addWidget(folderLabel)
            folderEdit.textChanged.connect(QMetaObject.Slot1<String> { updateTargetPreview() })
            row.addWidget(folderEdit, 1)
            browseButton.clicked.connect(
                QMetaObject.Slot0 {
                    val picked =
                        QFileDialog.getExistingDirectory(
                            this,
                            OnboardingStrings.CREATE_DB_LOCATION_SECTION,
                            folderEdit.text().trim().ifEmpty { System.getProperty("user.home") },
                        )
                    if (!picked.isNullOrEmpty()) folderEdit.setText(picked)
                },
            )
            row.addWidget(browseButton)
            box.addLayout(row)
            targetFileLabel.setStyleSheet("font-size: 11px; font-weight: bold;")
            box.addWidget(targetFileLabel)
        }
        safeNoteLabel.setWordWrap(true)
        safeNoteLabel.setStyleSheet("color: ${successTextColor()}; font-size: 11px;")
        box.addWidget(safeNoteLabel)
        section.addWidget(frame)
        return section
    }

    private fun buildButtons(): QHBoxLayout {
        val row = QHBoxLayout()
        if (showBackButton) {
            backButton.clicked.connect(
                QMetaObject.Slot0 {
                    wentBack = true
                    reject()
                },
            )
            row.addWidget(backButton)
        }
        row.addStretch(1)
        createButton.applyAccentButtonStyle(defaultButton = true)
        createButton.clicked.connect(
            QMetaObject.Slot0 {
                val template =
                    if (cleanRadio.isChecked) NewDatabaseTemplate.CLEAN else NewDatabaseTemplate.RECOMMENDED
                resultChoice =
                    CreateDatabaseChoice(
                        template = template,
                        languageCode = I18n.activeLanguageCode,
                        localTargetFile = if (remotePath == null) resolvedTargetFile() else null,
                    )
                accept()
            },
        )
        cancelButton.clicked.connect(QMetaObject.Slot0 { reject() })
        row.addWidget(createButton)
        row.addWidget(cancelButton)
        return row
    }

    private fun onChangeLanguage() {
        if (LanguageDialog.pickAndApply(this, settings)) {
            QLocale.setDefault(QLocale(I18n.currentLocale.toLanguageTag()))
            languageChanged = true
            applyTranslationsAndPreview()
        }
    }

    private fun applyTranslationsAndPreview() {
        val activeCode = I18n.activeLanguageCode
        val activeName =
            I18n.availableLanguages().firstOrNull { it.code == activeCode }?.nativeName ?: activeCode
        val pack = StarterTemplates.forLanguage(activeCode)

        setWindowTitle("${OnboardingStrings.CREATE_DB_TITLE} — Kalita")
        languageHeaderLabel.setText(OnboardingStrings.langHeader(activeName))
        changeLanguageButton.setText(OnboardingStrings.CREATE_DB_CHANGE_LANG)
        languageInfoLabel.setText(OnboardingStrings.CREATE_DB_LANG_INFO)
        templateSectionLabel.setText(OnboardingStrings.CREATE_DB_TEMPLATE_SECTION)
        recommendedRadio.setText(OnboardingStrings.CREATE_DB_RECOMMENDED_TITLE)
        recommendedBadgeLabel.setText("· ${OnboardingStrings.CREATE_DB_RECOMMENDED_BADGE}")
        recommendedDescLabel.setText(OnboardingStrings.CREATE_DB_RECOMMENDED_DESC)

        currenciesTitleLabel.setText(OnboardingStrings.CREATE_DB_PREVIEW_CURRENCIES)
        currenciesListLabel.setText(
            pack.currencies.joinToString("\n") { cur ->
                val suffix = if (cur.isBase) " (${OnboardingStrings.CREATE_DB_BASE_TAG})" else ""
                "• ${cur.name}$suffix"
            },
        )
        accountsTitleLabel.setText(OnboardingStrings.CREATE_DB_PREVIEW_ACCOUNTS)
        accountsListLabel.setText(pack.accounts.joinToString("\n") { "• $it" })
        itemsTitleLabel.setText(OnboardingStrings.CREATE_DB_PREVIEW_BUDGET_ITEMS)
        val incomePreview = pack.topIncomeItems().take(PREVIEW_ITEMS_LIMIT).joinToString(", ")
        val expensePreview = pack.topExpenseItems().take(PREVIEW_ITEMS_LIMIT).joinToString(", ")
        itemsListLabel.setText(
            "• ${OnboardingStrings.CREATE_DB_PREVIEW_INCOME}: $incomePreview…\n" +
                "• ${OnboardingStrings.CREATE_DB_PREVIEW_EXPENSE}: $expensePreview…\n" +
                "• ${pack.transferTypeName()}",
        )

        cleanRadio.setText(OnboardingStrings.CREATE_DB_CLEAN_TITLE)
        cleanDescLabel.setText(OnboardingStrings.CREATE_DB_CLEAN_DESC)
        locationSectionLabel.setText(OnboardingStrings.CREATE_DB_LOCATION_SECTION)
        folderLabel.setText(OnboardingStrings.CREATE_DB_FOLDER_LABEL)
        browseButton.setText(OnboardingStrings.CREATE_DB_BROWSE)
        backButton.setText("← ${AppStrings.BACK}")
        createButton.setText(OnboardingStrings.CREATE_DB_CREATE_BUTTON)
        cancelButton.setText(Strings.CANCEL)
        updateTargetPreview()
    }

    private fun updateTargetPreview() {
        if (remotePath != null) {
            safeNoteLabel.setText("✓ ${OnboardingStrings.safeNoteCloud(remotePath)}")
        } else {
            val file = resolvedTargetFile()
            targetFileLabel.setText(OnboardingStrings.targetFileLabel(file.absolutePath))
            safeNoteLabel.setText("✓ ${OnboardingStrings.CREATE_DB_SAFE_NOTE_DESKTOP}")
        }
    }

    private companion object {
        const val DIALOG_WIDTH = 680
        const val DIALOG_HEIGHT = 560
        const val LAYOUT_SPACING = 10
        const val PREVIEW_ITEMS_LIMIT = 3
    }
}
