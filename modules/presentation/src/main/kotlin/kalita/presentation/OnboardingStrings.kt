// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl

/**
 * Shared UI strings for the first-launch wizard, new database creation, Nextcloud 3-step wizard,
 * and database-management menu items (desktop and Android).
 */
object OnboardingStrings {
    val MENU_NEW_DATABASE by str("menu.file.new_db", "&New database…")
    val MENU_CREATE_IN_NEXTCLOUD by str("menu.file.create_nextcloud", "Create database in Nextcloud…")
    val ANDROID_NEW_DATABASE_MENU by str("android.new_database_menu", "Create new database…")
    val ANDROID_SWITCH_DATABASE_MENU by str("android.switch_database_menu", "Open / switch database…")
    val ANDROID_DATABASE_SECTION by str("android.database_section", "Database")

    val WELCOME_TITLE by str("onboarding.welcome_title", "Welcome to Kalita")
    val WELCOME_SUBTITLE by str("onboarding.welcome_subtitle", "Family budget · compatible with X-Cash (Data.mdb)")
    val LANGUAGE_LABEL by str("onboarding.language_label", "Language")
    val LANGUAGE_DEFAULT_HINT by str("onboarding.language_default_hint", "Default: system language")
    val LANGUAGE_UNKNOWN_FALLBACK by str("onboarding.language_unknown_fallback", "Unknown → EN")
    val LANGUAGE_OTHER_PO by str("onboarding.language_other_po", "Other translation (.po)…")
    val LANGUAGE_AFFECTS_DB_SHORT by str(
        "onboarding.language_affects_db_short",
        "Affects both the interface and starter accounts/categories when creating a new database.",
    )
    val SECTION_LOCAL_DB by str("onboarding.section_local_db", "Local database")
    val SECTION_NEXTCLOUD by str("onboarding.section_nextcloud", "Cloud · Nextcloud")
    val PLUGIN_ACTIVE_BADGE by str("onboarding.plugin_active", "Plugin active")
    val ACTION_CREATE_NEW_TITLE by str("onboarding.action_create_title", "Create new database")
    val ACTION_CREATE_NEW_DESC by str(
        "onboarding.action_create_desc",
        "Clean or with starter accounts and categories. Created in a separate folder without overwriting " +
            "existing files.",
    )
    val ACTION_OPEN_EXISTING_TITLE by str("onboarding.action_open_title", "Open existing database…")
    val ACTION_OPEN_EXISTING_DESC by str(
        "onboarding.action_open_desc",
        "Select a Data.mdb file (including an existing X-Cash database).",
    )
    val ACTION_NC_OPEN_TITLE by str("onboarding.action_nc_open_title", "Open database from Nextcloud…")
    val ACTION_NC_OPEN_DESC by str(
        "onboarding.action_nc_open_desc",
        "Connect to an existing database on your Nextcloud server with sync.",
    )
    val ACTION_NC_CREATE_TITLE by str("onboarding.action_nc_create_title", "Create database in Nextcloud…")
    val ACTION_NC_CREATE_DESC by str(
        "onboarding.action_nc_create_desc",
        "Create a new database and place it in Nextcloud right away.",
    )
    val WELCOME_SAFETY_NOTE by str(
        "onboarding.safety_note",
        "A new database is saved in a separate timestamped subfolder — your previous database is not overwritten.",
    )
    val WELCOME_FOOTER_HINT by str(
        "onboarding.footer_hint",
        "You can always return to these actions later from the File menu.",
    )

    val CREATE_DB_TITLE by str("create_db.title", "New database")
    val CREATE_DB_CHANGE_LANG by str("create_db.change_lang", "Change…")
    val CREATE_DB_LANG_INFO by str(
        "create_db.lang_info",
        "The selected language affects not only the app interface, but also starter accounts, budget categories, " +
            "and default base currency. Everything can be edited after creation.",
    )
    val CREATE_DB_TEMPLATE_SECTION by str("create_db.template_section", "Database contents")
    val CREATE_DB_RECOMMENDED_TITLE by str("create_db.recommended_title", "Recommended database")
    val CREATE_DB_RECOMMENDED_BADGE by str("create_db.recommended_badge", "Quick start")
    val CREATE_DB_RECOMMENDED_DESC by str(
        "create_db.recommended_desc",
        "Starter accounts, currencies, and budget categories modeled on X-Cash (adapted for the selected language).",
    )
    val CREATE_DB_PREVIEW_CURRENCIES by str("create_db.preview_currencies", "Currencies")
    val CREATE_DB_PREVIEW_ACCOUNTS by str("create_db.preview_accounts", "Accounts")
    val CREATE_DB_PREVIEW_BUDGET_ITEMS by str("create_db.preview_budget_items", "Budget items")
    val CREATE_DB_PREVIEW_INCOME by str("create_db.preview_income", "Income")
    val CREATE_DB_PREVIEW_EXPENSE by str("create_db.preview_expense", "Expense")
    val CREATE_DB_BASE_TAG by str("create_db.base_tag", "base")
    val CREATE_DB_CLEAN_TITLE by str("create_db.clean_title", "Clean database")
    val CREATE_DB_CLEAN_DESC by str(
        "create_db.clean_desc",
        "No sample accounts or categories — only system operation types (Income, Expense, Transfer) and base currency.",
    )
    val CREATE_DB_LOCATION_SECTION by str(
        "create_db.location_section",
        "Location (without overwriting existing database)",
    )
    val CREATE_DB_FOLDER_LABEL by str("create_db.folder_label", "Folder:")
    val CREATE_DB_BROWSE by str("create_db.browse", "Browse…")
    val CREATE_DB_SUBFOLDER_HINT by str(
        "create_db.subfolder_hint",
        "Subfolder for the new database (Data.mdb filename is fixed for X-Cash):",
    )
    val CREATE_DB_SAFE_NOTE_DESKTOP by str(
        "create_db.safe_note_desktop",
        "Saved in a timestamped subfolder — your previous Data.mdb stays intact. Switch back anytime via " +
            "File → Recent.",
    )
    val CREATE_DB_SAFE_NOTE_ANDROID by str(
        "create_db.safe_note_android",
        "Your previous Data.mdb stays intact. Switch back anytime via Menu → Open / switch database.",
    )
    val CREATE_DB_CREATE_BUTTON by str("create_db.create_button", "Create and open")

    val NC_CONNECT_TITLE by str("nextcloud.connect_title", "Connect to Nextcloud")
    val NC_MODE_OPEN by str("nextcloud.mode_open", "Open existing database")
    val NC_MODE_CREATE by str("nextcloud.mode_create", "Create new database in cloud")
    val NC_MODE_MOVE by str("nextcloud.mode_move", "Move current database to cloud")
    val NC_SERVER_HINT by str(
        "nextcloud.server_hint",
        "Kalita will open the sign-in page in your browser (Login Flow v2). The app password is saved securely.",
    )
    val NC_SIGN_IN_BROWSER by str("nextcloud.sign_in_browser", "Sign in via browser")
    val NC_WAIT_DETAILS by str(
        "nextcloud.wait_details",
        "Sign in to your Nextcloud account and grant access. Kalita will continue automatically once confirmed.",
    )
    val NC_WAITING_STATUS by str("nextcloud.waiting_status", "Waiting for confirmation…")
    val NC_REOPEN_BROWSER by str("nextcloud.reopen_browser", "Open sign-in page again")
    val NC_CHANGE_SERVER by str("nextcloud.change_server", "Change server")
    val NC_NEW_FOLDER by str("nextcloud.new_folder", "+ New folder")
    val NC_NEW_FOLDER_PROMPT by str("nextcloud.new_folder_prompt", "Folder name:")
    val NC_SAFE_SUBFOLDER_NOTE by str(
        "nextcloud.safe_subfolder_note",
        "Data.mdb already exists in this folder — a timestamped subfolder is suggested to avoid " +
            "overwriting it.",
    )
    val NC_NEXT_CHOOSE_TEMPLATE by str("nextcloud.next_choose_template", "Next: choose template")
    val NC_OPEN_SELECTED by str("nextcloud.open_selected", "Open database")
    val NC_UPLOAD_MOVE by str("nextcloud.upload_move", "Move here")
    val NC_NEW_PATH_LABEL by str("nextcloud.new_path_label", "New database path on server:")

    val ANDROID_DB_SWITCHER_TITLE by str("android.db_switcher_title", "My databases")
    val ANDROID_DB_CURRENT_BADGE by str("android.db_current_badge", "current")
    val ANDROID_DB_ROOT_LABEL by str("android.db_root_label", "Main database (Data.mdb)")
    val ANDROID_DB_IMPORT_FILE by str("android.db_import_file", "Import .mdb file from device…")

    private val tplStepBadge by tpl("create_db.step_badge", "Step {step} of {total}")
    private val tplLangHeader by tpl("create_db.lang_header", "New database language: {language}")
    private val tplPreviewHeader by tpl("create_db.preview_header", "Will be created for \"{language}\":")
    private val tplTargetFile by tpl("create_db.target_file_label", "Target file: {path}")
    private val tplSafeNoteCloud by tpl(
        "create_db.safe_note_cloud",
        "Will be created in Nextcloud at {path} without overwriting existing files.",
    )
    private val tplCreateFailed by tpl("create_db.failed", "Failed to create database: {reason}")
    private val tplDbCountBadge by tpl("android.db_count_badge", "{count} local")

    fun stepBadge(
        step: Int,
        total: Int,
    ): String = tplStepBadge.format("step" to step, "total" to total)

    fun langHeader(language: String): String = tplLangHeader.format("language" to language)

    fun previewHeader(language: String): String = tplPreviewHeader.format("language" to language)

    fun targetFileLabel(path: String): String = tplTargetFile.format("path" to path)

    fun safeNoteCloud(path: String): String = tplSafeNoteCloud.format("path" to path)

    fun createFailed(reason: String?): String = tplCreateFailed.format("reason" to reason.orEmpty())

    fun dbCountBadge(count: Int): String = tplDbCountBadge.format("count" to count)
}
