// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kalita.i18n.I18n
import kalita.sync.NextcloudCredentials
import kotlinx.coroutines.launch

/**
 * Orchestrates the Android first-launch / no-database state (approved Penpot boards A1–A5):
 * combined welcome screen (language + local/Nextcloud actions) → template & safe path creation
 * screen → 3-step Nextcloud wizard (open or create in cloud).
 */
@Composable
internal fun FirstLaunchHost(
    controller: AndroidAppController,
    env: ReadyHostEnv,
    error: String? = null,
) {
    val translationSnapshot by I18n.state.collectAsState()
    val scope = rememberCoroutineScope()
    var showingCreateLocal by remember { mutableStateOf(false) }
    var nextcloudMode by remember { mutableStateOf<NextcloudSetupMode?>(null) }
    var pendingCloudCreate by remember { mutableStateOf<Pair<NextcloudCredentials, String>?>(null) }

    BackHandler(enabled = showingCreateLocal || pendingCloudCreate != null) {
        showingCreateLocal = false
        pendingCloudCreate = null
    }

    val cloudTarget = pendingCloudCreate
    if (showingCreateLocal || cloudTarget != null) {
        FirstLaunchCreateStep(
            controller = controller,
            env = env,
            cloudTarget = cloudTarget,
            onDone = {
                showingCreateLocal = false
                pendingCloudCreate = null
            },
        )
    } else {
        FirstLaunchScreen(
            selectedLanguageChoice = translationSnapshot.configuredChoice,
            callbacks =
                FirstLaunchCallbacks(
                    onSelectLanguage = controller::setLanguageChoice,
                    onCreateLocal = { showingCreateLocal = true },
                    onOpenLocal = env.launchers.openDatabase,
                    onOpenNextcloud = { nextcloudMode = NextcloudSetupMode.OpenFromNextcloud },
                    onCreateNextcloud = { nextcloudMode = NextcloudSetupMode.CreateInNextcloud },
                ),
            error = error,
            nextcloudAvailable = true,
        )
    }

    nextcloudMode?.let { mode ->
        NextcloudSetupDialog(
            initialMode = mode,
            onDismiss = { nextcloudMode = null },
            onReady = { credentials, remotePath, chosenMode ->
                nextcloudMode = null
                when (chosenMode) {
                    NextcloudSetupMode.OpenFromNextcloud ->
                        scope.launch { controller.openFromNextcloud(credentials, remotePath) }
                    NextcloudSetupMode.CreateInNextcloud ->
                        pendingCloudCreate = credentials to remotePath
                    NextcloudSetupMode.MoveToNextcloud -> Unit
                }
            },
        )
    }
}

@Composable
private fun FirstLaunchCreateStep(
    controller: AndroidAppController,
    env: ReadyHostEnv,
    cloudTarget: Pair<NextcloudCredentials, String>?,
    onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val proposedLabel =
        cloudTarget?.second
            ?: controller
                .proposeNewLocalDatabaseFile()
                .toRelativeString(controller.filesDir)
                .replace('\\', '/')
    CreateDatabaseScreen(
        proposedPathLabel = proposedLabel,
        isCloudTarget = cloudTarget != null,
        callbacks =
            CreateDatabaseCallbacks(
                onBack = onDone,
                onChangeLanguage = env.onOpenLanguage,
                onCreate = { template, lang ->
                    onDone()
                    if (cloudTarget != null) {
                        scope.launch {
                            controller.createInNextcloud(cloudTarget.first, cloudTarget.second, template, lang)
                        }
                    } else {
                        controller.createLocalDatabase(template, lang)
                    }
                },
            ),
    )
}
