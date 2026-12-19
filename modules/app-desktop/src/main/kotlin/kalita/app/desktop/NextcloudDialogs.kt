// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QTimer
import io.qt.core.QUrl
import io.qt.gui.QDesktopServices
import io.qt.widgets.QButtonGroup
import io.qt.widgets.QDialog
import io.qt.widgets.QFrame
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QInputDialog
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QListWidget
import io.qt.widgets.QListWidgetItem
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QRadioButton
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.AppStrings
import kalita.presentation.OnboardingStrings
import kalita.presentation.Strings
import kalita.storage.mdb.NewDatabasePaths
import kalita.sync.LoginFlowSession
import kalita.sync.LoginFlowV2
import kalita.sync.NextcloudClient
import kalita.sync.NextcloudCredentials
import kalita.sync.NextcloudEntry
import java.io.IOException

/** Mode of the desktop 3-step Nextcloud wizard (Penpot boards D3–D5). */
enum class NextcloudWizardMode {
    OPEN_EXISTING,
    CREATE_NEW,
    MOVE_EXISTING,
}

/** Final selection returned by the 3-step Nextcloud wizard. */
data class NextcloudWizardResult(
    val credentials: NextcloudCredentials,
    val remotePath: String,
    val mode: NextcloudWizardMode,
)

/**
 * Runs the 3-step Nextcloud wizard (Penpot boards D3–D5):
 * 1. Server URL input → start Login Flow v2.
 * 2. Browser sign-in wait with "Open page again" and "Back".
 * 3. WebDAV folder browser with Open/Create mode switch, "+ New folder", and automatic
 *    timestamped subfolder protection when `Data.mdb` already exists.
 */
fun promptNextcloudWizard(
    parent: QWidget,
    lastServer: String?,
    initialMode: NextcloudWizardMode,
): NextcloudWizardResult? {
    var server = lastServer.orEmpty()
    var finalResult: NextcloudWizardResult? = null
    var done = false
    while (!done) {
        val started = promptNextcloudServer(parent, server, initialMode)
        if (started == null) {
            done = true
        } else {
            server = started.first
            val outcome = runLoginAndBrowseSteps(parent, server, started.second, initialMode)
            if (!outcome.goBack) {
                finalResult = outcome.result
                done = true
            }
        }
    }
    return finalResult
}

private data class StepOutcome(
    val result: NextcloudWizardResult?,
    val goBack: Boolean,
)

private fun runLoginAndBrowseSteps(
    parent: QWidget,
    server: String,
    session: LoginFlowSession,
    initialMode: NextcloudWizardMode,
): StepOutcome {
    QDesktopServices.openUrl(QUrl(session.loginUrl))
    val waitDialog = WaitForLoginDialog(parent, server, session)
    val waitCode = waitDialog.exec()
    val creds = waitDialog.credentials
    return when {
        waitDialog.wentBack -> StepOutcome(null, goBack = true)
        waitCode != QDialog.DialogCode.Accepted.value() || creds == null -> StepOutcome(null, goBack = false)
        else -> {
            val client = NextcloudClient(creds.server, creds.loginName, creds.appPassword)
            val browser = NextcloudBrowserDialog(parent, client, creds, initialMode)
            val browseCode = browser.exec()
            val path = browser.selectedPath
            when {
                browser.wentBack -> StepOutcome(null, goBack = true)
                browseCode == QDialog.DialogCode.Accepted.value() && path != null ->
                    StepOutcome(NextcloudWizardResult(creds, path, browser.activeMode), goBack = false)
                else -> StepOutcome(null, goBack = false)
            }
        }
    }
}

private fun promptNextcloudServer(
    parent: QWidget,
    initialServer: String,
    mode: NextcloudWizardMode,
): Pair<String, LoginFlowSession>? {
    val dialog = NextcloudServerDialog(parent, initialServer, mode)
    return if (dialog.exec() == QDialog.DialogCode.Accepted.value()) {
        dialog.startedSession
    } else {
        null
    }
}

/** Step 1 dialog: server URL input with mode indicator (Penpot board D3). */
internal class NextcloudServerDialog(
    parent: QWidget?,
    initialServer: String,
    mode: NextcloudWizardMode,
) : QDialog(parent) {
    internal val serverEdit = QLineEdit(initialServer)
    internal val signInButton = QPushButton(OnboardingStrings.NC_SIGN_IN_BROWSER)
    internal val cancelButton = QPushButton(Strings.CANCEL)
    var startedSession: Pair<String, LoginFlowSession>? = null
        private set

    init {
        setWindowTitle("${OnboardingStrings.NC_CONNECT_TITLE} — Kalita")
        resize(SERVER_DIALOG_WIDTH, SERVER_DIALOG_HEIGHT)
        val root = QVBoxLayout(this)
        val top = QHBoxLayout()
        val step = QLabel(OnboardingStrings.stepBadge(1, TOTAL_STEPS))
        step.setStyleSheet("color: ${accentTextColor()}; font-weight: bold; font-size: 11px;")
        val modeLabel = QLabel(modeTitle(mode))
        modeLabel.setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        top.addWidget(step)
        top.addStretch(1)
        top.addWidget(modeLabel)
        root.addLayout(top)

        root.addWidget(QLabel("${AppStrings.NEXTCLOUD_SERVER_URL_LABEL}:"))
        serverEdit.setPlaceholderText("https://cloud.example.com")
        root.addWidget(serverEdit)

        val hint = QLabel(OnboardingStrings.NC_SERVER_HINT)
        hint.setWordWrap(true)
        hint.setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
        root.addWidget(hint)
        root.addStretch(1)

        val buttons = QHBoxLayout()
        buttons.addStretch(1)
        signInButton.applyAccentButtonStyle(defaultButton = true)
        signInButton.clicked.connect(QMetaObject.Slot0 { onStartLogin() })
        cancelButton.clicked.connect(QMetaObject.Slot0 { reject() })
        buttons.addWidget(signInButton)
        buttons.addWidget(cancelButton)
        root.addLayout(buttons)
    }

    private fun onStartLogin() {
        val server = serverEdit.text().trim()
        if (server.isEmpty()) return
        try {
            startedSession = server to LoginFlowV2().start(server)
            accept()
        } catch (e: IOException) {
            QMessageBox.critical(this, AppStrings.NEXTCLOUD_TITLE, AppStrings.nextcloudStartFailed(e.message))
        } catch (e: IllegalStateException) {
            QMessageBox.critical(this, AppStrings.NEXTCLOUD_TITLE, AppStrings.nextcloudStartFailed(e.message))
        } catch (e: IllegalArgumentException) {
            QMessageBox.critical(this, AppStrings.NEXTCLOUD_TITLE, AppStrings.nextcloudStartFailed(e.message))
        }
    }
}

/** Step 2 dialog: waiting on browser Login Flow v2 confirmation (Penpot board D4). */
internal class WaitForLoginDialog(
    parent: QWidget?,
    server: String,
    private val session: LoginFlowSession,
) : QDialog(parent) {
    private val flow = LoginFlowV2()
    private val timer = QTimer(this)
    var credentials: NextcloudCredentials? = null
        private set
    var wentBack: Boolean = false
        private set

    init {
        setWindowTitle("${AppStrings.NEXTCLOUD_LOGIN_TITLE} — Kalita")
        resize(SERVER_DIALOG_WIDTH, SERVER_DIALOG_HEIGHT)
        val layout = QVBoxLayout(this)
        val step = QLabel(OnboardingStrings.stepBadge(2, TOTAL_STEPS))
        step.setStyleSheet("color: ${accentTextColor()}; font-weight: bold; font-size: 11px;")
        layout.addWidget(step)

        val card = QFrame().apply { setFrameShape(QFrame.Shape.StyledPanel) }
        val cardBox = QVBoxLayout(card)
        val title = QLabel(AppStrings.NEXTCLOUD_LOGIN_WAIT).apply { setStyleSheet("font-weight: bold;") }
        val details =
            QLabel("$server\n${OnboardingStrings.NC_WAIT_DETAILS}").apply {
                setWordWrap(true)
                setStyleSheet("color: ${mutedTextColor()}; font-size: 11px;")
            }
        cardBox.addWidget(title)
        cardBox.addWidget(details)
        layout.addWidget(card)
        layout.addStretch(1)

        val buttons = QHBoxLayout()
        val reopenButton = QPushButton(OnboardingStrings.NC_REOPEN_BROWSER)
        reopenButton.clicked.connect(QMetaObject.Slot0 { QDesktopServices.openUrl(QUrl(session.loginUrl)) })
        val backButton = QPushButton("← ${AppStrings.BACK}")
        backButton.clicked.connect(
            QMetaObject.Slot0 {
                timer.stop()
                wentBack = true
                reject()
            },
        )
        val cancelButton = QPushButton(Strings.CANCEL)
        cancelButton.clicked.connect(
            QMetaObject.Slot0 {
                timer.stop()
                reject()
            },
        )
        buttons.addWidget(reopenButton)
        buttons.addStretch(1)
        buttons.addWidget(backButton)
        buttons.addWidget(cancelButton)
        layout.addLayout(buttons)

        timer.setInterval(POLL_INTERVAL_MS)
        timer.timeout.connect(this::poll)
        timer.start()
    }

    private fun poll() {
        val result =
            try {
                Result.success(flow.poll(session))
            } catch (e: IOException) {
                Result.failure(e)
            } catch (e: IllegalStateException) {
                Result.failure(e)
            } catch (e: IllegalArgumentException) {
                Result.failure(e)
            }
        result
            .onSuccess { creds ->
                if (creds != null) {
                    timer.stop()
                    credentials = creds
                    accept()
                }
            }.onFailure { err ->
                timer.stop()
                QMessageBox.critical(this, AppStrings.NEXTCLOUD_TITLE, AppStrings.nextcloudPollFailed(err.message))
                reject()
            }
    }
}

/**
 * Step 3 dialog: WebDAV folder browser supporting Open/Create mode switching, "+ New folder",
 * and automatic timestamped subfolder suggestion when `Data.mdb` already exists (Penpot board D5).
 */
internal class NextcloudBrowserDialog(
    parent: QWidget?,
    private val client: NextcloudClient,
    credentials: NextcloudCredentials,
    initialMode: NextcloudWizardMode,
) : QDialog(parent) {
    private val folderLabel = QLabel()
    private val list = QListWidget()
    private val pathLabel = QLabel()
    private val pathField = QLineEdit()
    private val safetyLabel = QLabel()
    private val confirmButton = QPushButton()
    private val openRadio = QRadioButton(OnboardingStrings.NC_MODE_OPEN)
    private val createRadio = QRadioButton(OnboardingStrings.NC_MODE_CREATE)

    private var currentFolder: String = ""
    private var entries: List<NextcloudEntry> = emptyList()
    var activeMode: NextcloudWizardMode = initialMode
        private set
    var selectedPath: String? = null
        private set
    var wentBack: Boolean = false
        private set

    init {
        setWindowTitle("${AppStrings.NEXTCLOUD_TITLE} — Kalita")
        resize(BROWSER_WIDTH, BROWSER_HEIGHT)
        setupUi(credentials, initialMode)
        refreshListing()
    }

    private fun setupUi(
        credentials: NextcloudCredentials,
        initialMode: NextcloudWizardMode,
    ) {
        val layout = QVBoxLayout(this)
        val top = QHBoxLayout()
        val step = QLabel(OnboardingStrings.stepBadge(TOTAL_STEPS, TOTAL_STEPS))
        step.setStyleSheet("color: ${accentTextColor()}; font-weight: bold; font-size: 11px;")
        val host =
            credentials.server
                .removePrefix("https://")
                .removePrefix("http://")
                .trimEnd('/')
        val account = QLabel("✓ ${credentials.loginName}@$host")
        account.setStyleSheet("color: ${successTextColor()}; font-weight: bold; font-size: 11px;")
        top.addWidget(step)
        top.addStretch(1)
        top.addWidget(account)
        layout.addLayout(top)

        if (initialMode != NextcloudWizardMode.MOVE_EXISTING) {
            layout.addWidget(buildModeBar(initialMode))
        }
        val navRow = QHBoxLayout()
        val upButton = QPushButton(AppStrings.NEXTCLOUD_UP)
        upButton.clicked.connect(
            QMetaObject.Slot0 {
                if (currentFolder.isNotEmpty()) {
                    currentFolder = currentFolder.substringBeforeLast('/', "")
                    refreshListing()
                }
            },
        )
        val newFolderButton = QPushButton(OnboardingStrings.NC_NEW_FOLDER)
        newFolderButton.clicked.connect(QMetaObject.Slot0 { onCreateFolder() })
        navRow.addWidget(upButton)
        navRow.addWidget(folderLabel, 1)
        navRow.addWidget(newFolderButton)
        layout.addLayout(navRow)
        list.itemClicked.connect(this::onItemClicked)
        list.itemDoubleClicked.connect(this::onItemDoubleClicked)
        layout.addWidget(list, 1)
        layout.addWidget(pathLabel)
        layout.addWidget(pathField)

        safetyLabel.setWordWrap(true)
        safetyLabel.setStyleSheet("color: ${successTextColor()}; font-size: 11px;")
        layout.addWidget(safetyLabel)
        layout.addLayout(buildButtons())
        updateModeLabels()
    }

    private fun buildModeBar(initialMode: NextcloudWizardMode): QFrame {
        val frame = QFrame().apply { setFrameShape(QFrame.Shape.StyledPanel) }
        val row = QHBoxLayout(frame)
        val group = QButtonGroup(this)
        group.addButton(openRadio)
        group.addButton(createRadio)
        openRadio.setChecked(initialMode == NextcloudWizardMode.OPEN_EXISTING)
        createRadio.setChecked(initialMode == NextcloudWizardMode.CREATE_NEW)
        openRadio.toggled.connect(
            QMetaObject.Slot1<Boolean> { checked ->
                if (checked) {
                    activeMode = NextcloudWizardMode.OPEN_EXISTING
                    updateModeLabels()
                    suggestPathForCurrentFolder()
                }
            },
        )
        createRadio.toggled.connect(
            QMetaObject.Slot1<Boolean> { checked ->
                if (checked) {
                    activeMode = NextcloudWizardMode.CREATE_NEW
                    updateModeLabels()
                    suggestPathForCurrentFolder()
                }
            },
        )
        row.addWidget(openRadio)
        row.addWidget(createRadio)
        row.addStretch(1)
        return frame
    }

    private fun buildButtons(): QHBoxLayout {
        val row = QHBoxLayout()
        val backButton = QPushButton("← ${AppStrings.BACK}")
        backButton.clicked.connect(
            QMetaObject.Slot0 {
                wentBack = true
                reject()
            },
        )
        confirmButton.applyAccentButtonStyle(defaultButton = true)
        confirmButton.clicked.connect(QMetaObject.Slot0 { onConfirm() })
        val cancelButton = QPushButton(Strings.CANCEL)
        cancelButton.clicked.connect(QMetaObject.Slot0 { reject() })
        row.addWidget(backButton)
        row.addStretch(1)
        row.addWidget(confirmButton)
        row.addWidget(cancelButton)
        return row
    }

    private fun refreshListing() {
        folderLabel.setText("/$currentFolder")
        list.clear()
        entries =
            try {
                client.list(currentFolder).sortedWith(compareBy({ !it.isFolder }, { it.path.lowercase() }))
            } catch (e: IOException) {
                list.addItem(AppStrings.nextcloudListFailed(e.message))
                emptyList()
            } catch (e: IllegalStateException) {
                list.addItem(AppStrings.nextcloudListFailed(e.message))
                emptyList()
            } catch (e: IllegalArgumentException) {
                list.addItem(AppStrings.nextcloudListFailed(e.message))
                emptyList()
            }
        for (entry in entries) {
            val name = entry.path.substringAfterLast('/')
            list.addItem((if (entry.isFolder) "📁 " else "📄 ") + name)
        }
        suggestPathForCurrentFolder()
    }

    private fun suggestPathForCurrentFolder() {
        val names = entries.map { it.path.substringAfterLast('/') }
        val hasExisting = names.any { it.equals(NewDatabasePaths.DATABASE_FILE_NAME, ignoreCase = true) }
        if (activeMode == NextcloudWizardMode.OPEN_EXISTING) {
            val existing =
                entries.firstOrNull {
                    !it.isFolder &&
                        it.path.substringAfterLast('/').equals(NewDatabasePaths.DATABASE_FILE_NAME, ignoreCase = true)
                }
            val fallback = if (currentFolder.isEmpty()) "/Data.mdb" else "/$currentFolder/Data.mdb"
            pathField.setText(existing?.let { "/${it.path}" } ?: fallback)
            safetyLabel.setVisible(false)
        } else {
            val proposed = NewDatabasePaths.proposeRemoteDatabasePath(currentFolder, names)
            pathField.setText(proposed)
            safetyLabel.setText("✓ ${OnboardingStrings.NC_SAFE_SUBFOLDER_NOTE}")
            safetyLabel.setVisible(hasExisting)
        }
    }

    private fun updateModeLabels() {
        pathLabel.setText(
            if (activeMode == NextcloudWizardMode.OPEN_EXISTING) {
                AppStrings.NEXTCLOUD_REMOTE_PATH_LABEL
            } else {
                OnboardingStrings.NC_NEW_PATH_LABEL
            },
        )
        confirmButton.setText(
            when (activeMode) {
                NextcloudWizardMode.OPEN_EXISTING -> OnboardingStrings.NC_OPEN_SELECTED
                NextcloudWizardMode.CREATE_NEW -> OnboardingStrings.NC_NEXT_CHOOSE_TEMPLATE
                NextcloudWizardMode.MOVE_EXISTING -> OnboardingStrings.NC_UPLOAD_MOVE
            },
        )
    }

    private fun onCreateFolder() {
        val name =
            QInputDialog
                .getText(
                    this,
                    OnboardingStrings.NC_NEW_FOLDER,
                    OnboardingStrings.NC_NEW_FOLDER_PROMPT,
                    QLineEdit.EchoMode.Normal,
                    NewDatabasePaths.formatTimestampFolder(),
                )?.trim()
                ?.trim('/')
                .orEmpty()
        if (name.isEmpty()) return
        val fullPath = if (currentFolder.isEmpty()) name else "$currentFolder/$name"
        try {
            client.mkcol(fullPath)
            currentFolder = fullPath
            refreshListing()
        } catch (e: IOException) {
            QMessageBox.critical(this, AppStrings.NEXTCLOUD_TITLE, AppStrings.nextcloudListFailed(e.message))
        }
    }

    private fun onItemClicked(item: QListWidgetItem) {
        val entry = entries.getOrNull(list.row(item)) ?: return
        if (!entry.isFolder && activeMode == NextcloudWizardMode.OPEN_EXISTING) {
            pathField.setText("/${entry.path}")
        }
    }

    private fun onItemDoubleClicked(item: QListWidgetItem) {
        val entry = entries.getOrNull(list.row(item)) ?: return
        if (entry.isFolder) {
            currentFolder = entry.path
            refreshListing()
        } else if (activeMode == NextcloudWizardMode.OPEN_EXISTING) {
            pathField.setText("/${entry.path}")
            onConfirm()
        }
    }

    private fun onConfirm() {
        val path = pathField.text().trim().trim('/')
        if (path.isEmpty()) return
        selectedPath = "/$path"
        accept()
    }
}

private fun modeTitle(mode: NextcloudWizardMode): String =
    when (mode) {
        NextcloudWizardMode.OPEN_EXISTING -> OnboardingStrings.NC_MODE_OPEN
        NextcloudWizardMode.CREATE_NEW -> OnboardingStrings.NC_MODE_CREATE
        NextcloudWizardMode.MOVE_EXISTING -> OnboardingStrings.NC_MODE_MOVE
    }

private const val TOTAL_STEPS = 3
private const val POLL_INTERVAL_MS = 2000
private const val SERVER_DIALOG_WIDTH = 480
private const val SERVER_DIALOG_HEIGHT = 250
private const val BROWSER_WIDTH = 560
private const val BROWSER_HEIGHT = 480
