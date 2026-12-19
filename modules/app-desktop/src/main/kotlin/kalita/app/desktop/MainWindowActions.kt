// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.Qt
import io.qt.widgets.QCheckBox
import io.qt.widgets.QDialog
import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QDockWidget
import io.qt.widgets.QFileDialog
import io.qt.widgets.QMessageBox
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.AppStrings
import kalita.presentation.Strings
import java.io.File

internal fun setupMainWindowDocks(window: MainWindow) {
    fun dock(
        id: DockId,
        title: String,
        objectName: String,
        widget: QWidget,
        area: Qt.DockWidgetArea,
    ): QDockWidget =
        QDockWidget(title, window).also { d ->
            d.setWidget(widget)
            d.setObjectName(objectName)
            d.setFeatures(
                QDockWidget.DockWidgetFeature.DockWidgetClosable,
                QDockWidget.DockWidgetFeature.DockWidgetMovable,
                QDockWidget.DockWidgetFeature.DockWidgetFloatable,
            )
            d.setAllowedAreas(Qt.DockWidgetArea.AllDockWidgetAreas)
            window.dockWidgets[id] = d
            window.addDockWidget(area, d)
        }

    val saldoDock =
        dock(DockId.Saldo, Strings.SALDO_TITLE, "saldoDock", window.saldoPanel, Qt.DockWidgetArea.RightDockWidgetArea)
    val infoDock =
        dock(
            DockId.Information,
            Strings.INFORMATION_TITLE,
            "informationDock",
            window.informationPanel,
            Qt.DockWidgetArea.RightDockWidgetArea,
        )
    window.tabifyDockWidget(saldoDock, infoDock)
    dock(
        DockId.History,
        Strings.HISTORY_TITLE,
        "historyDock",
        window.historyPanel,
        Qt.DockWidgetArea.BottomDockWidgetArea,
    )
    dock(DockId.Filter, Strings.FILTER_TITLE, "filterDock", window.filterPanel, Qt.DockWidgetArea.LeftDockWidgetArea)
    dock(
        DockId.QuickFilter,
        Strings.QUICK_FILTER_TITLE,
        "quickFilterDock",
        window.quickFilterPanel,
        Qt.DockWidgetArea.TopDockWidgetArea,
    )
}

internal fun showWindowPanelVisibilityDialog(window: MainWindow) {
    val dialog = QDialog(window)
    dialog.setWindowTitle(Strings.PANEL_VISIBILITY_TITLE)
    val layout = QVBoxLayout(dialog)
    for (dock in window.dockWidgets.values) {
        val check = QCheckBox(dock.windowTitle())
        check.setChecked(!dock.isHidden)
        check.toggled.connect(
            QMetaObject.Slot1 { visible: Boolean ->
                dock.setVisible(visible)
                if (visible) dock.raise()
            },
        )
        layout.addWidget(check)
    }
    val buttons =
        QDialogButtonBox(QDialogButtonBox.StandardButtons(QDialogButtonBox.StandardButton.Close))
            .localizeStandardButtons()
    buttons.rejected.connect(dialog::accept)
    buttons.accepted.connect(dialog::accept)
    layout.addWidget(buttons)
    dialog.exec()
}

internal fun promptWindowLocalOpen(
    window: MainWindow,
    settings: AppSettings,
): Boolean {
    val dialogResult =
        QFileDialog.getOpenFileName(
            window,
            AppStrings.OPEN_DB_DIALOG_TITLE,
            settings.lastDatabasePath?.let { File(it).parent } ?: System.getProperty("user.home"),
            AppStrings.MDB_FILE_FILTER,
        )
    val picked = dialogResult?.result?.takeIf { it.isNotEmpty() }
    if (picked != null) {
        window.openFile(File(picked))
    }
    return picked != null
}

internal fun promptWindowCreateDatabase(
    window: MainWindow,
    controller: AppController,
    settings: AppSettings,
    showBackButton: Boolean = false,
): Boolean {
    val dialog = CreateDatabaseDialog(window, settings, remotePath = null, showBackButton = showBackButton)
    val accepted = dialog.exec() == QDialog.DialogCode.Accepted.value()
    val choice = dialog.resultChoice
    if (accepted && choice?.localTargetFile != null) {
        val result = controller.createDatabase(choice.localTargetFile, choice.template, choice.languageCode)
        window.handleOpenResult(result, refreshRecent = true)
    }
    if (dialog.languageChanged) window.relocalizeWindow()
    return dialog.wentBack
}

internal fun promptWindowFirstLaunch(
    window: MainWindow,
    controller: AppController,
    settings: AppSettings,
) {
    var relocalizeNeeded = false
    var active = true
    while (active) {
        val welcome = FirstLaunchDialog(window, settings, nextcloudAvailable = true)
        val accepted = welcome.exec() == QDialog.DialogCode.Accepted.value()
        if (welcome.languageChanged) relocalizeNeeded = true
        active =
            if (!accepted) {
                false
            } else {
                handleFirstLaunchChoice(window, controller, settings, welcome.choice)
            }
    }
    if (relocalizeNeeded) window.relocalizeWindow()
}

private fun handleFirstLaunchChoice(
    window: MainWindow,
    controller: AppController,
    settings: AppSettings,
    choice: FirstLaunchChoice,
): Boolean =
    when (choice) {
        FirstLaunchChoice.CREATE_LOCAL ->
            promptWindowCreateDatabase(window, controller, settings, showBackButton = true)
        FirstLaunchChoice.OPEN_LOCAL -> !promptWindowLocalOpen(window, settings)
        FirstLaunchChoice.OPEN_NEXTCLOUD ->
            !connectWindowNextcloud(window, controller, settings, NextcloudWizardMode.OPEN_EXISTING)
        FirstLaunchChoice.CREATE_NEXTCLOUD ->
            !connectWindowNextcloud(window, controller, settings, NextcloudWizardMode.CREATE_NEW)
        FirstLaunchChoice.CANCEL -> false
    }

internal fun connectWindowNextcloud(
    window: MainWindow,
    controller: AppController,
    settings: AppSettings,
    initialMode: NextcloudWizardMode,
): Boolean {
    val wizard = promptNextcloudWizard(window, window.lastNextcloudServer, initialMode)
    val result =
        wizard?.let {
            window.lastNextcloudServer = it.credentials.server
            executeNextcloudWizardResult(window, controller, settings, it)
        }
    if (result != null) {
        window.handleOpenResult(result, refreshRecent = false)
    }
    return result is OpenResult.Success
}

private fun executeNextcloudWizardResult(
    window: MainWindow,
    controller: AppController,
    settings: AppSettings,
    wizard: NextcloudWizardResult,
): OpenResult? =
    when (wizard.mode) {
        NextcloudWizardMode.OPEN_EXISTING ->
            controller.openFromNextcloud(wizard.credentials, wizard.remotePath)
        NextcloudWizardMode.MOVE_EXISTING ->
            controller.moveToNextcloud(wizard.credentials, wizard.remotePath)
        NextcloudWizardMode.CREATE_NEW -> {
            val createDialog =
                CreateDatabaseDialog(
                    window,
                    settings,
                    remotePath = wizard.remotePath,
                    showBackButton = false,
                )
            val accepted = createDialog.exec() == QDialog.DialogCode.Accepted.value()
            val choice = createDialog.resultChoice
            if (createDialog.languageChanged) window.relocalizeWindow()
            if (accepted && choice != null) {
                controller.createInNextcloud(
                    wizard.credentials,
                    wizard.remotePath,
                    choice.template,
                    choice.languageCode,
                )
            } else {
                null
            }
        }
    }

internal fun loadWindowRatesFromInternet(
    window: MainWindow,
    controller: AppController,
) {
    if (controller.state.value !is AppState.Ready) return
    if (controller.rateSources().isEmpty()) {
        QMessageBox.information(window, Strings.RATE_LOAD_TITLE, Strings.RATE_LOAD_NO_SOURCE)
        return
    }
    val dialog = RateLoadDialog(window, controller)
    dialog.exec()
    if (dialog.changed) window.updateFromState()
}
