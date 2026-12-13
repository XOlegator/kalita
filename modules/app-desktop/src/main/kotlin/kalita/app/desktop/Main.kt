// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QLocale
import io.qt.gui.QGuiApplication
import io.qt.gui.QIcon
import io.qt.gui.QPixmap
import io.qt.widgets.QApplication
import io.qt.widgets.QFileDialog
import io.qt.widgets.QMessageBox
import kalita.i18n.ExternalTranslations
import kalita.i18n.I18n
import kalita.presentation.AppStrings
import kalita.presentation.KalitaTranslations
import kalita.presentation.LanguageStrings
import kalita.storage.mdb.countOperations
import kalita.storage.mdb.createDemoFixture
import java.io.File
import java.nio.file.Files
import kotlin.system.exitProcess

/**
 * The `kalita` CLI's own top-level subcommands (dev_plan.md §12.12/§12.17, kept in sync with
 * `app-cli`'s `RootCommand.subcommands(...)`): the installed `kalita` binary is both the terminal
 * CLI/MCP server and the GUI launcher (§12.12's "Устанавливается вместе с программой (команда
 * `kalita` в PATH)") — `kalita mcp --db ... --connection ...` must run the stdio MCP server, not pop
 * up a file-open dialog, which is what plainly ignoring unknown args used to do here.
 */
private val CLI_SUBCOMMANDS =
    setOf(
        "context",
        "resolve",
        "op",
        "balance",
        "summary",
        "inbox",
        "dict",
        "undo",
        "receipt",
        "agent",
        "schema",
        "mcp",
        "xcash",
        "rates",
        "version",
    )

/** The CLI's options that work without a subcommand. */
private val CLI_OPTIONS = setOf("--help", "-h", "--version", "-V")

/** Long options the GUI itself understands; every other one is refused (see [launchOf]). */
private val GUI_OPTIONS = setOf("--self-test")

/** What [main] does with its arguments before Qt is initialized. */
internal sealed interface Launch {
    /** The CLI handles them; [exitCode] is what it returned. */
    data class Cli(
        val exitCode: Int,
    ) : Launch

    /** An option nobody knows: refused instead of opening a window the person did not ask for. */
    data class Refused(
        val message: String,
    ) : Launch

    /** Start the desktop program. */
    data object Gui : Launch
}

/**
 * The decision [main] acts on, without Qt so that it can be tested: a recognized CLI subcommand or
 * option goes to [cli] whole; a `--long` option that is neither the CLI's nor the GUI's is an
 * error — before, `kalita --version` started a second instance of the window, which opened the
 * last database and blocked on a warning while the shell that called it waited; anything else
 * (no args, Qt's own single-dash flags, `--self-test`) starts the GUI.
 */
internal fun launchOf(
    args: List<String>,
    cli: (List<String>) -> Int,
): Launch {
    val first = args.firstOrNull()
    val unknown = args.firstOrNull { it.startsWith("--") && it !in GUI_OPTIONS }
    return when {
        first in CLI_SUBCOMMANDS || first in CLI_OPTIONS -> Launch.Cli(cli(args))
        unknown != null ->
            Launch.Refused(
                AppStrings.cliUnknownOption(unknown),
            )
        else -> Launch.Gui
    }
}

/**
 * Entry point of the desktop shell (dev_plan.md §9.9, stage 3).
 *
 * Startup flow (FR-2, FR-S2):
 * 1. If the last-opened location was Nextcloud and its password is still in the SecretStore →
 *    reopen it (`MainWindow.tryOpenLastNextcloud`).
 * 2. Else, if a last-opened local database is saved in settings and the file exists → open it.
 * 3. If both of those fail or neither applies → show the open-file dialog.
 * 4. `--self-test`: open a generated fixture, verify, and exit without the event loop.
 *
 * A recognized CLI subcommand or option dispatches to the CLI entirely before Qt is even
 * initialized — no display/QT_PLUGIN_PATH is needed to run `kalita mcp` or `kalita context --json`
 * headlessly. An unknown `--long` option is refused with a message (see [launchOf]). Anything else
 * (typically no args, or a Qt flag like `-platform`) falls through to the GUI exactly as before.
 */
fun main(args: Array<String>) {
    when (val launch = launchOf(args.toList()) { kalita.app.cli.run(it, System.out, System.err) }) {
        is Launch.Cli -> exitProcess(launch.exitCode)
        is Launch.Refused -> {
            System.err.println(launch.message)
            exitProcess(2)
        }
        Launch.Gui -> Unit
    }

    QApplication.initialize(args)

    if ("--self-test" in args) {
        selfTest()
        return
    }

    QApplication.setOrganizationName("kalita")
    QApplication.setApplicationName("Kalita")
    // Without these, a window-manager task preview (e.g. KWin's) shows the raw process name
    // ("java") as the bold heading over the window title — desktopFileName is Qt's own hook for
    // telling it which installed .desktop entry (packaging/linux/kalita.desktop → "kalita") this
    // window belongs to, so it can read that entry's proper name and icon regardless of how the
    // process was actually launched; applicationDisplayName and the window icon below are the
    // fallback for when no such entry is installed (a dev `:run`, Windows, a fresh checkout).
    QGuiApplication.setDesktopFileName("kalita")
    QGuiApplication.setApplicationDisplayName("Kalita")
    loadAppIcon()?.let { QApplication.setWindowIcon(it) }

    val settings = AppSettings.default()
    val translationWarnings = initializeDesktopLocalization(settings)
    val controller = AppController(settings)
    val window = MainWindow(controller, settings)

    val lastPath = settings.lastDatabasePath
    if (window.tryOpenLastNextcloud()) {
        // Opened the remembered Nextcloud location (FR-S2) — same priority local open would get.
    } else if (lastPath != null && File(lastPath).isFile) {
        window.openFile(File(lastPath))
    } else {
        if (lastPath != null) {
            QMessageBox.warning(
                window,
                AppStrings.FILE_NOT_FOUND_TITLE,
                AppStrings.lastDbNotFound(lastPath),
            )
        }
        promptOpen(window)
    }

    window.show()
    if (translationWarnings.isNotEmpty()) {
        QMessageBox.warning(window, LanguageStrings.DIALOG_TITLE, translationWarnings.joinToString("\n"))
    }
    QApplication.exec()
    QApplication.shutdown()
}

internal fun initializeDesktopLocalization(settings: AppSettings): List<String> {
    KalitaTranslations.ensureInitialized()
    val errors = ExternalTranslations.loadDirectory(settings.translationsDir)
    I18n.setLanguage(settings.language)
    QLocale.setDefault(QLocale(I18n.currentLocale.toLanguageTag()))
    return errors.map { err -> LanguageStrings.loadWarning(err.filePath.fileName.toString(), err.reason) }
}

/** The same icon Linux packaging installs (`packaging/linux/kalita.png`), bundled as a plain
 * classpath resource — `app-desktop/build.gradle.kts` wires that same source directory in as a
 * resources `srcDir` precisely so one file serves both. `null` if it's ever missing, rather than
 * failing startup over a taskbar icon. */
private fun loadAppIcon(): QIcon? {
    val bytes = ClassLoader.getSystemResourceAsStream("kalita.png")?.use { it.readBytes() } ?: return null
    val pixmap = QPixmap()
    return if (pixmap.loadFromData(bytes)) QIcon(pixmap) else null
}

private const val SELF_TEST_EXPECTED_OPS = 9

private fun promptOpen(window: MainWindow) {
    val dialogResult =
        QFileDialog.getOpenFileName(
            window,
            AppStrings.OPEN_DB_DIALOG_TITLE,
            System.getProperty("user.home"),
            AppStrings.MDB_FILE_FILTER,
        )
    val path = dialogResult?.result
    if (!path.isNullOrEmpty()) {
        window.openFile(File(path))
    }
}

/**
 * `--self-test` (dev_plan.md §13.3): generates a fixture, opens it through the full stack
 * (storage-mdb → storage-local → AppController), and exits. Used by `package-smoke` in CI.
 */
private fun selfTest() {
    // Stage 7 added bare QSettings() writes (header/pin/sort/filter state) alongside the window
    // geometry ones — isolate every one of them under a throwaway, run-unique name so repeated
    // self-test runs neither pollute nor read back a real `~/.config/kalita` and stay idempotent.
    QApplication.setOrganizationName("kalita-selftest")
    QApplication.setApplicationName("kalita-selftest-${System.nanoTime()}")

    val fixture = Files.createTempFile("kalita-selftest-", ".mdb").toFile()
    fixture.deleteOnExit()
    createDemoFixture(fixture, operationCount = 12)
    val operationCount = countOperations(fixture)
    println("kalita self-test: fixture $fixture, $operationCount operations in MDB")
    check(operationCount == SELF_TEST_EXPECTED_OPS) {
        "expected $SELF_TEST_EXPECTED_OPS operations after soft-delete filtering, got $operationCount"
    }

    val settings = AppSettings(Files.createTempDirectory("kalita-selftest-cfg"))
    initializeDesktopLocalization(settings)
    val controller = AppController(settings)
    when (val result = controller.openDatabase(fixture)) {
        is OpenResult.Success -> {
            val state = controller.state.value as AppState.Ready
            val domainOps = state.dataset.operations.count { !it.deleted }
            println("kalita self-test: domain has $domainOps non-deleted operations, readOnly=${result.readOnly}")
            check(domainOps == SELF_TEST_EXPECTED_OPS) {
                "expected $SELF_TEST_EXPECTED_OPS domain operations, got $domainOps"
            }
        }
        is OpenResult.Failure -> error("self-test open failed: ${result.message}")
    }

    // Builds the real window (menus, grid, every dock panel including the stage 6 filter panels)
    // to catch anything that only breaks once Qt actually constructs the widget tree.
    val window = MainWindow(controller, settings)
    window.updateFromState()
    println("kalita self-test: main window built")

    selfTestPanelsAndLayout(controller, settings)

    controller.closeDatabase()
    println("kalita self-test: OK")
    QApplication.shutdown()
}

/**
 * Stage 7 (FR-41…FR-43): exercises pin/hide/named-view round-tripping directly — not through
 * [JournalGrid]'s own `Q*Dialog`-based entry points, which would block forever under
 * `QT_QPA_PLATFORM=offscreen` with no one to click them.
 */
private fun selfTestPanelsAndLayout(
    controller: AppController,
    settings: AppSettings,
) {
    val grid = JournalGrid(controller, settings)
    grid.refreshData()

    grid.columns.togglePin(kalita.core.JournalColumn.Date)
    grid.columns.hideColumn(kalita.core.JournalColumn.Comment)
    val view = grid.captureView("self-test")
    check(view.pinnedColumns == listOf("Date")) { "expected Date pinned, got ${view.pinnedColumns}" }
    grid.columns.showAllColumns()
    grid.applyView(view)
    println("kalita self-test: pin/hide/named-view round-trip OK")

    grid.persistState()
    val reopened = JournalGrid(controller, settings)
    reopened.refreshData()
    println("kalita self-test: per-screen layout persistence OK")
}
