// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kalita.presentation.AppStrings
import kalita.presentation.OnboardingStrings
import kalita.presentation.Strings
import kalita.storage.mdb.NewDatabasePaths
import kalita.sync.LoginFlowSession
import kalita.sync.LoginFlowV2
import kalita.sync.NextcloudClient
import kalita.sync.NextcloudCredentials
import kalita.sync.NextcloudEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val POLL_INTERVAL_MS = 2_000L
private const val STEP_SERVER = 0
private const val STEP_POLL = 1
private const val STEP_REMOTE_PATH = 2
private const val TOTAL_NC_STEPS = 3

/**
 * 3-step Nextcloud wizard on Android (approved Penpot boards A3–A5):
 * 1. Server address + mode hint → Login Flow v2 in browser.
 * 2. Browser confirmation wait with "Open sign-in page again" and "Change server".
 * 3. WebDAV folder browser with Open/Create mode switch, "+ New folder", and automatic
 *    timestamped subfolder suggestion when `Data.mdb` already exists.
 */
@Composable
fun NextcloudSetupDialog(
    initialMode: NextcloudSetupMode = NextcloudSetupMode.OpenFromNextcloud,
    onDismiss: () -> Unit,
    onReady: (NextcloudCredentials, String, NextcloudSetupMode) -> Unit,
) {
    val dispatchers = remember { AppDispatchers() }
    var step by remember { mutableIntStateOf(STEP_SERVER) }
    var server by remember { mutableStateOf("") }
    var session by remember { mutableStateOf<LoginFlowSession?>(null) }
    var credentials by remember { mutableStateOf<NextcloudCredentials?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    when (step) {
        STEP_SERVER ->
            NextcloudServerStep(
                server = server,
                mode = initialMode,
                dispatchers = dispatchers,
                callbacks =
                    NextcloudServerStepCallbacks(
                        onServerChange = { server = it },
                        onStartSuccess = { started ->
                            session = started
                            step = STEP_POLL
                        },
                        onError = { error = it },
                        onDismiss = onDismiss,
                    ),
            )
        STEP_POLL ->
            NextcloudPollStep(
                server = server,
                session = session,
                dispatchers = dispatchers,
                callbacks =
                    NextcloudPollCallbacks(
                        onCredentials = {
                            credentials = it
                            step = STEP_REMOTE_PATH
                        },
                        onBack = { step = STEP_SERVER },
                        onDismiss = onDismiss,
                    ),
            )
        STEP_REMOTE_PATH ->
            NextcloudRemotePathStep(
                credentials = credentials,
                initialMode = initialMode,
                dispatchers = dispatchers,
                onReady = onReady,
                onDismiss = onDismiss,
            )
    }

    error?.let { message ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text(AppStrings.ERROR_TITLE) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { error = null }) { Text(AppStrings.OK) } },
        )
    }
}

private data class NextcloudServerStepCallbacks(
    val onServerChange: (String) -> Unit,
    val onStartSuccess: (LoginFlowSession) -> Unit,
    val onError: (String?) -> Unit,
    val onDismiss: () -> Unit,
)

private data class NextcloudPollCallbacks(
    val onCredentials: (NextcloudCredentials) -> Unit,
    val onBack: () -> Unit,
    val onDismiss: () -> Unit,
)

@Composable
private fun NextcloudServerStep(
    server: String,
    mode: NextcloudSetupMode,
    dispatchers: AppDispatchers,
    callbacks: NextcloudServerStepCallbacks,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val modeLabel =
        when (mode) {
            NextcloudSetupMode.OpenFromNextcloud -> OnboardingStrings.NC_MODE_OPEN
            NextcloudSetupMode.CreateInNextcloud -> OnboardingStrings.NC_MODE_CREATE
            NextcloudSetupMode.MoveToNextcloud -> OnboardingStrings.NC_MODE_MOVE
        }
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        title = {
            Column {
                Text(OnboardingStrings.NC_CONNECT_TITLE)
                Text(
                    "${OnboardingStrings.stepBadge(1, TOTAL_NC_STEPS)} · $modeLabel",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(OnboardingStrings.NC_SERVER_HINT, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = server,
                    onValueChange = callbacks.onServerChange,
                    label = { Text("${AppStrings.NEXTCLOUD_SERVER_URL_LABEL} (https://cloud.example.com)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    withContext(dispatchers.io) { runCatching { LoginFlowV2().start(server.trim()) } }
                        .onSuccess { started ->
                            context.startActivity(Intent(Intent.ACTION_VIEW, started.loginUrl.toUri()))
                            callbacks.onStartSuccess(started)
                        }.onFailure { callbacks.onError(it.message) }
                }
            }) { Text(OnboardingStrings.NC_SIGN_IN_BROWSER) }
        },
        dismissButton = { TextButton(onClick = callbacks.onDismiss) { Text(Strings.CANCEL) } },
    )
}

@Composable
private fun NextcloudPollStep(
    server: String,
    session: LoginFlowSession?,
    dispatchers: AppDispatchers,
    callbacks: NextcloudPollCallbacks,
) {
    val context = LocalContext.current
    LaunchedEffect(session) {
        val activeSession = session ?: return@LaunchedEffect
        val flow = LoginFlowV2()
        while (isActive) {
            val result = withContext(dispatchers.io) { runCatching { flow.poll(activeSession) }.getOrNull() }
            if (result != null) {
                callbacks.onCredentials(result)
                break
            }
            delay(POLL_INTERVAL_MS)
        }
    }
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        title = {
            Column {
                Text(AppStrings.NEXTCLOUD_LOGIN_TITLE)
                Text(
                    OnboardingStrings.stepBadge(2, TOTAL_NC_STEPS),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(server, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(OnboardingStrings.NC_WAIT_DETAILS, style = MaterialTheme.typography.bodySmall)
                Text(
                    OnboardingStrings.NC_WAITING_STATUS,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                session?.let { active ->
                    TextButton(
                        onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, active.loginUrl.toUri())) },
                    ) { Text(OnboardingStrings.NC_REOPEN_BROWSER) }
                }
            }
        },
        confirmButton = { TextButton(onClick = callbacks.onBack) { Text(OnboardingStrings.NC_CHANGE_SERVER) } },
        dismissButton = { TextButton(onClick = callbacks.onDismiss) { Text(Strings.CANCEL) } },
    )
}

@Composable
private fun NextcloudRemotePathStep(
    credentials: NextcloudCredentials?,
    initialMode: NextcloudSetupMode,
    dispatchers: AppDispatchers,
    onReady: (NextcloudCredentials, String, NextcloudSetupMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var activeMode by remember(initialMode) { mutableStateOf(initialMode) }
    var remotePath by remember { mutableStateOf("/Data.mdb") }
    var currentFolder by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<NextcloudEntry>>(emptyList()) }
    var listError by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(credentials, currentFolder, refreshTick) {
        val creds = credentials ?: return@LaunchedEffect
        val client = NextcloudClient(creds.server, creds.loginName, creds.appPassword)
        withContext(dispatchers.io) { runCatching { client.list(currentFolder) } }
            .onSuccess { items ->
                entries = items.sortedWith(compareBy({ !it.isFolder }, { it.path.lowercase() }))
                listError = null
                remotePath = computeSuggestedRemotePath(currentFolder, entries, activeMode)
            }.onFailure {
                entries = emptyList()
                listError = it.message
            }
    }
    val hasExistingDb = entries.any { !it.isFolder && it.isDatabaseFile() }
    val bodyCallbacks =
        NextcloudPathBodyCallbacks(
            onSelectFolder = { currentFolder = it },
            onRemotePathChange = { remotePath = it },
            onModeChange = { nextMode ->
                activeMode = nextMode
                remotePath = computeSuggestedRemotePath(currentFolder, entries, nextMode)
            },
            onCreateFolder = { name ->
                val creds = credentials ?: return@NextcloudPathBodyCallbacks
                val full = if (currentFolder.isEmpty()) name else "$currentFolder/$name"
                scope.launch {
                    createRemoteFolder(creds, full, dispatchers)
                        .onSuccess {
                            currentFolder = full
                            refreshTick++
                        }.onFailure { listError = it.message }
                }
            },
        )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { NextcloudStep3Title(credentials, TOTAL_NC_STEPS) },
        text = {
            val state =
                NextcloudPathDialogState(currentFolder, entries, listError, remotePath, activeMode, hasExistingDb)
            NextcloudPathDialogBody(state, initialMode != NextcloudSetupMode.MoveToNextcloud, bodyCallbacks)
        },
        confirmButton = {
            TextButton(onClick = { credentials?.let { onReady(it, remotePath.trim(), activeMode) } }) {
                Text(nextcloudConfirmLabel(activeMode))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    )
}

private suspend fun createRemoteFolder(
    creds: NextcloudCredentials,
    fullPath: String,
    dispatchers: AppDispatchers,
): Result<Unit> =
    withContext(dispatchers.io) {
        runCatching { NextcloudClient(creds.server, creds.loginName, creds.appPassword).mkcol(fullPath) }
    }

private fun NextcloudEntry.isDatabaseFile(): Boolean =
    path.substringAfterLast('/').equals(NewDatabasePaths.DATABASE_FILE_NAME, ignoreCase = true)

private fun nextcloudConfirmLabel(mode: NextcloudSetupMode): String =
    when (mode) {
        NextcloudSetupMode.OpenFromNextcloud -> OnboardingStrings.NC_OPEN_SELECTED
        NextcloudSetupMode.CreateInNextcloud -> OnboardingStrings.NC_NEXT_CHOOSE_TEMPLATE
        NextcloudSetupMode.MoveToNextcloud -> OnboardingStrings.NC_UPLOAD_MOVE
    }

private fun computeSuggestedRemotePath(
    currentFolder: String,
    entries: List<NextcloudEntry>,
    mode: NextcloudSetupMode,
): String {
    val names = entries.map { it.path.substringAfterLast('/') }
    return if (mode == NextcloudSetupMode.OpenFromNextcloud) {
        val existing =
            entries.firstOrNull {
                !it.isFolder &&
                    it.path.substringAfterLast('/').equals(NewDatabasePaths.DATABASE_FILE_NAME, ignoreCase = true)
            }
        existing?.let { "/${it.path}" }
            ?: if (currentFolder.isEmpty()) "/Data.mdb" else "/$currentFolder/Data.mdb"
    } else {
        NewDatabasePaths.proposeRemoteDatabasePath(currentFolder, names)
    }
}
