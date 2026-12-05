// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.app.desktop

import io.qt.core.QAbstractTableModel
import io.qt.core.QDate
import io.qt.core.QMetaObject
import io.qt.core.QModelIndex
import io.qt.core.QSettings
import io.qt.core.Qt
import io.qt.gui.QKeySequence
import io.qt.gui.QAction
import io.qt.gui.QCursor
import io.qt.widgets.QApplication
import io.qt.widgets.QCheckBox
import io.qt.widgets.QDateEdit
import io.qt.widgets.QDialog
import io.qt.widgets.QDialogButtonBox
import io.qt.widgets.QFormLayout
import io.qt.widgets.QHBoxLayout
import io.qt.widgets.QInputDialog
import io.qt.widgets.QLabel
import io.qt.widgets.QLineEdit
import io.qt.widgets.QMessageBox
import io.qt.widgets.QPushButton
import io.qt.widgets.QAbstractItemView
import io.qt.widgets.QTableView
import io.qt.widgets.QToolBar
import io.qt.widgets.QVBoxLayout
import io.qt.widgets.QWidget
import kalita.core.CurrencyCatalog
import kalita.plugin.host.RateLookup
import kalita.presentation.DictKind
import kalita.presentation.Formatter
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import java.time.LocalDate

/** Which flat dictionary this browser shows. */
enum class DictionaryKind(val title: String, val dictKind: DictKind) {
    Accounts(Strings.ACCOUNTS_TITLE, DictKind.Account),
    Counterparties(Strings.COUNTERPARTIES_TITLE, DictKind.Counterparty),
    Currencies(Strings.CURRENCIES_TITLE, DictKind.CurrencyRef),
}

/** Named item with an id — the common shape of flat dictionary entries. */
data class DictEntry(val id: Long, val name: String?, val deleted: Boolean, val extra: String = "")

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

        val toolbar = QToolBar()
        val addAction = toolbar.addAction(Strings.ADD)
        addAction.triggered.connect(this::onAdd)

        val editAction = toolbar.addAction(Strings.EDIT)
        editAction.setShortcut(QKeySequence("Ctrl+Return"))
        editAction.triggered.connect(this::onEdit)

        val deleteAction = toolbar.addAction(Strings.DELETE)
        deleteAction.setShortcut(QKeySequence("Ctrl+Delete"))
        deleteAction.triggered.connect(this::onDelete)

        val restoreAction = toolbar.addAction(Strings.RESTORE)
        restoreAction.triggered.connect(this::onRestore)

        if (kind == DictionaryKind.Currencies) {
            toolbar.addSeparator()
            val baseAction = toolbar.addAction(Strings.BASE_CURRENCY_SET)
            baseAction.setToolTip(Strings.BASE_CURRENCY_HINT)
            baseAction.triggered.connect(this::onSetBase)
            val autoAction = toolbar.addAction(Strings.BASE_CURRENCY_AUTO)
            autoAction.setToolTip(Strings.BASE_CURRENCY_HINT)
            autoAction.triggered.connect(this::onAutoBase)
        }

        toolbar.addSeparator()

        showDeletedAction = toolbar.addAction(Strings.SHOW_DELETED)
        showDeletedAction.setCheckable(true)
        showDeletedAction.setShortcut(QKeySequence("Ctrl+Shift+D"))
        showDeletedAction.toggled.connect(this::onShowDeletedToggled)

        layout.addWidget(toolbar)

        searchField.setPlaceholderText(Strings.SEARCH)
        searchField.setClearButtonEnabled(true)
        searchField.textChanged.connect(this::onSearchChanged)
        layout.addWidget(searchField)

        tableView.setModel(tableModel)
        tableView.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        tableView.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
        tableView.setAlternatingRowColors(true)
        tableView.horizontalHeader().setStretchLastSection(true)
        tableView.verticalHeader().setVisible(false)
        tableView.doubleClicked.connect(this::onDoubleClicked)
        tableView.selectionModel().currentChanged.connect(this::onSelectionChanged)
        layout.addWidget(tableView, 1)

        infoLabel.setWordWrap(true)
        layout.addWidget(infoLabel)

        tableView.horizontalHeader().restoreFrom(QSettings(), headerSettingsKey)

        refreshData()
    }

    private val headerSettingsKey get() = "dictionary/${kind.name}/header"

    /** Column order/width persistence (FR-42), called from [MainWindow.closeEvent]. */
    fun persistHeaderState() {
        tableView.horizontalHeader().persistTo(QSettings(), headerSettingsKey)
    }

    fun refreshData() {
        val state = controller.dictionary.state.value
        val entries = when (kind) {
            DictionaryKind.Accounts -> state.accounts.map {
                DictEntry(it.id, it.name, it.deleted, it.closedOn?.let(Formatter::date) ?: "")
            }
            DictionaryKind.Counterparties -> state.counterparties.map { DictEntry(it.id, it.name, it.deleted) }
            DictionaryKind.Currencies -> {
                val (base, explicit) = controller.baseCurrency()
                state.currencies.map {
                    DictEntry(it.id, if (it.id == base) "${it.name ?: ""} — ${Strings.baseCurrencyMark(explicit)}" else it.name, it.deleted)
                }
            }
        }
        tableModel.setData(entries)
        updateInfo()
    }

    private fun selectedEntry(): DictEntry? {
        val row = tableView.currentIndex().row()
        return if (row >= 0) tableModel.entryAt(row) else null
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onAdd(checked: Boolean = false) {
        if (kind == DictionaryKind.Accounts) {
            addAccount()
            return
        }
        if (kind == DictionaryKind.Currencies) {
            addCurrency()
            return
        }
        val name = QInputDialog.getText(this, Strings.ADD, "${Strings.NAME}:")
        if (name.isNullOrBlank()) return
        if (isDuplicate(name.trim())) {
            QMessageBox.warning(this, Strings.ADD, Strings.duplicateWarning(name.trim()))
        }
        val result = when (kind) {
            DictionaryKind.Accounts -> controller.addAccount(name.trim())
            DictionaryKind.Counterparties -> controller.addCounterparty(name.trim())
            DictionaryKind.Currencies -> controller.addCurrency(name.trim(), null)
        }
        handleResult(result)
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onEdit(checked: Boolean = false) {
        val entry = selectedEntry() ?: return
        if (kind == DictionaryKind.Accounts) {
            editAccount(entry)
            return
        }
        if (kind == DictionaryKind.Currencies) {
            editCurrency(entry)
            return
        }
        val name = QInputDialog.getText(this, Strings.EDIT, "${Strings.NAME}:", QLineEdit.EchoMode.Normal, entry.name ?: "")
        if (name.isNullOrBlank()) return
        if (isDuplicate(name.trim(), entry.id)) {
            QMessageBox.warning(this, Strings.EDIT, Strings.duplicateWarning(name.trim()))
        }
        val result = when (kind) {
            DictionaryKind.Accounts -> controller.updateAccount(entry.id, name.trim())
            DictionaryKind.Counterparties -> controller.updateCounterparty(entry.id, name.trim())
            DictionaryKind.Currencies -> controller.updateCurrency(entry.id, name.trim(), null)
        }
        handleResult(result)
    }

    /** Called after the base currency changed, so every view that converts amounts is rebuilt. */
    var onBaseCurrencyChanged: (() -> Unit)? = null

    /** Called after dictionary changes that affect other open panels (e.g. account closing dates). */
    var onDataChanged: (() -> Unit)? = null

    private fun addAccount() {
        val dialog = AccountEditDialog(this, "", null, isNew = true)
        if (dialog.exec() != QDialog.DialogCode.Accepted.value()) return
        val name = dialog.nameValue().trim()
        if (isDuplicate(name)) {
            QMessageBox.warning(this, Strings.ADD, Strings.duplicateWarning(name))
        }
        handleResult(controller.addAccount(name, dialog.closedOnValue()))
    }

    private fun editAccount(entry: DictEntry) {
        val account = controller.dictionary.state.value.accounts.firstOrNull { it.id == entry.id } ?: return
        val dialog = AccountEditDialog(this, account.name ?: "", account.closedOn, isNew = false)
        if (dialog.exec() != QDialog.DialogCode.Accepted.value()) return
        val newName = dialog.nameValue().trim()
        val newClosedOn = dialog.closedOnValue()
        val oldName = account.name ?: ""
        if (newName != oldName) {
            if (isDuplicate(newName, entry.id)) {
                QMessageBox.warning(this, Strings.EDIT, Strings.duplicateWarning(newName))
            }
            val result = controller.updateAccount(entry.id, newName)
            if (result !is SubmitResult.Applied) {
                handleResult(result)
                return
            }
        }
        if (newClosedOn != account.closedOn) {
            controller.setAccountClosingDate(entry.id, newClosedOn)
        }
        if (newName != oldName || newClosedOn != account.closedOn) {
            refreshData()
            onDataChanged?.invoke()
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onSetBase(checked: Boolean = false) {
        val entry = selectedEntry()?.takeIf { !it.deleted } ?: return
        controller.setBaseCurrency(entry.id)
        refreshData()
        onBaseCurrencyChanged?.invoke()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onAutoBase(checked: Boolean = false) {
        controller.setBaseCurrency(null)
        refreshData()
        onBaseCurrencyChanged?.invoke()
        if (controller.baseCurrency().first == null) QMessageBox.information(this, kind.title, Strings.BASE_CURRENCY_NONE)
    }

    /** A new currency: name, code (suggested from the name) and today's rate, typed or fetched — stored together. */
    private fun addCurrency() {
        val dialog = CurrencyEditDialog(this, "", "", lookupRate = controller::lookupNewCurrencyRate)
        if (dialog.exec() != QDialog.DialogCode.Accepted.value()) return
        val name = dialog.nameValue().trim()
        if (isDuplicate(name)) {
            QMessageBox.warning(this, Strings.ADD, Strings.duplicateWarning(name))
        }
        handleResult(controller.addCurrency(name, dialog.cbIdValue().trim().ifEmpty { null }, dialog.rateValue()))
    }

    private fun editCurrency(entry: DictEntry) {
        val state = controller.dictionary.state.value
        val currency = state.currencies.firstOrNull { it.id == entry.id } ?: return
        val dialog = CurrencyEditDialog(this, currency.name ?: "", currency.cbId ?: "")
        if (dialog.exec() == QDialog.DialogCode.Accepted.value()) {
            val newName = dialog.nameValue().trim()
            val newCbId = CurrencyCatalog.codeOrSuggestion(newName, dialog.cbIdValue())
            if (newName.isNotEmpty()) {
                if (isDuplicate(newName, entry.id)) {
                    QMessageBox.warning(this, Strings.EDIT, Strings.duplicateWarning(newName))
                }
                handleResult(controller.updateCurrency(entry.id, newName, newCbId))
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onDelete(checked: Boolean = false) {
        val entry = selectedEntry() ?: return
        if (entry.deleted) return
        val refCount = controller.dictionary.operationReferenceCount(kind.dictKind, entry.id)
        val message = if (refCount > 0) {
            Strings.confirmDeleteWithRefs(entry.name ?: "?", refCount)
        } else {
            Strings.confirmDelete(entry.name ?: "?")
        }
        val answer = QMessageBox.question(this, Strings.CONFIRM_DELETE_TITLE, message)
        if (answer != QMessageBox.StandardButton.Yes) return
        val result = when (kind) {
            DictionaryKind.Accounts -> controller.softDeleteAccount(entry.id)
            DictionaryKind.Counterparties -> controller.softDeleteCounterparty(entry.id)
            DictionaryKind.Currencies -> controller.softDeleteCurrency(entry.id)
        }
        handleResult(result)
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onRestore(checked: Boolean = false) {
        val entry = selectedEntry() ?: return
        if (!entry.deleted) return
        val result = when (kind) {
            DictionaryKind.Accounts -> controller.restoreAccount(entry.id)
            DictionaryKind.Counterparties -> controller.restoreCounterparty(entry.id)
            DictionaryKind.Currencies -> controller.restoreCurrency(entry.id)
        }
        handleResult(result)
    }

    private fun onShowDeletedToggled(show: Boolean) {
        controller.dictionary.setShowDeleted(show)
        refreshData()
    }

    private fun onSearchChanged(text: String) {
        controller.dictionary.setSearchQuery(text)
        refreshData()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onDoubleClicked(index: QModelIndex) {
        onEdit()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onSelectionChanged(current: QModelIndex, previous: QModelIndex) {
        updateInfo()
    }

    private fun updateInfo() {
        val entry = selectedEntry()
        if (entry == null) {
            infoLabel.setText("")
            return
        }
        val parts = buildList {
            add("id: ${entry.id}")
            if (entry.extra.isNotEmpty()) add(Strings.accountClosedMark(entry.extra))
        }
        val deleted = if (entry.deleted) " [удалён]" else ""
        infoLabel.setText("${entry.name ?: "—"}$deleted (${parts.joinToString(", ")})")
    }

    private fun isDuplicate(name: String, excludeId: Long? = null): Boolean {
        val state = controller.dictionary.state.value
        val existing = when (kind) {
            DictionaryKind.Accounts -> state.accounts.filter { !it.deleted && it.id != excludeId }.mapNotNull { it.name }
            DictionaryKind.Counterparties -> state.counterparties.filter { !it.deleted && it.id != excludeId }.mapNotNull { it.name }
            DictionaryKind.Currencies -> state.currencies.filter { !it.deleted && it.id != excludeId }.mapNotNull { it.name }
        }
        return existing.any { it.equals(name, ignoreCase = true) }
    }

    private fun handleResult(result: SubmitResult) {
        when (result) {
            is SubmitResult.Applied -> {
                refreshData()
                onDataChanged?.invoke()
            }
            is SubmitResult.Conflicts -> QMessageBox.warning(this, "Конфликт", "Данные изменены извне.")
            is SubmitResult.Failed -> QMessageBox.critical(this, "Ошибка", result.reason)
        }
    }
}

/** Table model for flat dictionary items, with an optional extra metadata column (e.g. closing date). */
private class DictTableModel(private val extraColumnHeader: String? = null) : QAbstractTableModel() {
    private var entries: List<DictEntry> = emptyList()

    fun setData(data: List<DictEntry>) {
        beginResetModel()
        entries = data
        endResetModel()
    }

    fun entryAt(row: Int): DictEntry? = entries.getOrNull(row)

    override fun rowCount(parent: QModelIndex?): Int = entries.size

    override fun columnCount(parent: QModelIndex?): Int = if (extraColumnHeader != null) 3 else 2

    override fun data(index: QModelIndex, role: Int): Any? {
        if (role != Qt.ItemDataRole.DisplayRole) return null
        val entry = entries.getOrNull(index.row()) ?: return null
        return when {
            index.column() == 0 -> entry.name ?: ""
            extraColumnHeader != null && index.column() == 1 -> entry.extra
            index.column() == (if (extraColumnHeader != null) 2 else 1) -> if (entry.deleted) "✗" else ""
            else -> null
        }
    }

    override fun headerData(section: Int, orientation: Qt.Orientation, role: Int): Any? {
        if (role != Qt.ItemDataRole.DisplayRole || orientation != Qt.Orientation.Horizontal) return null
        return when {
            section == 0 -> Strings.NAME
            extraColumnHeader != null && section == 1 -> extraColumnHeader
            section == (if (extraColumnHeader != null) 2 else 1) -> ""
            else -> null
        }
    }
}

/** Add or edit an account, including its optional local closing date (stored in `DatabaseSettings`). */
class AccountEditDialog(
    parent: QWidget?,
    name: String,
    closedOn: LocalDate?,
    isNew: Boolean = name.isEmpty(),
) : QDialog(parent) {
    internal val nameField = QLineEdit(name)
    internal val closedCheck = QCheckBox(Strings.ACCOUNT_CLOSED_CHECK)
    internal val closedDateEdit = QDateEdit()

    init {
        setWindowTitle(if (isNew) Strings.ADD else Strings.EDIT)
        setMinimumWidth(420)
        val layout = QFormLayout(this)
        layout.addRow(Strings.NAME, nameField)

        val dateRow = QHBoxLayout()
        val initial = closedOn ?: LocalDate.now()
        closedDateEdit.setCalendarPopup(true)
        closedDateEdit.setDisplayFormat("dd.MM.yyyy")
        closedDateEdit.setDate(QDate(initial.year, initial.monthValue, initial.dayOfMonth))
        closedCheck.setChecked(closedOn != null)
        closedDateEdit.setEnabled(closedOn != null)
        closedCheck.toggled.connect(QMetaObject.Slot1 { checked: Boolean -> closedDateEdit.setEnabled(checked) })
        dateRow.addWidget(closedCheck)
        dateRow.addWidget(closedDateEdit, 1)
        layout.addRow(Strings.ACCOUNT_CLOSED_ON, dateRow)

        val hint = QLabel(Strings.ACCOUNT_CLOSED_HINT)
        hint.setWordWrap(true)
        layout.addRow(hint)

        val buttons = QDialogButtonBox(
            QDialogButtonBox.StandardButtons(
                QDialogButtonBox.StandardButton.Ok, QDialogButtonBox.StandardButton.Cancel,
            ),
        )
        buttons.accepted.connect(this::onAccept)
        buttons.rejected.connect(this::reject)
        layout.addWidget(buttons)
    }

    private fun onAccept() {
        if (nameField.text().isBlank()) {
            QMessageBox.warning(this, windowTitle(), Strings.NAME_REQUIRED)
            return
        }
        accept()
    }

    fun nameValue(): String = nameField.text()

    fun closedOnValue(): LocalDate? =
        if (!closedCheck.isChecked) null
        else closedDateEdit.date().let { LocalDate.of(it.year(), it.month(), it.day()) }
}

/**
 * Add or edit a currency. The code field shows what the name suggests ([CurrencyCatalog]) as its
 * placeholder, and that suggestion is what gets stored when the field is left empty. With
 * [lookupRate] (adding) there is also «Курс на сегодня», typed or fetched with «Из Интернета»;
 * leaving it empty asks once before the currency is added without a rate.
 */
class CurrencyEditDialog(
    parent: QWidget?,
    name: String,
    cbId: String,
    private val lookupRate: ((name: String, cbId: String?) -> RateLookup)? = null,
) : QDialog(parent) {
    private val nameField = QLineEdit(name)
    private val cbIdField = QLineEdit(cbId)
    private val rateField = QLineEdit()
    private val rateNote = QLabel(Strings.CURRENCY_RATE_HINT)

    init {
        setWindowTitle(if (lookupRate != null) Strings.ADD else Strings.EDIT)
        setMinimumWidth(420)
        val layout = QFormLayout(this)
        layout.addRow(Strings.NAME, nameField)
        layout.addRow(Strings.CURRENCY_CODE, cbIdField)
        nameField.textChanged.connect(this::onNameChanged)
        onNameChanged(name)
        if (lookupRate != null) {
            val row = QHBoxLayout()
            row.addWidget(rateField, 1)
            val fetch = QPushButton(Strings.CURRENCY_RATE_FROM_INTERNET)
            fetch.setAutoDefault(false)
            fetch.clicked.connect(this::onFetchRate)
            row.addWidget(fetch)
            layout.addRow(Strings.CURRENCY_RATE_TODAY, row)
            rateNote.setWordWrap(true)
            layout.addRow(rateNote)
        }
        val buttons = QDialogButtonBox(
            QDialogButtonBox.StandardButtons(
                QDialogButtonBox.StandardButton.Ok, QDialogButtonBox.StandardButton.Cancel,
            ),
        )
        buttons.accepted.connect(this::onAccept)
        buttons.rejected.connect(this::reject)
        layout.addWidget(buttons)
    }

    private fun onNameChanged(text: String) {
        cbIdField.setPlaceholderText(CurrencyCatalog.codeFor(text)?.let(Strings::currencyCodeSuggested) ?: "")
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onFetchRate(checked: Boolean = false) {
        val lookup = lookupRate ?: return
        if (nameField.text().isBlank()) {
            rateNote.setText(Strings.NAME_REQUIRED)
            return
        }
        QApplication.setOverrideCursor(QCursor(Qt.CursorShape.WaitCursor))
        val result = try {
            lookup(nameField.text().trim(), cbIdField.text().trim().ifEmpty { null })
        } finally {
            QApplication.restoreOverrideCursor()
        }
        when (result) {
            is RateLookup.Found -> {
                rateField.setText(result.value.toPlainString())
                rateNote.setText(Strings.currencyRateFound(result.sourceName, Formatter.date(result.date)))
            }
            is RateLookup.Unavailable -> rateNote.setText(result.reason)
        }
    }

    private fun onAccept() {
        if (nameField.text().isBlank()) {
            QMessageBox.warning(this, windowTitle(), Strings.NAME_REQUIRED)
            return
        }
        if (lookupRate != null) {
            val text = rateField.text().trim()
            if (text.isNotEmpty() && rateValue() == null) {
                QMessageBox.warning(this, windowTitle(), Strings.CURRENCY_RATE_INVALID)
                return
            }
            if (text.isEmpty() && QMessageBox.question(this, windowTitle(), Strings.CURRENCY_NO_RATE_QUESTION) != QMessageBox.StandardButton.Yes) return
        }
        accept()
    }

    fun nameValue(): String = nameField.text()
    fun cbIdValue(): String = cbIdField.text()

    /** The typed or fetched rate, `null` when the field is empty or not a positive number. */
    fun rateValue(): Double? = rateField.text().trim().replace(',', '.').replace(" ", "").toDoubleOrNull()?.takeIf { it > 0.0 }
}
