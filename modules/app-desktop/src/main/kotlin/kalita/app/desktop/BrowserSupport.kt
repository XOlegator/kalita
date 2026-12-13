// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.gui.QAction
import io.qt.gui.QKeySequence
import io.qt.widgets.QDialog
import io.qt.widgets.QMessageBox
import io.qt.widgets.QToolBar
import io.qt.widgets.QWidget
import kalita.core.CurrencyCatalog
import kalita.presentation.AppStrings
import kalita.presentation.DictionaryState
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult

internal fun QToolBar.addToolbarAction(
    label: String,
    shortcut: String? = null,
    onTriggered: () -> Unit,
): QAction? =
    addAction(label)?.also { action ->
        shortcut?.let { action.setShortcut(QKeySequence(it)) }
        action.triggered.connect(QMetaObject.Slot0 { onTriggered() })
    }

internal fun showSubmitOutcome(
    parent: QWidget,
    result: SubmitResult,
    onApplied: () -> Unit,
) {
    when (result) {
        is SubmitResult.Applied -> onApplied()
        is SubmitResult.Conflicts ->
            QMessageBox.warning(
                parent,
                AppStrings.CONFLICT_TITLE,
                AppStrings.CONFLICT_EXTERNAL,
            )
        is SubmitResult.Failed -> QMessageBox.critical(parent, AppStrings.ERROR_TITLE, result.reason)
    }
}

internal fun isDictionaryDuplicate(
    state: DictionaryState,
    kind: DictionaryKind,
    name: String,
    excludeId: Long? = null,
): Boolean {
    val existing =
        when (kind) {
            DictionaryKind.Accounts ->
                state.accounts
                    .filter {
                        !it.deleted && it.id != excludeId
                    }.mapNotNull { it.name }
            DictionaryKind.Counterparties ->
                state.counterparties.filter { !it.deleted && it.id != excludeId }.mapNotNull { it.name }
            DictionaryKind.Currencies ->
                state.currencies.filter { !it.deleted && it.id != excludeId }.mapNotNull { it.name }
        }
    return existing.any { it.equals(name, ignoreCase = true) }
}

internal fun promptAndAddAccount(
    parent: QWidget,
    controller: AppController,
    onResult: (SubmitResult) -> Unit,
) {
    val dialog = AccountEditDialog(parent, "", null, isNew = true)
    if (dialog.exec() != QDialog.DialogCode.Accepted.value()) return
    val name = dialog.nameValue().trim()
    if (isDictionaryDuplicate(controller.dictionary.state.value, DictionaryKind.Accounts, name)) {
        QMessageBox.warning(parent, Strings.ADD, Strings.duplicateWarning(name))
    }
    onResult(controller.addAccount(name, dialog.closedOnValue()))
}

internal fun promptAndEditAccount(
    parent: QWidget,
    controller: AppController,
    entry: DictEntry,
    onResult: (SubmitResult) -> Unit,
    onClosedChanged: () -> Unit,
) {
    val account =
        controller.dictionary.state.value.accounts
            .firstOrNull { it.id == entry.id } ?: return
    val dialog = AccountEditDialog(parent, account.name.orEmpty(), account.closedOn, isNew = false)
    if (dialog.exec() != QDialog.DialogCode.Accepted.value()) return
    val newName = dialog.nameValue().trim()
    val newClosedOn = dialog.closedOnValue()
    val oldName = account.name.orEmpty()
    var renamed = true
    if (newName != oldName) {
        if (isDictionaryDuplicate(controller.dictionary.state.value, DictionaryKind.Accounts, newName, entry.id)) {
            QMessageBox.warning(parent, Strings.EDIT, Strings.duplicateWarning(newName))
        }
        val result = controller.updateAccount(entry.id, newName)
        if (result !is SubmitResult.Applied) {
            onResult(result)
            renamed = false
        }
    }
    if (renamed && (newName != oldName || newClosedOn != account.closedOn)) {
        if (newClosedOn != account.closedOn) controller.setAccountClosingDate(entry.id, newClosedOn)
        onClosedChanged()
    }
}

internal fun promptAndAddCurrency(
    parent: QWidget,
    controller: AppController,
    onResult: (SubmitResult) -> Unit,
) {
    val dialog = CurrencyEditDialog(parent, "", "", lookupRate = controller::lookupNewCurrencyRate)
    if (dialog.exec() != QDialog.DialogCode.Accepted.value()) return
    val name = dialog.nameValue().trim()
    if (isDictionaryDuplicate(controller.dictionary.state.value, DictionaryKind.Currencies, name)) {
        QMessageBox.warning(parent, Strings.ADD, Strings.duplicateWarning(name))
    }
    onResult(controller.addCurrency(name, dialog.cbIdValue().trim().ifEmpty { null }, dialog.rateValue()))
}

internal fun promptAndEditCurrency(
    parent: QWidget,
    controller: AppController,
    entry: DictEntry,
    onResult: (SubmitResult) -> Unit,
) {
    val currency =
        controller.dictionary.state.value.currencies
            .firstOrNull { it.id == entry.id } ?: return
    val dialog = CurrencyEditDialog(parent, currency.name.orEmpty(), currency.cbId.orEmpty())
    if (dialog.exec() == QDialog.DialogCode.Accepted.value()) {
        val newName = dialog.nameValue().trim()
        val newCbId = CurrencyCatalog.codeOrSuggestion(newName, dialog.cbIdValue())
        if (newName.isNotEmpty()) {
            if (isDictionaryDuplicate(
                    controller.dictionary.state.value,
                    DictionaryKind.Currencies,
                    newName,
                    entry.id,
                )
            ) {
                QMessageBox.warning(parent, Strings.EDIT, Strings.duplicateWarning(newName))
            }
            onResult(controller.updateCurrency(entry.id, newName, newCbId))
        }
    }
}
