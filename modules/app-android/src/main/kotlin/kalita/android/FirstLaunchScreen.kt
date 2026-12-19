// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kalita.i18n.I18n
import kalita.presentation.OnboardingStrings

private const val DARK_ACCENT_ARGB = 0xFF4EA8A6L
private const val DARK_ACCENT_TEXT_ARGB = 0xFF7CD8D6L
private const val DARK_CARD_BG_ARGB = 0xFF2E323AL
private const val DARK_PRIMARY_CARD_BG_ARGB = 0xFF23383CL
private const val DARK_BORDER_ARGB = 0xFF3B404AL

internal data class FirstLaunchCallbacks(
    val onSelectLanguage: (String) -> Unit,
    val onCreateLocal: () -> Unit,
    val onOpenLocal: () -> Unit,
    val onOpenNextcloud: () -> Unit,
    val onCreateNextcloud: () -> Unit,
)

/**
 * Combined first-launch welcome screen (approved Penpot board A1):
 * prominent language selector card at the top (defaulting to the OS system language, fallback EN,
 * updating the screen live) + local and Nextcloud database actions below.
 */
@Composable
internal fun FirstLaunchScreen(
    selectedLanguageChoice: String,
    callbacks: FirstLaunchCallbacks,
    error: String? = null,
    nextcloudAvailable: Boolean = true,
) {
    check(LocalTranslationRevision.current >= 0L)
    val dark = isSystemInDarkTheme()
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FirstLaunchHeader(error)
        LanguageSelectorCard(selectedLanguageChoice, dark, callbacks.onSelectLanguage)
        SectionHeading(OnboardingStrings.SECTION_LOCAL_DB.uppercase())
        OnboardingActionCard(
            title = OnboardingStrings.ACTION_CREATE_NEW_TITLE,
            subtitle = OnboardingStrings.ACTION_CREATE_NEW_DESC,
            highlighted = true,
            dark = dark,
            onClick = callbacks.onCreateLocal,
        )
        OnboardingActionCard(
            title = OnboardingStrings.ACTION_OPEN_EXISTING_TITLE,
            subtitle = OnboardingStrings.ACTION_OPEN_EXISTING_DESC,
            highlighted = false,
            dark = dark,
            onClick = callbacks.onOpenLocal,
        )
        if (nextcloudAvailable) {
            NextcloudActionsSection(dark, callbacks.onOpenNextcloud, callbacks.onCreateNextcloud)
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (dark) Color(DARK_CARD_BG_ARGB) else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = OnboardingStrings.WELCOME_SAFETY_NOTE,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(12.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun NextcloudActionsSection(
    dark: Boolean,
    onOpenNextcloud: () -> Unit,
    onCreateNextcloud: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionHeading(OnboardingStrings.SECTION_NEXTCLOUD.uppercase())
        Text(
            OnboardingStrings.PLUGIN_ACTIVE_BADGE,
            style = MaterialTheme.typography.labelSmall,
            color = if (dark) Color(DARK_ACCENT_TEXT_ARGB) else MaterialTheme.colorScheme.primary,
        )
    }
    OnboardingActionCard(
        title = OnboardingStrings.ACTION_NC_OPEN_TITLE,
        subtitle = OnboardingStrings.ACTION_NC_OPEN_DESC,
        highlighted = false,
        dark = dark,
        onClick = onOpenNextcloud,
    )
    OnboardingActionCard(
        title = OnboardingStrings.ACTION_NC_CREATE_TITLE,
        subtitle = OnboardingStrings.ACTION_NC_CREATE_DESC,
        highlighted = false,
        dark = dark,
        onClick = onCreateNextcloud,
    )
}

@Composable
private fun FirstLaunchHeader(error: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "Kalita",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = OnboardingStrings.WELCOME_SUBTITLE,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (error != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun LanguageSelectorCard(
    selectedChoice: String,
    dark: Boolean,
    onSelect: (String) -> Unit,
) {
    val activeCode = I18n.activeLanguageCode
    val builtIns = I18n.availableLanguages().filter { it.builtIn }
    val pairs = builtIns.chunked(2)
    val accent = if (dark) Color(DARK_ACCENT_ARGB) else MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (dark) Color(DARK_CARD_BG_ARGB) else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (dark) Color(DARK_BORDER_ARGB) else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${OnboardingStrings.LANGUAGE_LABEL} / Language",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (dark) Color(DARK_ACCENT_TEXT_ARGB) else MaterialTheme.colorScheme.primary,
                )
                Text(
                    text =
                        if (selectedChoice.equals(I18n.SYSTEM_LANGUAGE, ignoreCase = true)) {
                            OnboardingStrings.LANGUAGE_DEFAULT_HINT
                        } else {
                            activeCode
                        },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (rowItems in pairs) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (lang in rowItems) {
                        val isSelected = lang.code.equals(activeCode, ignoreCase = true)
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelect(lang.code) },
                            label = { Text(lang.nativeName, maxLines = 1) },
                            colors =
                                FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = accent.copy(alpha = 0.22f),
                                ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Text(
                text = OnboardingStrings.LANGUAGE_AFFECTS_DB_SHORT,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp),
    )
}

@Composable
private fun OnboardingActionCard(
    title: String,
    subtitle: String,
    highlighted: Boolean,
    dark: Boolean,
    onClick: () -> Unit,
) {
    val bg =
        when {
            highlighted && dark -> Color(DARK_PRIMARY_CARD_BG_ARGB)
            highlighted -> MaterialTheme.colorScheme.primaryContainer
            dark -> Color(DARK_CARD_BG_ARGB)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        }
    val borderColor =
        when {
            highlighted && dark -> Color(DARK_ACCENT_ARGB)
            highlighted -> MaterialTheme.colorScheme.primary
            dark -> Color(DARK_BORDER_ARGB)
            else -> MaterialTheme.colorScheme.outlineVariant
        }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(if (highlighted) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("›", style = MaterialTheme.typography.titleLarge, color = borderColor)
        }
    }
}
