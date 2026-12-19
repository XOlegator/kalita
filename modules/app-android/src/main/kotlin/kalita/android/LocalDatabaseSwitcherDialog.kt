// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kalita.presentation.OnboardingStrings
import kalita.presentation.Strings
import java.io.File

/**
 * Dialog listing all locally stored `Data.mdb` files (root + timestamped subfolders) so the user
 * can try a newly created database and switch back to their previous one in one tap, or import
 * another `.mdb` file via SAF.
 */
@Composable
internal fun LocalDatabaseSwitcherDialog(
    databases: List<LocalDatabaseEntry>,
    onSelectLocal: (File) -> Unit,
    onImportFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(OnboardingStrings.ANDROID_DB_SWITCHER_TITLE) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (entry in databases) {
                    val label =
                        if (entry.isRoot) OnboardingStrings.ANDROID_DB_ROOT_LABEL else entry.relativePath
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelectLocal(entry.file) }
                                .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (entry.isCurrent) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.weight(1f),
                        )
                        if (entry.isCurrent) {
                            Text(
                                text = OnboardingStrings.ANDROID_DB_CURRENT_BADGE,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                if (databases.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                }
                TextButton(onClick = onImportFile, modifier = Modifier.fillMaxWidth()) {
                    Text(OnboardingStrings.ANDROID_DB_IMPORT_FILE)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(Strings.CLOSE) } },
    )
}
