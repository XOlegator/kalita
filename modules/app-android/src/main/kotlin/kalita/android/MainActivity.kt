// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import kalita.agent.api.RECEIPT_STATUS_PENDING
import kalita.i18n.I18n
import kalita.presentation.AndroidUiStrings
import kalita.presentation.LanguageStrings
import kotlinx.coroutines.launch

private const val WIDE_SCREEN_BREAKPOINT_DP = 600

/**
 * dev_plan.md Этап 10, FR-A1 (full) + FR-A2 (full, this срез — the day grouping/chips/search/show-
 * deleted that срез 1–2 left as a "minimal" plain list): pick a `.mdb` via the system file picker,
 * open it through [AndroidAppController], browse its journal grouped by day with daily totals,
 * filter by period/type/account/budget item/counterparty chips and free text, export a copy back
 * out. Sorting is fixed to date-descending (newest day on top) rather than the desktop grid's
 * interactive multi-sort — a deliberate scope cut for the phone screen, not an oversight.
 */
class MainActivity : ComponentActivity() {
    private lateinit var controller: AndroidAppController

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must come before super.onCreate() (the library's own documented order) — reads
        // Theme.Kalita.Starting's windowSplashScreenAnimatedIcon/postSplashScreenTheme attributes
        // from the manifest-set Activity theme and swaps back to Theme.Kalita once this hands off.
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        // Android 15+ (targetSdk 36) draws content edge-to-edge unconditionally regardless of this
        // call — explicit here so system bar icon contrast tracks the app's own light/dark choice
        // on every API level back to minSdk, not just where the OS enforces it. The actual fix for
        // content/buttons landing under the status/navigation bars is KalitaApp's safeDrawingPadding.
        enableEdgeToEdge()
        controller = AndroidAppController(filesDir, AndroidSecretStore(applicationContext))
        var startupLoading by mutableStateOf(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setKeepOnScreenCondition { startupLoading }
        }
        // FR-A1/FR-S2: "the last database opens at launch" — reopens the previous run's Nextcloud
        // location if its password is still in the SecretStore, else Data.mdb if one is in app
        // storage, instead of always starting at the picker. openIfExists() is suspend (it can hit
        // the network); startupLoading keeps the looping splash active until it finishes.
        lifecycleScope.launch {
            try {
                controller.openIfExists()
            } finally {
                startupLoading = false
            }
        }
        setContent {
            if (startupLoading) {
                LoadingSplashScreen()
            } else {
                KalitaApp(controller)
            }
        }
    }

    // Found while verifying the back-navigation fix above on a real device: finishing the
    // Activity (double-back exit, or the system killing it) left the OS file lock held, because
    // nothing ever released `controller`'s session — the process can outlive the Activity (Android
    // keeps it cached), so the lock stayed held in memory and the *next* launch in that same
    // process reopened the same database as ReadOnly, exactly as if another app had it open.
    // Rotation hit the same bug already (no config-change handling, so the Activity — and
    // `controller` with it — is destroyed and recreated from scratch on every rotation).
    override fun onDestroy() {
        controller.closeDatabase()
        super.onDestroy()
    }
}

internal data class AppDocumentLaunchers(
    val openDatabase: () -> Unit,
    val exportDatabase: () -> Unit,
    val importReceipt: () -> Unit,
)

/** FR-A8's breakpoint ("телефон — экраны, планшет — список и карточка рядом"): 600dp is Material's
 * own compact/medium width boundary — the smallest width a large phone can't reach in portrait,
 * but any 7"+ tablet does. No `material3-window-size-class` dependency for just one boolean.
 * [LocalWindowInfo]'s pixel [androidx.compose.ui.unit.IntSize], not `LocalConfiguration.screenWidthDp`
 * — Android Lint's `ConfigurationScreenWidthHeight` flags the latter as stale on multi-window/
 * foldable resizes that don't recreate the `Configuration`. */
@Composable
internal fun isWideScreen(): Boolean {
    val widthPx = LocalWindowInfo.current.containerSize.width
    val widthDp = with(LocalDensity.current) { widthPx.toDp() }
    return widthDp >= WIDE_SCREEN_BREAKPOINT_DP.dp
}

/** FR-A8's "light/dark theme, Material You": follows the system's light/dark setting (unlike the
 * plain `MaterialTheme { }` before this срез, which ignored it and always rendered light), and
 * samples the system wallpaper's dynamic color on Android 12+ ([Build.VERSION_CODES.S]) — the
 * only API level dynamic color exists on, below the app's own `minSdk` 26. */
@Composable
private fun kalitaColorScheme(darkTheme: Boolean): ColorScheme {
    val context = LocalContext.current
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> darkColorScheme()
        else -> lightColorScheme()
    }
}

@Composable
private fun KalitaApp(controller: AndroidAppController) {
    val appState by controller.state.collectAsState()
    val syncStatus by controller.syncStatus.collectAsState()
    val translationSnapshot by I18n.state.collectAsState()
    var syncing by remember { mutableStateOf(false) }
    var pickingLanguage by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val snoozedReceipts = remember { mutableSetOf<String>() }
    var receiptImportTick by remember { mutableIntStateOf(0) }

    val launchers =
        rememberAppLaunchers(
            context = context,
            controller = controller,
            onReceiptImported = { id ->
                snoozedReceipts -= id
                receiptImportTick++
            },
        )
    // FR-A7: one round trip (push the queue, pull what is newer). A no-op for databases that never sync.
    val syncNow = rememberSyncCallback(controller) { syncing = it }

    val env =
        ReadyHostEnv(
            syncStatus = syncStatus,
            syncing = syncing,
            onSync = syncNow,
            onOpenLanguage = { pickingLanguage = true },
            launchers = launchers,
            snoozedReceipts = snoozedReceipts,
            receiptImportTick = receiptImportTick,
        )
    MaterialTheme(colorScheme = kalitaColorScheme(isSystemInDarkTheme())) {
        CompositionLocalProvider(LocalTranslationRevision provides translationSnapshot.revision) {
            Surface(modifier = Modifier.fillMaxSize()) {
                if (appState is AndroidAppState.Loading) {
                    LoadingSplashScreen()
                } else {
                    KalitaMainContent(appState, controller, env) {
                        if (pickingLanguage) {
                            AndroidLanguageDialog(
                                translationSnapshot.configuredChoice,
                                {
                                    controller.setLanguageChoice(it)
                                    pickingLanguage = false
                                },
                            ) { pickingLanguage = false }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberSyncCallback(
    controller: AndroidAppController,
    onSyncingChange: (Boolean) -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    return {
        if (!running) {
            scope.launch {
                running = true
                onSyncingChange(true)
                try {
                    controller.syncNow()
                } finally {
                    running = false
                    onSyncingChange(false)
                }
            }
        }
    }
}

@Composable
private fun KalitaMainContent(
    appState: AndroidAppState,
    controller: AndroidAppController,
    env: ReadyHostEnv,
    overlay: @Composable () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        KalitaScreenContent(appState, controller, env)
        overlay()
    }
}

@Composable
private fun KalitaScreenContent(
    appState: AndroidAppState,
    controller: AndroidAppController,
    env: ReadyHostEnv,
) {
    when (appState) {
        is AndroidAppState.Loading -> LoadingSplashScreen()
        is AndroidAppState.NoDatabase ->
            OpenPrompt(onOpen = env.launchers.openDatabase, onOpenLanguage = env.onOpenLanguage)
        is AndroidAppState.Error ->
            OpenPrompt(env.launchers.openDatabase, env.onOpenLanguage, appState.message)
        is AndroidAppState.Ready -> KalitaReadyHost(controller = controller, state = appState, env = env)
    }
}

@Composable
private fun rememberAppLaunchers(
    context: Context,
    controller: AndroidAppController,
    onReceiptImported: (String) -> Unit,
): AppDocumentLaunchers {
    val pickDatabase =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { picked ->
                context.contentResolver.openInputStream(picked)?.use { controller.importAndOpen(it) }
            }
        }
    val exportDatabase =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-msaccess")) { uri ->
            uri?.let { target ->
                context.contentResolver.openOutputStream(target)?.use { controller.exportTo(it) }
            }
        }
    val importReceipt =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val imported =
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { controller.importReceipt(it) }
                }.getOrNull()
            when {
                imported == null ->
                    Toast.makeText(context, AndroidUiStrings.INVALID_RECEIPT_FILE, Toast.LENGTH_LONG).show()
                imported.status != RECEIPT_STATUS_PENDING ->
                    Toast.makeText(context, AndroidUiStrings.RECEIPT_ALREADY_PROCESSED, Toast.LENGTH_LONG).show()
                else -> onReceiptImported(imported.id)
            }
        }
    return AppDocumentLaunchers(
        openDatabase = { pickDatabase.launch(arrayOf("*/*")) },
        exportDatabase = { exportDatabase.launch("Data.mdb") },
        importReceipt = { importReceipt.launch(arrayOf("*/*")) },
    )
}

@Composable
private fun OpenPrompt(
    onOpen: () -> Unit,
    onOpenLanguage: () -> Unit,
    error: String? = null,
) {
    check(LocalTranslationRevision.current >= 0L)
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Kalita", style = MaterialTheme.typography.headlineLarge)
        if (error != null) {
            Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Button(onClick = onOpen) { Text(AndroidUiStrings.OPEN_DATABASE_BUTTON) }
        TextButton(onClick = onOpenLanguage) { Text(LanguageStrings.MENU_LANGUAGE) }
    }
}
