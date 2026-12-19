// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QLocale
import io.qt.core.QMetaObject
import io.qt.widgets.QComboBox
import io.qt.widgets.QDialog
import io.qt.widgets.QFrame
import io.qt.widgets.QGridLayout
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QLabel
import io.qt.widgets.QPushButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.i18n.I18n
import kalita.presentation.AppStrings
import kalita.presentation.LanguageStrings
import kalita.presentation.OnboardingStrings

/** Action chosen by the user on the desktop first-launch wizard (Penpot board D1). */
enum class FirstLaunchChoice {
    CREATE_LOCAL,
    OPEN_LOCAL,
    OPEN_NEXTCLOUD,
    CREATE_NEXTCLOUD,
    CANCEL,
}

/**
 * Combined first-launch welcome dialog (approved Penpot board D1): prominent language selector
 * at the top (defaulting to the OS system language, fallback English, with live relocalization
 * and a clear hint that language affects starter DB items) and 2x2 action cards for local and
 * Nextcloud databases.
 */
internal class FirstLaunchDialog(
    parent: QWidget?,
    private val settings: AppSettings,
    private val nextcloudAvailable: Boolean = true,
) : QDialog(parent) {
    var choice: FirstLaunchChoice = FirstLaunchChoice.CANCEL
        private set

    var languageChanged: Boolean = false
        private set

    internal val languageCombo = QComboBox()
    internal val otherLanguageButton = QPushButton()
    internal val createLocalButton = QPushButton()
    internal val openLocalButton = QPushButton()
    internal val openNextcloudButton = QPushButton()
    internal val createNextcloudButton = QPushButton()
    internal val quitButton = QPushButton()

    private val titleLabel = QLabel()
    private val subtitleLabel = QLabel()
    private val languageLabel = QLabel()
    private val fallbackHintLabel = QLabel()
    private val languageNoteLabel = QLabel()
    private val localSectionLabel = QLabel()
    private val cloudSectionLabel = QLabel()
    private val pluginBadgeLabel = QLabel()
    private val createLocalDesc = QLabel()
    private val openLocalDesc = QLabel()
    private val openNextcloudDesc = QLabel()
    private val createNextcloudDesc = QLabel()
    private val footerHintLabel = QLabel()

    private var updatingCombo = false

    init {
        resize(DIALOG_WIDTH, DIALOG_HEIGHT)
        setupUi()
        populateLanguageCombo()
        applyTranslations()
    }

    private fun setupUi() {
        val root = QVBoxLayout(this)
        root.setSpacing(LAYOUT_SPACING)
        titleLabel.setStyleSheet("font-size: 17px; font-weight: bold;")
        subtitleLabel.setStyleSheet("color: ${mutedTextColor()};")
        root.addWidget(titleLabel)
        root.addWidget(subtitleLabel)
        root.addWidget(buildLanguagePanel())
        root.addLayout(buildLocalSection())
        if (nextcloudAvailable) {
            root.addLayout(buildNextcloudSection())
        }
        root.addStretch(1)
        val footer = QHBoxLayout()
        footerHintLabel.setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        quitButton.clicked.connect(QMetaObject.Slot0 { reject() })
        footer.addWidget(footerHintLabel, 1)
        footer.addWidget(quitButton)
        root.addLayout(footer)
    }

    private fun buildLanguagePanel(): QFrame {
        val frame = QFrame()
        frame.setFrameShape(QFrame.Shape.StyledPanel)
        val box = QVBoxLayout(frame)
        val row = QHBoxLayout()
        row.addWidget(languageLabel)
        languageCombo.currentIndexChanged.connect(QMetaObject.Slot1<Int> { onLanguageComboChanged(it) })
        row.addWidget(languageCombo, 1)
        otherLanguageButton.clicked.connect(QMetaObject.Slot0 { onOtherLanguageClicked() })
        row.addWidget(otherLanguageButton)
        fallbackHintLabel.setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        row.addWidget(fallbackHintLabel)
        box.addLayout(row)

        languageNoteLabel.setWordWrap(true)
        languageNoteLabel.setStyleSheet("color: ${accentTextColor()}; font-size: 11px;")
        box.addWidget(languageNoteLabel)
        return frame
    }

    private fun buildLocalSection(): QVBoxLayout {
        val section = QVBoxLayout()
        localSectionLabel.setStyleSheet("color: ${mutedTextColor()}; font-weight: bold;")
        section.addWidget(localSectionLabel)

        val grid = QGridLayout()
        grid.addWidget(
            buildActionCard(createLocalButton, createLocalDesc, primary = true) {
                choice = FirstLaunchChoice.CREATE_LOCAL
                accept()
            },
            0,
            0,
        )
        grid.addWidget(
            buildActionCard(openLocalButton, openLocalDesc, primary = false) {
                choice = FirstLaunchChoice.OPEN_LOCAL
                accept()
            },
            0,
            1,
        )
        section.addLayout(grid)
        return section
    }

    private fun buildNextcloudSection(): QVBoxLayout {
        val section = QVBoxLayout()
        val header = QHBoxLayout()
        cloudSectionLabel.setStyleSheet("color: ${mutedTextColor()}; font-weight: bold;")
        pluginBadgeLabel.setStyleSheet("color: ${successTextColor()}; font-size: 11px; font-weight: bold;")
        header.addWidget(cloudSectionLabel)
        header.addWidget(pluginBadgeLabel)
        header.addStretch(1)
        section.addLayout(header)

        val grid = QGridLayout()
        grid.addWidget(
            buildActionCard(openNextcloudButton, openNextcloudDesc, primary = false) {
                choice = FirstLaunchChoice.OPEN_NEXTCLOUD
                accept()
            },
            0,
            0,
        )
        grid.addWidget(
            buildActionCard(createNextcloudButton, createNextcloudDesc, primary = false) {
                choice = FirstLaunchChoice.CREATE_NEXTCLOUD
                accept()
            },
            0,
            1,
        )
        section.addLayout(grid)
        return section
    }

    private fun buildActionCard(
        button: QPushButton,
        description: QLabel,
        primary: Boolean,
        onClick: () -> Unit,
    ): QFrame {
        val card = QFrame()
        card.setFrameShape(QFrame.Shape.StyledPanel)
        val layout = QVBoxLayout(card)
        if (primary) {
            button.applyAccentButtonStyle(defaultButton = true)
        }
        button.clicked.connect(QMetaObject.Slot0 { onClick() })
        description.setWordWrap(true)
        description.setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        layout.addWidget(button)
        layout.addWidget(description, 1)
        return card
    }

    private fun populateLanguageCombo() {
        updatingCombo = true
        try {
            languageCombo.clear()
            val options = I18n.availableLanguages()
            val sysCode = I18n.resolvedSystemLanguageCode
            val sysName = options.firstOrNull { it.code == sysCode }?.nativeName ?: sysCode
            languageCombo.addItem(LanguageStrings.systemResolved(sysName), I18n.SYSTEM_LANGUAGE)
            for (opt in options) {
                languageCombo.addItem(opt.nativeName, opt.code)
            }
            val current = settings.language
            val idx =
                (0 until languageCombo.count()).firstOrNull {
                    (languageCombo.itemData(it) as? String).equals(current, ignoreCase = true)
                } ?: 0
            languageCombo.setCurrentIndex(idx)
        } finally {
            updatingCombo = false
        }
    }

    private fun onLanguageComboChanged(index: Int) {
        if (updatingCombo || index < 0) return
        val code = languageCombo.itemData(index) as? String ?: return
        settings.language = code
        I18n.setLanguage(code)
        QLocale.setDefault(QLocale(I18n.currentLocale.toLanguageTag()))
        languageChanged = true
        populateLanguageCombo()
        applyTranslations()
    }

    private fun onOtherLanguageClicked() {
        if (LanguageDialog.pickAndApply(this, settings)) {
            QLocale.setDefault(QLocale(I18n.currentLocale.toLanguageTag()))
            languageChanged = true
            populateLanguageCombo()
            applyTranslations()
        }
    }

    private fun applyTranslations() {
        setWindowTitle(OnboardingStrings.WELCOME_TITLE)
        titleLabel.setText(OnboardingStrings.WELCOME_TITLE)
        subtitleLabel.setText(OnboardingStrings.WELCOME_SUBTITLE)
        languageLabel.setText("${OnboardingStrings.LANGUAGE_LABEL}:")
        otherLanguageButton.setText(OnboardingStrings.LANGUAGE_OTHER_PO)
        fallbackHintLabel.setText(OnboardingStrings.LANGUAGE_UNKNOWN_FALLBACK)
        languageNoteLabel.setText(OnboardingStrings.LANGUAGE_AFFECTS_DB_SHORT)
        localSectionLabel.setText(OnboardingStrings.SECTION_LOCAL_DB)
        cloudSectionLabel.setText(OnboardingStrings.SECTION_NEXTCLOUD)
        pluginBadgeLabel.setText("· ${OnboardingStrings.PLUGIN_ACTIVE_BADGE}")
        createLocalButton.setText(OnboardingStrings.ACTION_CREATE_NEW_TITLE)
        createLocalDesc.setText(OnboardingStrings.ACTION_CREATE_NEW_DESC)
        openLocalButton.setText(OnboardingStrings.ACTION_OPEN_EXISTING_TITLE)
        openLocalDesc.setText(OnboardingStrings.ACTION_OPEN_EXISTING_DESC)
        openNextcloudButton.setText(OnboardingStrings.ACTION_NC_OPEN_TITLE)
        openNextcloudDesc.setText(OnboardingStrings.ACTION_NC_OPEN_DESC)
        createNextcloudButton.setText(OnboardingStrings.ACTION_NC_CREATE_TITLE)
        createNextcloudDesc.setText(OnboardingStrings.ACTION_NC_CREATE_DESC)
        footerHintLabel.setText(OnboardingStrings.WELCOME_FOOTER_HINT)
        quitButton.setText(AppStrings.MENU_QUIT.replace("&", ""))
    }

    private companion object {
        const val DIALOG_WIDTH = 680
        const val DIALOG_HEIGHT = 500
        const val LAYOUT_SPACING = 12
    }
}
