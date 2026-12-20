// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kalita.agent.api.RecognizerConfig
import kalita.presentation.CompanionStrings
import kalita.presentation.Strings
import java.time.LocalDate

private const val TEAL_ACCENT_DARK = 0xFF4EA8A6L
private const val TEAL_ACCENT_LIGHT = 0xFF006A68L
private const val GREEN_PILL_DARK_BG = 0xFF1E3A2AL
private const val GREEN_PILL_DARK_FG = 0xFF81C784L
private const val GREEN_PILL_LIGHT_BG = 0xFFE3F4E7L
private const val GREEN_PILL_LIGHT_FG = 0xFF1B5E20L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CloudReceiptModeSheet(
    config: RecognizerConfig?,
    onSelect: (mode: CloudCaptureMode, remember: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var rememberChoice by remember { mutableStateOf(true) }
    val dark = isSystemInDarkTheme()
    val accent = Color(if (dark) TEAL_ACCENT_DARK else TEAL_ACCENT_LIGHT)
    val todayFolder = "receipt-inbox/${LocalDate.now()}/"

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetHeaderRow(accent)
            Text(
                CompanionStrings.MODE_SHEET_SUBTITLE,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CloudModeCard(
                accent = accent,
                dark = dark,
                todayFolder = todayFolder,
                onClick = { onSelect(CloudCaptureMode.CLOUD, rememberChoice) },
            )
            RecognizeModeCard(
                config = config,
                onClick = { onSelect(CloudCaptureMode.RECOGNIZE, rememberChoice) },
            )
            RememberChoiceRow(rememberChoice) { rememberChoice = it }
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(Strings.CANCEL)
                }
            }
        }
    }
}

@Composable
private fun SheetHeaderRow(accent: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            CompanionStrings.MODE_SHEET_TITLE,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Surface(
            color = accent.copy(alpha = 0.16f),
            shape = RoundedCornerShape(16.dp),
        ) {
            Text(
                "☁️ Nextcloud",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                color = accent,
            )
        }
    }
}

@Composable
private fun CloudModeCard(
    accent: Color,
    dark: Boolean,
    todayFolder: String,
    onClick: () -> Unit,
) {
    val badgeBg = Color(if (dark) GREEN_PILL_DARK_BG else GREEN_PILL_LIGHT_BG)
    val badgeFg = Color(if (dark) GREEN_PILL_DARK_FG else GREEN_PILL_LIGHT_FG)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.5.dp, accent),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier.size(44.dp).clip(CircleShape).background(accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("☁️", style = MaterialTheme.typography.titleMedium)
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            CompanionStrings.MODE_CLOUD_TITLE,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Surface(color = badgeBg, shape = RoundedCornerShape(12.dp)) {
                            Text(
                                CompanionStrings.MODE_CLOUD_BADGE,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeFg,
                            )
                        }
                    }
                    Text(
                        CompanionStrings.MODE_CLOUD_DESC,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "📁 ${CompanionStrings.cloudOfflineHint(todayFolder)}",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                )
            }
        }
    }
}

@Composable
private fun RecognizeModeCard(
    config: RecognizerConfig?,
    onClick: () -> Unit,
) {
    val apiStatus =
        if (config != null) {
            CompanionStrings.apiStatusConfigured(config.provider.name)
        } else {
            CompanionStrings.API_STATUS_NOT_CONFIGURED
        }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Text("✨", style = MaterialTheme.typography.titleMedium)
            }
            RecognizeModeTextColumn(apiStatus, Modifier.weight(1f))
        }
    }
}

@Composable
private fun RecognizeModeTextColumn(
    apiStatus: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                CompanionStrings.MODE_RECOGNIZE_TITLE,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    CompanionStrings.MODE_RECOGNIZE_BADGE,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            CompanionStrings.MODE_RECOGNIZE_DESC,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            apiStatus,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RememberChoiceRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { onCheckedChange(!checked) }
                .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(
            CompanionStrings.MODE_REMEMBER_CHOICE,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
