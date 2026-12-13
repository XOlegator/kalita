// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl
import kalita.presentation.MsgRegistry.tplPlural

/** Android strings for receipt capture, categorization dialogs, duplicate checks, and inbox modals. */
object AndroidWorkflowStrings {
    val CHECKING_PROGRESS by str("android.checking_progress", "Checking…")
    val SETTINGS_SAVED by str("android.settings_saved", "Settings saved")
    val PICKER_DONE by str("android.picker_done", "Done")
    val COLLAPSE by str("android.collapse", "Collapse")
    val EXPAND by str("android.expand", "Expand")

    val RULES_PRIORITY_HINT by str(
        "android.rules_priority_hint",
        "Categorization rules — first match wins",
    )
    val RULE_KIND_RULE by str("android.rule_kind_rule", "Rule")
    val RULE_KIND_WORD by str("android.rule_kind_word", "Word")
    val RULE_VALIDATION_HINT by str(
        "android.rule_validation_hint",
        "Specify a condition and an active expense category",
    )
    val RULE_DISABLED_VALUE by str("android.rule_disabled", "disabled")
    val RETRY by str("android.retry", "Retry")
    val SELECT_CATEGORY_HINT by str("android.select_category", "Select category")
    val CATEGORY_NAME_LABEL by str("android.category_name_label", "Category name")
    val PICK_CATEGORY_LABEL by str("android.pick_category_label", "Pick category")
    val ENTER_NAME_ERROR by str("android.enter_name_error", "Enter a name")
    val EXPENSE_CATEGORY_LABEL by str("android.expense_category_label", "Expense category")
    val ITEM_TEXT_LABEL by str("android.item_text_label", "Item text")

    val CAPTURE_SETTINGS by str("android.capture_settings", "Settings")
    val CAPTURE_FAILED by str("android.capture_failed", "Could not recognize receipt")
    val CAPTURE_RECOGNIZING by str("android.capture_recognizing", "  Recognizing…")
    val CAPTURE_QR_FAILED by str("android.capture_qr_failed", "Could not read QR")
    val CAPTURE_OPEN_CHOOSER_FAILED by str(
        "android.capture_chooser_failed",
        "Could not open app chooser",
    )
    val CAPTURE_CLIPBOARD_EMPTY by str(
        "android.capture_clipboard_empty",
        "Clipboard is empty — copy the chat reply",
    )
    val CAPTURE_REPLY_PARSE_FAILED by str("android.capture_reply_parse_failed", "Could not parse reply")
    val CAPTURE_QR_TITLE by str("android.capture_qr_title", "Serbian fiscal receipt")
    val CAPTURE_QR_DESC by str(
        "android.capture_qr_desc",
        "QR verification sends the URL to the Serbian tax service, without sending images. " +
            "If the QR code cannot be read or the service is unavailable, use photo recognition below.",
    )
    val CAPTURE_QR_BUTTON by str("android.capture_qr_button", "Verify Serbian QR")
    val CAPTURE_MANUAL_STEPS by str(
        "android.capture_manual_steps",
        """
        1. Tap "Send photos and instructions" and pick an app (Claude, etc.). If the app doesn't receive the text, it is already copied — paste it manually.
        2. Wait for the reply and copy all of it.
        3. Tap "Paste reply from clipboard" — the review screen will open.
        """.trimIndent(),
    )
    val CAPTURE_PRIVACY_NOTE by str(
        "android.capture_privacy_note",
        "Photos are sent to your chosen recognition service. Entries are saved to the database only after your review.",
    )
    val CAPTURE_FRAME_DESC by str("android.capture_frame_desc", "Receipt frame")
    val CAPTURE_CHOOSER_TITLE by str("android.capture_chooser_title", "Send receipt to…")
    val CAPTURE_DIALOG_TITLE by str("android.capture_dialog_title", "Receipt recognition")
    val CAPTURE_API_URL by str("android.capture_api_url", "API URL")
    val CAPTURE_MODEL by str("android.capture_model", "Model (vision-capable)")
    val CAPTURE_API_KEY by str("android.capture_api_key", "API key")
    val CAPTURE_API_KEY_HINT by str(
        "android.capture_api_key_hint",
        "The key is stored securely on the device. Any OpenAI-compatible vision service works: " +
            "Claude, OpenAI, OpenRouter, etc. (text-only models cannot read receipts).",
    )
    val CAPTURE_KEY_NOT_CONFIGURED by str(
        "android.capture_key_missing",
        "Recognition is not configured — enter an API key in settings",
    )
    val IMAGE_DECODE_FAILED by str("android.image_decode_failed", "Could not decode image")
    val TOO_MANY_FRAMES by str("android.too_many_frames", "Too many receipt images")
    val FRAME_STORAGE_INIT_FAILED by str(
        "android.frame_storage_init_failed",
        "Could not create frame storage",
    )
    val INVALID_FRAME_DIR by str("android.invalid_frame_dir", "Invalid frame directory")

    val INBOX_VERIFY_OP_TITLE by str("android.inbox_verify_op", "Verify operation")
    val INBOX_RECOVERY_CONFIRM by str(
        "android.inbox_recovery_confirm",
        "Check the database journal before restoring. A wrong choice may create a duplicate operation. Are you sure?",
    )
    val INBOX_APPROVE_SELECTED by str("android.inbox_approve_selected", "Confirm selected draft?")
    val INBOX_REJECT_SELECTED by str("android.inbox_reject_selected", "Reject selected draft?")
    val INBOX_FILL_REQUIRED by str(
        "android.inbox_fill_required",
        "Fill in missing required fields before confirming",
    )
    val INBOX_NO_DIR by str("android.inbox_no_dir", "Inbox directory is missing")
    val UNKNOWN_ACTION by str("android.unknown_action", "Unknown action")

    private val tplDuplicatesLimitsHelp by tpl(
        "android.duplicates_limits_help",
        "Tolerance must be 0 to {maxTol}; day window 0 to {maxDays}",
    )
    private val tplRuleDefaultFormat by tpl(
        "android.rule_default_format",
        "{text} → {meaning} (default: {defaultMeaning})",
    )
    private val tplUnavailableCategoryId by tpl("android.unavailable_cat_id", "Unavailable: {id}")
    private val tplCaptureInstructions by tpl(
        "android.capture_instructions",
        "Take photos of the receipt or choose from gallery. For long receipts, shoot sections top to bottom " +
            "so adjacent frames slightly overlap. Up to {max} frames.",
    )
    private val tplCaptureFramesHeader by tpl(
        "android.capture_frames_header",
        "Frames: {count} — top to bottom",
    )
    private val tplInboxApproveReceipt by tplPlural(
        "android.inbox_approve_receipt",
        "Confirm receipt line ({count})?",
        "Confirm all lines of the receipt ({count})?",
    )

    fun duplicatesLimitsHelp(
        maxTol: String,
        maxDays: Int,
    ): String = tplDuplicatesLimitsHelp.format("maxTol" to maxTol, "maxDays" to maxDays)

    fun ruleDefaultFormat(
        text: String,
        meaning: String?,
        defaultMeaning: String,
    ): String =
        tplRuleDefaultFormat.format(
            "text" to text,
            "meaning" to (meaning ?: RULE_DISABLED_VALUE),
            "defaultMeaning" to defaultMeaning,
        )

    fun unavailableCategoryId(id: Long): String = tplUnavailableCategoryId.format("id" to id)

    fun captureInstructions(max: Int): String = tplCaptureInstructions.format("max" to max)

    fun captureFramesHeader(count: Int): String = tplCaptureFramesHeader.format("count" to count)

    fun inboxApproveReceipt(count: Int): String = tplInboxApproveReceipt.format(count, "count" to count)
}
