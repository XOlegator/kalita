// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QMetaObject
import io.qt.core.QModelIndex
import io.qt.core.QSettings
import io.qt.gui.QAction
import io.qt.gui.QKeySequence
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QInputDialog
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QMessageBox
import io.qt.widgets.QTableView
import io.qt.widgets.QToolBar
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.presentation.DesktopStrings
import kalita.presentation.DictKind
import kalita.presentation.Formatter
import kalita.presentation.RateStrings
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult

/** Which flat dictionary this browser shows. */
enum class DictionaryKind(
    val title: String,
    val dictKind: DictKind,
) {
    Accounts(Strings.ACCOUNTS_TITLE, DictKind.Account),
    Counterparties(Strings.COUNTERPARTIES_TITLE, DictKind.Counterparty),
    Currencies(Strings.CURRENCIES_TITLE, DictKind.CurrencyRef),
}

/** Named item with an id — the common shape of flat dictionary entries. */
data class DictEntry(
    val id: Long,
    val name: String?,
    val deleted: Boolean,
    val extra: String = "",
)

/**
 * Reusable browser panel for flat dictionaries (Accounts, Counterparties, Currencies — FR-10).
 * Toolbar: Add, Edit, Delete/Restore, Show Deleted, Search.
 */
class DictionaryBrowser(
    private val controller: AppController,
    private val kind: DictionaryKind,
    parent: QWidget? = null,
) : QWidget(parent) {
    private val tableModel = DictTableModel(if (kind == DictionaryKind.Accounts) Strings.ACCOUNT_CLOSED_ON else null)
    internal val tableView = QTableView()
    private val searchField = QLineEdit()
    private val showDeletedAction: QAction
    private val infoLabel = QLabel()

    init {
        val layout = QVBoxLayout(this)
        layout.setContentsMargins(0, 0, 0, 0)
        val toolbar = buildToolbar()
        showDeletedAction = createShowDeletedAction(toolbar)
        layout.addWidget(toolbar)

        searchField.setPlaceholderText(Strings.SEARCH)
        searchField.setClearButtonEnabled(true)
        searchField.textChanged.connect(
            QMetaObject.Slot1 { text: String ->
                controller.dictionary.setSearchQuery(text)
                refreshData()
            },
        )
        layout.addWidget(searchField)

        tableView.setModel(tableModel)
        tableView.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        tableView.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        tableView.setAlternatingRowColors(true)
        tableView.horizontalHeader()?.setStretchLastSection(true)
        tableView.verticalHeader()?.setVisible(false)
        tableView.doubleClicked.connect(QMetaObject.Slot1 { _: QModelIndex -> onEdit() })
        tableView.selectionModel()?.currentChanged?.connect(
            QMetaObject.Slot2 { _: QModelIndex, _: QModelIndex -> updateInfo() },
        )
        layout.addWidget(tableView, 1)

        infoLabel.setWordWrap(true)
        layout.addWidget(infoLabel)

        tableView.horizontalHeader()?.restoreFrom(QSettings(), headerSettingsKey)
        refreshData()
    }

    private fun buildToolbar(): QToolBar {
        val toolbar = QToolBar()
        toolbar.addToolbarAction(Strings.ADD) { onAdd() }
        toolbar.addToolbarAction(Strings.EDIT, "Ctrl+Return") { onEdit() }
        toolbar.addToolbarAction(Strings.DELETE, "Ctrl+Delete") { onDelete() }
        toolbar.addToolbarAction(Strings.RESTORE) {
            selectedEntry()?.takeIf { it.deleted }?.let { entry ->
                val result =
                    when (kind) {
                        DictionaryKind.Accounts -> controller.restoreAccount(entry.id)
                        DictionaryKind.Counterparties -> controller.restoreCounterparty(entry.id)
                        DictionaryKind.Currencies -> controller.restoreCurrency(entry.id)
                    }
                handleResult(result)
            }
        }
        if (kind == DictionaryKind.Currencies) {
            toolbar.addSeparator()
            toolbar
                .addToolbarAction(Strings.BASE_CURRENCY_SET) {
                    selectedEntry()?.takeIf { !it.deleted }?.let { entry ->
                        controller.setBaseCurrency(entry.id)
                        refreshData()
                        onBaseCurrencyChanged?.invoke()
                    }
                }?.setToolTip(Strings.BASE_CURRENCY_HINT)
            toolbar
                .addToolbarAction(Strings.BASE_CURRENCY_AUTO) {
                    controller.setBaseCurrency(null)
                    refreshData()
                    onBaseCurrencyChanged?.invoke()
                    if (controller.baseCurrency().first == null) {
                        QMessageBox.information(this, kind.title, Strings.BASE_CURRENCY_NONE)
                    }
                }?.setToolTip(Strings.BASE_CURRENCY_HINT)
        }
        toolbar.addSeparator()
        return toolbar
    }

    private fun createShowDeletedAction(toolbar: QToolBar): QAction =
        requireNotNull(toolbar.addAction(Strings.SHOW_DELETED)).also { action ->
            action.setCheckable(true)
            action.setShortcut(QKeySequence("Ctrl+Shift+D"))
            action.toggled.connect(
                QMetaObject.Slot1 { show: Boolean ->
                    controller.dictionary.setShowDeleted(show)
                    refreshData()
                },
            )
        }

    private val headerSettingsKey get() = "dictionary/${kind.name}/header"

    /** Column order/width persistence (FR-42), called from [MainWindow.closeEvent]. */
    fun persistHeaderState() {
        tableView.horizontalHeader()?.persistTo(QSettings(), headerSettingsKey)
    }

    fun refreshData() {
        val state = controller.dictionary.state.value
        val entries =
            when (kind) {
                DictionaryKind.Accounts ->
                    state.accounts.map {
                        DictEntry(it.id, it.name, it.deleted, it.closedOn?.let(Formatter::date).orEmpty())
                    }
                DictionaryKind.Counterparties -> state.counterparties.map { DictEntry(it.id, it.name, it.deleted) }
                DictionaryKind.Currencies -> {
                    val (base, explicit) = controller.baseCurrency()
                    state.currencies.map {
                        val display =
                            if (it.id == base) {
                                "${it.name.orEmpty()} — ${RateStrings.baseCurrencyMark(explicit)}"
                            } else {
                                it.name
                            }
                        DictEntry(it.id, display, it.deleted)
                    }
                }
            }
        tableModel.setData(entries)
        updateInfo()
    }

    private fun selectedEntry(): DictEntry? =
        tableView
            .currentIndex()
            .row()
            .takeIf { it >= 0 }
            ?.let(tableModel::entryAt)

    private fun onAdd() {
        when (kind) {
            DictionaryKind.Accounts -> promptAndAddAccount(this, controller, ::handleResult)
            DictionaryKind.Currencies -> promptAndAddCurrency(this, controller, ::handleResult)
            DictionaryKind.Counterparties -> {
                val name = QInputDialog.getText(this, Strings.ADD, "${Strings.NAME}:")
                if (!name.isNullOrBlank()) {
                    val trimmed = name.trim()
                    if (isDictionaryDuplicate(controller.dictionary.state.value, kind, trimmed)) {
                        QMessageBox.warning(this, Strings.ADD, Strings.duplicateWarning(trimmed))
                    }
                    handleResult(controller.addCounterparty(trimmed))
                }
            }
        }
    }

    private fun onEdit() {
        val entry = selectedEntry() ?: return
        when (kind) {
            DictionaryKind.Accounts ->
                promptAndEditAccount(this, controller, entry, ::handleResult) {
                    refreshData()
                    onDataChanged?.invoke()
                }
            DictionaryKind.Currencies -> promptAndEditCurrency(this, controller, entry, ::handleResult)
            DictionaryKind.Counterparties -> {
                val name =
                    QInputDialog.getText(
                        this,
                        Strings.EDIT,
                        "${Strings.NAME}:",
                        QLineEdit.EchoMode.Normal,
                        entry.name.orEmpty(),
                    )
                if (!name.isNullOrBlank()) {
                    val trimmed = name.trim()
                    if (isDictionaryDuplicate(controller.dictionary.state.value, kind, trimmed, entry.id)) {
                        QMessageBox.warning(this, Strings.EDIT, Strings.duplicateWarning(trimmed))
                    }
                    handleResult(controller.updateCounterparty(entry.id, trimmed))
                }
            }
        }
    }

    /** Called after the base currency changed, so every view that converts amounts is rebuilt. */
    var onBaseCurrencyChanged: (() -> Unit)? = null

    /** Called after dictionary changes that affect other open panels (e.g. account closing dates). */
    var onDataChanged: (() -> Unit)? = null

    private fun onDelete() {
        val entry = selectedEntry()?.takeIf { !it.deleted } ?: return
        val refCount = controller.dictionary.operationReferenceCount(kind.dictKind, entry.id)
        val message =
            if (refCount > 0) {
                Strings.confirmDeleteWithRefs(entry.name ?: "?", refCount)
            } else {
                Strings.confirmDelete(entry.name ?: "?")
            }
        if (QMessageBox.question(this, Strings.CONFIRM_DELETE_TITLE, message) != QMessageBox.StandardButton.Yes) return
        val result =
            when (kind) {
                DictionaryKind.Accounts -> controller.softDeleteAccount(entry.id)
                DictionaryKind.Counterparties -> controller.softDeleteCounterparty(entry.id)
                DictionaryKind.Currencies -> controller.softDeleteCurrency(entry.id)
            }
        handleResult(result)
    }

    private fun updateInfo() {
        val entry = selectedEntry()
        if (entry == null) {
            infoLabel.setText("")
            return
        }
        val parts =
            buildList {
                add("id: ${entry.id}")
                if (entry.extra.isNotEmpty()) add(Strings.accountClosedMark(entry.extra))
            }
        val deleted = if (entry.deleted) DesktopStrings.DELETED_BADGE else ""
        infoLabel.setText("${entry.name ?: "—"}$deleted (${parts.joinToString(", ")})")
    }

    private fun handleResult(result: SubmitResult) {
        showSubmitOutcome(this, result) {
            refreshData()
            onDataChanged?.invoke()
        }
    }
}
