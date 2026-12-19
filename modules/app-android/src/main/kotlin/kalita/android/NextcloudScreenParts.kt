// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kalita.presentation.AppStrings
import kalita.presentation.OnboardingStrings
import kalita.presentation.Strings
import kalita.storage.mdb.NewDatabasePaths
import kalita.sync.NextcloudCredentials
import kalita.sync.NextcloudEntry

internal data class NextcloudPathDialogState(
    val currentFolder: String,
    val entries: List<NextcloudEntry>,
    val listError: String?,
    val remotePath: String,
    val activeMode: NextcloudSetupMode,
    val hasExistingDb: Boolean,
)

internal data class NextcloudPathBodyCallbacks(
    val onSelectFolder: (String) -> Unit,
    val onRemotePathChange: (String) -> Unit,
    val onModeChange: (NextcloudSetupMode) -> Unit,
    val onCreateFolder: (String) -> Unit,
)

@Composable
internal fun NextcloudStep3Title(
    credentials: NextcloudCredentials?,
    totalSteps: Int,
) {
    Column {
        Text(AppStrings.NEXTCLOUD_TITLE)
        val acct = credentials?.let { " · ${it.loginName}" }.orEmpty()
        Text(
            "${OnboardingStrings.stepBadge(totalSteps, totalSteps)}$acct",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun NextcloudPathDialogBody(
    state: NextcloudPathDialogState,
    allowModeToggle: Boolean,
    callbacks: NextcloudPathBodyCallbacks,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (allowModeToggle) {
            NextcloudModeToggleRow(state.activeMode, callbacks.onModeChange)
        }
        NextcloudFolderHeaderRow(state.currentFolder, callbacks.onSelectFolder, callbacks.onCreateFolder)
        state.listError?.let { Text(AppStrings.nextcloudListFailed(it), color = MaterialTheme.colorScheme.error) }
        LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
            items(state.entries) { entry ->
                val name = entry.path.substringAfterLast('/')
                Text(
                    (if (entry.isFolder) "📁 " else "📄 ") + name,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (entry.isFolder) {
                                    callbacks.onSelectFolder(entry.path)
                                } else if (state.activeMode == NextcloudSetupMode.OpenFromNextcloud) {
                                    callbacks.onRemotePathChange("/${entry.path}")
                                }
                            }.padding(vertical = 8.dp),
                )
            }
        }
        OutlinedTextField(
            value = state.remotePath,
            onValueChange = callbacks.onRemotePathChange,
            label = {
                Text(
                    if (state.activeMode == NextcloudSetupMode.OpenFromNextcloud) {
                        AppStrings.NEXTCLOUD_REMOTE_PATH_LABEL
                    } else {
                        OnboardingStrings.NC_NEW_PATH_LABEL
                    },
                )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.hasExistingDb && state.activeMode != NextcloudSetupMode.OpenFromNextcloud) {
            Text(
                text = OnboardingStrings.NC_SAFE_SUBFOLDER_NOTE,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun NextcloudModeToggleRow(
    activeMode: NextcloudSetupMode,
    onModeChange: (NextcloudSetupMode) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        FilterChip(
            selected = activeMode == NextcloudSetupMode.OpenFromNextcloud,
            onClick = { onModeChange(NextcloudSetupMode.OpenFromNextcloud) },
            label = { Text(OnboardingStrings.NC_MODE_OPEN, maxLines = 1) },
            modifier = Modifier.weight(1f),
        )
        FilterChip(
            selected = activeMode == NextcloudSetupMode.CreateInNextcloud,
            onClick = { onModeChange(NextcloudSetupMode.CreateInNextcloud) },
            label = { Text(OnboardingStrings.NC_MODE_CREATE, maxLines = 1) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun NextcloudFolderHeaderRow(
    currentFolder: String,
    onSelectFolder: (String) -> Unit,
    onCreateFolder: (String) -> Unit,
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text("/$currentFolder", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
        Row {
            if (currentFolder.isNotEmpty()) {
                TextButton(onClick = { onSelectFolder(currentFolder.substringBeforeLast('/', "")) }) {
                    Text(AppStrings.NEXTCLOUD_UP)
                }
            }
            TextButton(onClick = {
                folderName = NewDatabasePaths.formatTimestampFolder()
                showCreateDialog = true
            }) {
                Text(OnboardingStrings.NC_NEW_FOLDER)
            }
        }
    }
    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text(OnboardingStrings.NC_NEW_FOLDER) },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text(OnboardingStrings.NC_NEW_FOLDER_PROMPT) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = folderName.trim().trim('/')
                        showCreateDialog = false
                        if (trimmed.isNotEmpty()) onCreateFolder(trimmed)
                    },
                ) { Text(AppStrings.OK) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text(Strings.CANCEL) }
            },
        )
    }
}
