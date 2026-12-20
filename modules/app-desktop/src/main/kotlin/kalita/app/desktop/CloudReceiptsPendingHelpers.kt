// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QUrl
import io.qt.core.Qt
import io.qt.gui.QDesktopServices
import io.qt.widgets.QMessageBox
import io.qt.widgets.QTreeWidget
import io.qt.widgets.QTreeWidgetItem
import io.qt.widgets.QWidget
import kalita.presentation.CompanionDesktopStrings
import kalita.presentation.CompanionStrings
import kalita.sync.CloudReceiptGroup
import java.io.File
import java.io.IOException

internal const val TREE_ROLE_GROUP_ID = Qt.ItemDataRole.UserRole + 1

internal fun populatePendingTree(
    tree: QTreeWidget,
    pending: List<CloudReceiptGroup>,
    previousId: String?,
) {
    tree.clear()
    if (pending.isEmpty()) return
    var itemToSelect: QTreeWidgetItem? = null
    for ((dateFolder, groups) in pending.groupBy { it.dateFolder }) {
        val parentItem = QTreeWidgetItem(listOf("$dateFolder (${CompanionStrings.receiptsCount(groups.size)})"))
        tree.addTopLevelItem(parentItem)
        for (group in groups) {
            val timePart = group.prefix.substringBefore("_r").replace('-', ':')
            val frames = CompanionStrings.framesCount(group.pages.size)
            val size = CompanionStrings.formatByteSize(group.totalBytes)
            val note =
                group.meta
                    ?.note
                    ?.takeIf { it.isNotBlank() }
                    ?.let { " · $it" }
                    .orEmpty()
            val childItem = QTreeWidgetItem(listOf("$timePart · $frames · $size$note"))
            childItem.setData(0, TREE_ROLE_GROUP_ID, group.id)
            parentItem.addChild(childItem)
            if (itemToSelect == null || group.id == previousId) itemToSelect = childItem
        }
        parentItem.setExpanded(true)
    }
    itemToSelect?.let { tree.setCurrentItem(it) }
}

internal fun buildPendingMetaText(
    group: CloudReceiptGroup,
    localCachePath: File?,
): String {
    val account = group.meta?.accountHint ?: CompanionStrings.NO_ACCOUNT_HINT
    val device = group.meta?.device ?: CompanionDesktopStrings.STATUS_UNKNOWN
    val note = group.meta?.note?.ifBlank { null } ?: CompanionStrings.NO_NOTE
    val cacheFolder = localCachePath?.let { File(it, group.dateFolder).absolutePath }.orEmpty()
    return listOf(
        "${CompanionDesktopStrings.META_ACCOUNT}: $account",
        "${CompanionDesktopStrings.META_DEVICE}: $device",
        "${CompanionDesktopStrings.META_NOTE}: $note",
        "${CompanionDesktopStrings.META_CACHE}: $cacheFolder",
    ).joinToString("\n")
}

internal fun openPendingCacheAction(
    parent: QWidget,
    controller: AppController,
    group: CloudReceiptGroup,
    onReload: () -> Unit,
) {
    try {
        val files = controller.downloadCloudReceiptToCache(group)
        val folder = files.firstOrNull()?.parentFile ?: controller.cloudCacheRoot() ?: return
        if (folder.exists() || folder.mkdirs()) {
            val opened = QDesktopServices.openUrl(QUrl.fromLocalFile(folder.absolutePath))
            if (opened) onReload()
        }
    } catch (e: IOException) {
        QMessageBox.warning(parent, CompanionDesktopStrings.DIALOG_TITLE, e.message ?: e.toString())
    }
}

internal fun markPendingProcessedAction(
    parent: QWidget,
    controller: AppController,
    group: CloudReceiptGroup,
    onReload: () -> Unit,
) {
    try {
        if (controller.markCloudReceiptProcessed(group.id)) onReload()
    } catch (e: IOException) {
        QMessageBox.warning(parent, CompanionDesktopStrings.DIALOG_TITLE, e.message ?: e.toString())
    }
}

internal fun deletePendingReceiptAction(
    parent: QWidget,
    controller: AppController,
    group: CloudReceiptGroup,
    onReload: () -> Unit,
) {
    val answer =
        QMessageBox.question(
            parent,
            CompanionStrings.DELETE_PENDING_CONFIRM_TITLE,
            CompanionStrings.DELETE_PENDING_CONFIRM_BODY,
        )
    if (answer != QMessageBox.StandardButton.Yes) return
    try {
        if (controller.deletePendingCloudReceipt(group.id)) onReload()
    } catch (e: IOException) {
        QMessageBox.warning(parent, CompanionDesktopStrings.DIALOG_TITLE, e.message ?: e.toString())
    }
}
