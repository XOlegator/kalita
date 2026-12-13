// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kalita.presentation.AppStrings
import kalita.presentation.Strings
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

/**
 * FR-S1/FR-S2's Login Flow v2 walk, in three steps: server address → open the login page in the
 * phone's browser and poll (every 2 s, the same interval the desktop dialog uses) until the user
 * finishes logging in there → the remote path. Mirrors `app-desktop`'s `NextcloudDialogs.kt`
 * exactly in protocol terms, just as Compose dialogs instead of Qt ones. [onReady] fires once with
 * the credentials and path; [onDismiss] can fire from any step (the user backing out).
 */
@Composable
fun NextcloudSetupDialog(
    onDismiss: () -> Unit,
    onReady: (NextcloudCredentials, String) -> Unit,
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
                session = session,
                dispatchers = dispatchers,
                onCredentials = {
                    credentials = it
                    step = STEP_REMOTE_PATH
                },
                onDismiss = onDismiss,
            )
        STEP_REMOTE_PATH ->
            NextcloudRemotePathStep(
                credentials = credentials,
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

private data class NextcloudPathDialogState(
    val currentFolder: String,
    val entries: List<NextcloudEntry>,
    val listError: String?,
    val remotePath: String,
)

@Composable
private fun NextcloudServerStep(
    server: String,
    dispatchers: AppDispatchers,
    callbacks: NextcloudServerStepCallbacks,
) {
    val onServerChange = callbacks.onServerChange
    val onStartSuccess = callbacks.onStartSuccess
    val onError = callbacks.onError
    val onDismiss = callbacks.onDismiss
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.NEXTCLOUD_TITLE) },
        text = {
            OutlinedTextField(
                value = server,
                onValueChange = onServerChange,
                label = { Text("${AppStrings.NEXTCLOUD_SERVER_URL_LABEL} (https://cloud.example.com)") },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    withContext(dispatchers.io) { runCatching { LoginFlowV2().start(server.trim()) } }
                        .onSuccess { started ->
                            context.startActivity(Intent(Intent.ACTION_VIEW, started.loginUrl.toUri()))
                            onStartSuccess(started)
                        }.onFailure { onError(it.message) }
                }
            }) { Text(AppStrings.NEXT) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    )
}

@Composable
private fun NextcloudPollStep(
    session: LoginFlowSession?,
    dispatchers: AppDispatchers,
    onCredentials: (NextcloudCredentials) -> Unit,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(session) {
        val activeSession = session ?: return@LaunchedEffect
        val flow = LoginFlowV2()
        while (isActive) {
            val result = withContext(dispatchers.io) { runCatching { flow.poll(activeSession) }.getOrNull() }
            if (result != null) {
                onCredentials(result)
                break
            }
            delay(POLL_INTERVAL_MS)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.NEXTCLOUD_LOGIN_TITLE) },
        text = { Text(AppStrings.NEXTCLOUD_LOGIN_WAIT) },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    )
}

@Composable
private fun NextcloudRemotePathStep(
    credentials: NextcloudCredentials?,
    dispatchers: AppDispatchers,
    onReady: (NextcloudCredentials, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var remotePath by remember { mutableStateOf("/Data.mdb") }
    var currentFolder by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<NextcloudEntry>>(emptyList()) }
    var listError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(credentials, currentFolder) {
        val creds = credentials ?: return@LaunchedEffect
        val client = NextcloudClient(creds.server, creds.loginName, creds.appPassword)
        withContext(dispatchers.io) { runCatching { client.list(currentFolder) } }
            .onSuccess { items ->
                entries = items.sortedWith(compareBy({ !it.isFolder }, { it.path.lowercase() }))
                listError = null
            }.onFailure {
                entries = emptyList()
                listError = it.message
            }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nextcloud") },
        text = {
            NextcloudPathDialogBody(
                state = NextcloudPathDialogState(currentFolder, entries, listError, remotePath),
                onSelectFolder = { currentFolder = it },
                onRemotePathChange = { remotePath = it },
            )
        },
        confirmButton = {
            TextButton(onClick = { credentials?.let { onReady(it, remotePath.trim()) } }) { Text(Strings.SAVE) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    )
}

@Composable
private fun NextcloudPathDialogBody(
    state: NextcloudPathDialogState,
    onSelectFolder: (String) -> Unit,
    onRemotePathChange: (String) -> Unit,
) {
    val (currentFolder, entries, listError, remotePath) = state
    Column {
        Row { Text("/$currentFolder", modifier = Modifier.padding(bottom = 4.dp)) }
        if (currentFolder.isNotEmpty()) {
            TextButton(onClick = { onSelectFolder(currentFolder.substringBeforeLast('/', "")) }) {
                Text(AppStrings.NEXTCLOUD_UP)
            }
        }
        listError?.let { Text(AppStrings.nextcloudListFailed(it)) }
        LazyColumn(modifier = Modifier.heightIn(max = 200.dp)) {
            items(entries) { entry ->
                val name = entry.path.substringAfterLast('/')
                Text(
                    (if (entry.isFolder) "📁 " else "📄 ") + name,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (entry.isFolder) onSelectFolder(entry.path) else onRemotePathChange("/${entry.path}")
                            }.padding(vertical = 8.dp),
                )
            }
        }
        OutlinedTextField(
            value = remotePath,
            onValueChange = onRemotePathChange,
            label = { Text(AppStrings.NEXTCLOUD_REMOTE_PATH_LABEL) },
            singleLine = true,
        )
    }
}
