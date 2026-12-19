// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kalita.i18n.I18n
import kalita.presentation.OnboardingStrings
import kalita.storage.mdb.NewDatabaseTemplate
import kalita.storage.mdb.StarterTemplatePack
import kalita.storage.mdb.StarterTemplates

private const val CREATE_ACCENT_DARK_ARGB = 0xFF4EA8A6L
private const val CREATE_ACCENT_TEXT_DARK_ARGB = 0xFF7CD8D6L
private const val CREATE_ACCENT_ON_DARK_ARGB = 0xFF1E2030L
private const val CREATE_BANNER_DARK_ARGB = 0xFF213238L
private const val CREATE_CARD_DARK_ARGB = 0xFF2E323AL
private const val CREATE_PREVIEW_DARK_ARGB = 0xFF20242AL
private const val CREATE_BORDER_DARK_ARGB = 0xFF3B404AL
private const val PREVIEW_ITEMS_COUNT = 4

internal data class CreateDatabaseCallbacks(
    val onBack: () -> Unit,
    val onChangeLanguage: () -> Unit,
    val onCreate: (NewDatabaseTemplate, String) -> Unit,
)

/**
 * Android screen for configuring a brand-new X-Cash-compatible `Data.mdb` (approved Penpot board A2):
 * language impact banner, Recommended (with live localized preview) vs Clean template cards,
 * safe non-overwriting path display, and primary Create button.
 */
@Composable
internal fun CreateDatabaseScreen(
    proposedPathLabel: String,
    isCloudTarget: Boolean,
    callbacks: CreateDatabaseCallbacks,
) {
    check(LocalTranslationRevision.current >= 0L)
    val dark = isSystemInDarkTheme()
    val activeCode = I18n.activeLanguageCode
    val activeName =
        I18n.availableLanguages().firstOrNull { it.code == activeCode }?.nativeName ?: activeCode
    val pack = StarterTemplates.forLanguage(activeCode)
    var selected by remember { mutableStateOf(NewDatabaseTemplate.RECOMMENDED) }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CreateTopBar(callbacks.onBack)
        LanguageImpactBanner(activeName, dark, callbacks.onChangeLanguage)
        Text(
            text = OnboardingStrings.CREATE_DB_TEMPLATE_SECTION.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        RecommendedTemplateCard(
            selected = selected == NewDatabaseTemplate.RECOMMENDED,
            languageName = activeName,
            pack = pack,
            dark = dark,
            onSelect = { selected = NewDatabaseTemplate.RECOMMENDED },
        )
        CleanTemplateCard(
            selected = selected == NewDatabaseTemplate.CLEAN,
            dark = dark,
            onSelect = { selected = NewDatabaseTemplate.CLEAN },
        )
        SafeLocationCard(proposedPathLabel, isCloudTarget, dark)
        Button(
            onClick = { callbacks.onCreate(selected, activeCode) },
            colors =
                if (dark) {
                    ButtonDefaults.buttonColors(
                        containerColor = Color(CREATE_ACCENT_DARK_ARGB),
                        contentColor = Color(CREATE_ACCENT_ON_DARK_ARGB),
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(OnboardingStrings.CREATE_DB_CREATE_BUTTON, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CreateTopBar(onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("←") }
            Text(
                text = OnboardingStrings.CREATE_DB_TITLE,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            text = OnboardingStrings.stepBadge(2, 2),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun LanguageImpactBanner(
    activeName: String,
    dark: Boolean,
    onChangeLanguage: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (dark) Color(CREATE_BANNER_DARK_ARGB) else MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(1.dp, if (dark) Color(CREATE_ACCENT_DARK_ARGB) else MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = OnboardingStrings.langHeader(activeName),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (dark) Color(CREATE_ACCENT_TEXT_DARK_ARGB) else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onChangeLanguage) {
                    Text(OnboardingStrings.CREATE_DB_CHANGE_LANG)
                }
            }
            Text(
                text = OnboardingStrings.CREATE_DB_LANG_INFO,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun RecommendedTemplateCard(
    selected: Boolean,
    languageName: String,
    pack: StarterTemplatePack,
    dark: Boolean,
    onSelect: () -> Unit,
) {
    val borderColor =
        when {
            selected && dark -> Color(CREATE_ACCENT_DARK_ARGB)
            selected -> MaterialTheme.colorScheme.primary
            dark -> Color(CREATE_BORDER_DARK_ARGB)
            else -> MaterialTheme.colorScheme.outlineVariant
        }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (dark) Color(CREATE_CARD_DARK_ARGB) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                RadioButton(selected = selected, onClick = onSelect)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        OnboardingStrings.CREATE_DB_RECOMMENDED_TITLE,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        OnboardingStrings.CREATE_DB_RECOMMENDED_DESC,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TemplatePreviewBox(languageName, pack, dark)
        }
    }
}

@Composable
private fun TemplatePreviewBox(
    languageName: String,
    pack: StarterTemplatePack,
    dark: Boolean,
) {
    val currenciesText =
        pack.currencies.joinToString(", ") { cur ->
            if (cur.isBase) "${cur.name} (${OnboardingStrings.CREATE_DB_BASE_TAG})" else cur.name
        }
    val accountsText = pack.accounts.joinToString(", ")
    val incomeText = pack.topIncomeItems().take(PREVIEW_ITEMS_COUNT).joinToString(", ")
    val expenseText = pack.topExpenseItems().take(PREVIEW_ITEMS_COUNT).joinToString(", ")
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (dark) Color(CREATE_PREVIEW_DARK_ARGB) else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = OnboardingStrings.previewHeader(languageName),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (dark) Color(CREATE_ACCENT_TEXT_DARK_ARGB) else MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "${OnboardingStrings.CREATE_DB_PREVIEW_CURRENCIES}: $currenciesText",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "${OnboardingStrings.CREATE_DB_PREVIEW_ACCOUNTS}: $accountsText",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "${OnboardingStrings.CREATE_DB_PREVIEW_INCOME}: $incomeText…",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "${OnboardingStrings.CREATE_DB_PREVIEW_EXPENSE}: $expenseText…",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun CleanTemplateCard(
    selected: Boolean,
    dark: Boolean,
    onSelect: () -> Unit,
) {
    val borderColor =
        when {
            selected && dark -> Color(CREATE_ACCENT_DARK_ARGB)
            selected -> MaterialTheme.colorScheme.primary
            dark -> Color(CREATE_BORDER_DARK_ARGB)
            else -> MaterialTheme.colorScheme.outlineVariant
        }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (dark) Color(CREATE_CARD_DARK_ARGB) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = onSelect)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    OnboardingStrings.CREATE_DB_CLEAN_TITLE,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    OnboardingStrings.CREATE_DB_CLEAN_DESC,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SafeLocationCard(
    proposedPathLabel: String,
    isCloudTarget: Boolean,
    dark: Boolean,
) {
    val borderColor = if (dark) Color(CREATE_BORDER_DARK_ARGB) else MaterialTheme.colorScheme.outlineVariant
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (dark) Color(CREATE_CARD_DARK_ARGB) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = OnboardingStrings.CREATE_DB_SUBFOLDER_HINT,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = proposedPathLabel,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text =
                    if (isCloudTarget) {
                        OnboardingStrings.safeNoteCloud(proposedPathLabel)
                    } else {
                        OnboardingStrings.CREATE_DB_SAFE_NOTE_ANDROID
                    },
                style = MaterialTheme.typography.bodySmall,
                color = if (dark) Color(CREATE_ACCENT_TEXT_DARK_ARGB) else MaterialTheme.colorScheme.primary,
            )
        }
    }
}
