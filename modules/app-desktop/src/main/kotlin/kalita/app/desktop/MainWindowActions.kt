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
import kalita.sync.NextcloudClient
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
) {
    val dialogResult =
        QFileDialog.getOpenFileName(
            window,
            AppStrings.OPEN_DB_DIALOG_TITLE,
            settings.lastDatabasePath?.let { File(it).parent } ?: System.getProperty("user.home"),
            AppStrings.MDB_FILE_FILTER,
        )
    dialogResult?.result?.takeIf { it.isNotEmpty() }?.let { window.openFile(File(it)) }
}

internal fun connectWindowNextcloud(
    window: MainWindow,
    controller: AppController,
    moveExisting: Boolean,
) {
    val credentials = promptNextcloudLogin(window, window.lastNextcloudServer) ?: return
    window.lastNextcloudServer = credentials.server
    val client = NextcloudClient(credentials.server, credentials.loginName, credentials.appPassword)
    val remotePath = promptRemotePath(window, client) ?: return
    val result =
        if (moveExisting) {
            controller.moveToNextcloud(credentials, remotePath)
        } else {
            controller.openFromNextcloud(credentials, remotePath)
        }
    window.handleOpenResult(result, refreshRecent = false)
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
