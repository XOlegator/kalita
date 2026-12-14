// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl

/** Android-specific UI strings shared through the common translation catalog. */
object AndroidUiStrings {
    val OPEN_DATABASE_BUTTON by str("android.open_database_button", "Open database (Data.mdb)")
    val OPEN_DATABASE_MENU by str("android.open_database_menu", "Open another database…")
    val RECEIPT_BUTTON by str("android.receipt_button", "Receipt")
    val FILTERS_DESC by str("android.filters_desc", "Filters")
    val MENU_DESC by str("android.menu_desc", "Menu")
    val SUMMARY_TOGGLE by str("android.period_totals", "Period totals")
    val STATE_ON by str("android.state_on", "On")
    val STATE_OFF by str("android.state_off", "Off")
    val DICTIONARIES_MENU by str("android.dictionaries_menu", "Dictionaries")
    val EXPORT_MENU by str("android.export_menu", "Export")
    val LOAD_RECEIPT_MENU by str("android.load_receipt_menu", "Load receipt from file…")
    val INVALID_RECEIPT_FILE by str("android.invalid_receipt_file", "This is not a receipt review file")
    val RECEIPT_ALREADY_PROCESSED by str("android.receipt_already_processed", "This receipt is already processed")
    val QR_NOT_FOUND by str(
        "android.qr_not_found",
        "QR code not found. Try a sharper photo or AI photo recognition.",
    )
    val OPERATION_DELETED_BADGE by str("android.operation_deleted", "Deleted operation")
    val CAPTURE_TITLE by str("android.capture_title", "Receipt from photo")
    val CAPTURE_NO_KEY_HINT by str(
        "android.capture_no_key_hint",
        "No API key configured: you can recognize the receipt via a chat app (\"No key\" section below) " +
            "or configure a key.",
    )
    val CAPTURE_CONFIGURE_KEY by str("android.capture_configure_key", "Configure key")
    val CAPTURE_TAKE_PHOTO by str("android.capture_take_photo", "Take photo")
    val CAPTURE_FROM_GALLERY by str("android.capture_from_gallery", "From gallery")
    val CAPTURE_RECOGNIZE by str("android.capture_recognize", "Recognize")
    val CAPTURE_NEXT_RECEIPT by str("android.capture_next_receipt", "Next receipt")
    val CAPTURE_NEXT_QUESTION by str("android.capture_next_question", "Add another receipt?")
    val CAPTURE_MANUAL_SECTION by str("android.capture_manual_section", "No key — via your chat app")
    val CAPTURE_SHARE_PROMPT by str("android.capture_share_prompt", "Send photos and instructions")
    val CAPTURE_PASTE_REPLY by str("android.capture_paste_reply", "Paste reply from clipboard")
    val IMAGE_READ_FAILED by str("android.image_read_failed", "Failed to read image")
    val PHOTO_UNAVAILABLE by str("android.photo_unavailable", "Image unavailable or loading")
    val DELETE_PHOTOS_TITLE by str("android.delete_photos_title", "Delete receipt photos?")
    val DELETE_PHOTOS_TEXT by str(
        "android.delete_photos_text",
        "Local image copies will be removed. The receipt and original gallery photos remain.",
    )
    val DELETE_PHOTOS_BUTTON by str("android.delete_photos_button", "Delete receipt photos")
    val READ_ONLY_CANNOT_SAVE by str("android.read_only_cannot_save", "Database is read-only — cannot save")
    val CSV_PREVIEW_TITLE by str("android.csv_preview_title", "Preview (blank rows excluded)")
    val CSV_START_ROW_LABEL by str("android.csv_start_row", "First data row (from 1)")
    val RULE_ADD by str("android.rule_add", "Add rule")
    val DICT_WORD_ADD by str("android.dict_word_add", "Add word")
    val RULE_ANY_MERCHANT by str("android.rule_any_merchant", "Any merchant")
    val RULE_ANY_ITEM by str("android.rule_any_item", "Any item")
    val RULE_DISABLE by str("android.rule_disable", "Disable")
    val RULE_RESET by str("android.rule_reset", "Reset")
    val RULES_HEADER by str("android.rules_header", "Rules (top to bottom)")
    val MY_DICTIONARY_HEADER by str("android.my_dictionary_header", "My dictionary")

    private val tplFrameTitle by tpl("android.frame_title", "Frame {index} of {total}")
    private val tplFrameDesc by tpl("android.frame_desc", "Receipt frame {index}")
    private val tplOpenFrame by tpl("android.open_frame", "Open frame {index}")
    private val tplFramesCount by tpl("android.frames_count", "Receipt photos: {count}")
    private val tplClearColumn by tpl("android.clear_column", "Clear: {column}")
    private val tplUnavailableCategory by tpl("android.unavailable_category", "id:{id} (unavailable)")
    private val tplRatesWriteConflict by tpl(
        "android.rates_write_conflict",
        "Not saved: data was modified externally, retry download.",
    )
    private val tplRatesWriteFailed by tpl("android.rates_write_failed", "Not saved: {reason}")
    private val tplRecognizeCount by tpl("android.capture_recognize_count", "Recognize ({count})")

    fun frameTitle(
        index: Int,
        total: Int,
    ): String = tplFrameTitle.format("index" to index, "total" to total)

    fun frameDesc(index: Int): String = tplFrameDesc.format("index" to index)

    fun openFrame(index: Int): String = tplOpenFrame.format("index" to index)

    fun framesCount(count: Int): String = tplFramesCount.format("count" to count)

    fun clearColumn(label: String): String = tplClearColumn.format("column" to label)

    fun unavailableCategory(id: Long): String = tplUnavailableCategory.format("id" to id)

    fun ratesWriteFailed(reason: String?): String =
        if (reason == null) tplRatesWriteConflict.format() else tplRatesWriteFailed.format("reason" to reason)

    fun recognizeCount(count: Int): String = tplRecognizeCount.format("count" to count)
}
