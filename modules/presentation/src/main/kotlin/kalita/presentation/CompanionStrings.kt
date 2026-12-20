// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl
import kalita.presentation.MsgRegistry.tplPlural
import java.math.BigDecimal

/** Shared localized strings for Android ↔ Desktop Nextcloud companion receipt inbox & cleanup. */
object CompanionStrings {
    val POLICY_DELETE_IMMEDIATELY by str(
        "companion.policy.delete_immediately",
        "Delete immediately after confirmation",
    )
    val POLICY_7_DAYS by str("companion.policy.7_days", "Keep 7 days in processed/")
    val POLICY_30_DAYS by str("companion.policy.30_days", "Keep 30 days in processed/ (recommended)")
    val POLICY_90_DAYS by str("companion.policy.90_days", "Keep 90 days in processed/")
    val POLICY_MANUAL_ONLY by str("companion.policy.manual_only", "Do not delete automatically (manual only)")
    val POLICY_SHORT_IMMEDIATE by str("companion.policy_short.immediate", "Immediate")
    val POLICY_SHORT_7_DAYS by str("companion.policy_short.7_days", "7 days")
    val POLICY_SHORT_30_DAYS by str("companion.policy_short.30_days", "30 days")
    val POLICY_SHORT_90_DAYS by str("companion.policy_short.90_days", "90 days")
    val POLICY_SHORT_MANUAL by str("companion.policy_short.manual", "Manual")
    val UNIT_BYTES by str("companion.unit.bytes", "B")
    val UNIT_KB by str("companion.unit.kb", "KB")
    val UNIT_MB by str("companion.unit.mb", "MB")

    val MODE_SHEET_TITLE by str("companion.mode.title", "How to process the receipt?")
    val MODE_SHEET_SUBTITLE by str(
        "companion.mode.subtitle",
        "Cloud database — save photos for an AI agent on your computer with zero API cost.",
    )
    val MODE_CLOUD_TITLE by str("companion.mode.cloud_title", "Save to cloud")
    val MODE_CLOUD_BADGE by str("companion.mode.cloud_badge", "0 API cost")
    val MODE_CLOUD_DESC by str(
        "companion.mode.cloud_desc",
        "For parsing by your desktop AI agent under your subscription and review in desktop Kalita.",
    )
    val MODE_RECOGNIZE_TITLE by str("companion.mode.recognize_title", "Recognize now")
    val MODE_RECOGNIZE_BADGE by str("companion.mode.recognize_badge", "API · QR · Chat")
    val MODE_RECOGNIZE_DESC by str(
        "companion.mode.recognize_desc",
        "Take a photo and parse on phone via API key, Serbian QR code, or external chat.",
    )
    val API_STATUS_NOT_CONFIGURED by str(
        "companion.mode.api_unset",
        "API status: key not set (QR and chat available)",
    )
    val MODE_REMEMBER_CHOICE by str(
        "companion.mode.remember",
        "Remember choice (can change on capture screen)",
    )

    val TAB_TO_CLOUD by str("companion.capture.tab_cloud", "To cloud (PC)")
    val TAB_RECOGNIZE by str("companion.capture.tab_recognize", "Recognize (API/QR)")
    val STATUS_ONLINE by str("companion.status.online", "Online")
    val STATUS_OFFLINE by str("companion.status.offline", "Offline")
    val CAPTURE_LONG_RECEIPT_ADD by str("companion.capture.add_frame", "Long receipt?\nAdd frame")
    val CAPTURE_HINT_TITLE by str("companion.capture.hint_title", "Hint for agent (optional)")
    val CAPTURE_HINT_ACCOUNT by str("companion.capture.hint_account", "Payment account (.meta.json):")
    val CAPTURE_HINT_NO_ACCOUNT by str("companion.capture.hint_none", "Do not specify")
    val CAPTURE_HINT_NOTE by str("companion.capture.hint_note", "Note:")
    val CAPTURE_HINT_NOTE_PLACEHOLDER by str(
        "companion.capture.hint_note_placeholder",
        "e.g. Weekend groceries + household",
    )
    val CAPTURE_SAVE_AND_NEXT by str("companion.capture.save_and_next", "Save and take another receipt")
    val CAPTURE_CLOUD_SAVED by str("companion.capture.saved", "Saved to cloud receipt inbox")
    val CAPTURE_CLOUD_QUEUED by str(
        "companion.capture.queued",
        "Queued for upload when network is available",
    )

    val CLOUD_RECEIPTS_TITLE by str("companion.screen.title", "Cloud receipts")
    val CLOUD_RECEIPTS_MENU by str("companion.screen.menu", "Cloud receipts…")
    val UPLOAD_RETRY_BUTTON by str("companion.queue.send", "Send")
    val STATUS_WAITING_PC by str("companion.receipt.waiting_pc", "Waiting for PC")
    val STATUS_QR_FOUND by str("companion.receipt.qr_found", "QR found")
    val STATUS_IN_CLOUD by str("companion.receipt.in_cloud", "In cloud")
    val STATUS_QUEUED by str("companion.receipt.queued", "Queued")
    val NO_NOTE by str("companion.receipt.no_note", "no note")
    val NO_ACCOUNT_HINT by str("companion.receipt.no_account", "Account not specified")
    val EMPTY_PENDING_CLOUD by str("companion.screen.empty_pending", "No pending cloud receipts")
    val EMPTY_PROCESSED_CLOUD by str("companion.screen.empty_processed", "No processed cloud receipts")
    val DELETE_PENDING_CONFIRM_TITLE by str("companion.delete.title", "Delete cloud receipt?")
    val DELETE_PENDING_CONFIRM_BODY by str(
        "companion.delete.body",
        "All frames of this receipt will be deleted from Nextcloud before agent review.",
    )
    val CLEANUP_SECTION_TITLE by str("companion.cleanup.title", "Processed photos cleanup")
    val CLEANUP_AUTO_LABEL by str("companion.cleanup.auto_label", "Auto-cleanup processed")
    val CLEANUP_ALL_CONFIRM_TITLE by str("companion.cleanup.confirm_all_title", "Delete all processed photos?")

    private val tplReceipts by tplPlural("companion.count.receipts", "{count} receipt", "{count} receipts")
    private val tplFrames by tplPlural("companion.count.frames", "{count} frame", "{count} frames")
    private val tplDays by tplPlural("companion.count.days", "{count} d.", "{count} d.")
    private val tplCloudOfflineHint by tpl("companion.mode.offline_hint", "{folder} · works offline too")
    private val tplApiConfigured by tpl("companion.mode.api_set", "API status: key configured ({provider})")
    private val tplGroupLabel by tpl("companion.capture.group", "Photo group: {prefix} (one receipt)")
    private val tplFramesHeader by tpl("companion.capture.frames_header", "Frames of this receipt: {count} of {max}")

    fun receiptsCount(count: Int): String = tplReceipts.format(count, "count" to count)

    fun framesCount(count: Int): String = tplFrames.format(count, "count" to count)

    fun daysCount(count: Int): String = tplDays.format(count, "count" to count)

    fun policyLabel(policyId: String): String =
        when (policyId) {
            "delete_immediately" -> POLICY_DELETE_IMMEDIATELY
            "7_days" -> POLICY_7_DAYS
            "30_days" -> POLICY_30_DAYS
            "90_days" -> POLICY_90_DAYS
            "manual_only" -> POLICY_MANUAL_ONLY
            else -> POLICY_30_DAYS
        }

    fun policyShortLabel(policyId: String): String =
        when (policyId) {
            "delete_immediately" -> POLICY_SHORT_IMMEDIATE
            "7_days" -> POLICY_SHORT_7_DAYS
            "30_days" -> POLICY_SHORT_30_DAYS
            "90_days" -> POLICY_SHORT_90_DAYS
            "manual_only" -> POLICY_SHORT_MANUAL
            else -> POLICY_SHORT_30_DAYS
        }

    fun formatByteSize(bytes: Long): String {
        val kb = 1024.0
        val mb = kb * 1024.0
        return when {
            bytes >= mb -> "${Formatter.amount(BigDecimal.valueOf(bytes / mb), scale = 1)} $UNIT_MB"
            bytes >= kb -> "${Formatter.amount(BigDecimal.valueOf(bytes / kb), scale = 0)} $UNIT_KB"
            else -> "$bytes $UNIT_BYTES"
        }
    }

    fun cloudOfflineHint(folder: String): String = tplCloudOfflineHint.format("folder" to folder)

    fun apiStatusConfigured(provider: String): String = tplApiConfigured.format("provider" to provider)

    fun groupLabel(prefix: String): String = tplGroupLabel.format("prefix" to prefix)

    fun framesHeader(
        count: Int,
        max: Int,
    ): String = tplFramesHeader.format("count" to count, "max" to max)
}

/** Secondary formatting helpers split out to satisfy Detekt's function-count limit. */
object CompanionFormatStrings {
    private val tplCompressed by tpl("companion.capture.compressed", "~{size} (compressed)")
    private val tplPageLabel by tpl("companion.capture.page_label", "Page {index} · p{index}.{ext}")
    private val tplPendingSummary by tpl("companion.capture.pending_summary", "Pending on PC: {count}")
    private val tplProcessedLink by tpl(
        "companion.capture.processed_link",
        "Processed: {count} ({size}) · Queue & cleanup",
    )
    private val tplSaveToCloud by tpl("companion.capture.save_cloud", "Save to cloud ({frames})")
    private val tplQueueOffline by tpl("companion.capture.queue_offline", "Queue for upload ({frames})")
    private val tplTabPending by tpl("companion.screen.tab_pending", "Pending ({count})")
    private val tplTabProcessed by tpl("companion.screen.tab_processed", "Processed ({count})")
    private val tplUploadQueueHeader by tpl("companion.queue.header", "In upload queue ({count})")
    private val tplUploadQueueHint by tpl(
        "companion.queue.hint",
        "Will upload to {folder} when network is available",
    )

    fun compressedSize(size: String): String = tplCompressed.format("size" to size)

    fun pageLabel(
        index: Int,
        ext: String,
    ): String = tplPageLabel.format("index" to index, "ext" to ext)

    fun pendingSummary(count: Int): String = tplPendingSummary.format("count" to CompanionStrings.receiptsCount(count))

    fun processedLink(
        count: Int,
        size: String,
    ): String = tplProcessedLink.format("count" to CompanionStrings.receiptsCount(count), "size" to size)

    fun saveToCloud(frames: Int): String = tplSaveToCloud.format("frames" to CompanionStrings.framesCount(frames))

    fun queueOffline(frames: Int): String = tplQueueOffline.format("frames" to CompanionStrings.framesCount(frames))

    fun tabPending(count: Int): String = tplTabPending.format("count" to count)

    fun tabProcessed(count: Int): String = tplTabProcessed.format("count" to count)

    fun uploadQueueHeader(count: Int): String =
        tplUploadQueueHeader.format("count" to CompanionStrings.receiptsCount(count))

    fun uploadQueueHint(folder: String): String = tplUploadQueueHint.format("folder" to folder)
}

/** Cleanup formatting helpers split out to satisfy Detekt's function-count limit. */
object CompanionCleanupStrings {
    private val tplCleanupDesc by tpl(
        "companion.cleanup.desc",
        "Folder receipt-inbox/processed/ contains {count} processed receipts ({size}). " +
            "Pending receipts are never touched.",
    )
    private val tplCleanupOlderBtn by tpl(
        "companion.cleanup.older_btn",
        "Delete older than {days} d. ({count} · {size})",
    )
    private val tplCleanupAllBtn by tpl("companion.cleanup.all_btn", "Delete all processed ({count} · {size})…")
    private val tplCleanupAllBody by tpl(
        "companion.cleanup.confirm_all_body",
        "This deletes {count} ({size}) from receipt-inbox/processed/ and local cache. " +
            "Pending receipts and Data.mdb are untouched.",
    )
    private val tplCleanupDone by tpl("companion.cleanup.done", "Deleted {count} ({size})")

    fun cleanupDesc(
        count: Int,
        size: String,
    ): String = tplCleanupDesc.format("count" to CompanionStrings.receiptsCount(count), "size" to size)

    fun cleanupOlderButton(
        days: Int,
        count: Int,
        size: String,
    ): String =
        tplCleanupOlderBtn.format(
            "days" to days,
            "count" to CompanionStrings.receiptsCount(count),
            "size" to size,
        )

    fun cleanupAllButton(
        count: Int,
        size: String,
    ): String = tplCleanupAllBtn.format("count" to CompanionStrings.receiptsCount(count), "size" to size)

    fun cleanupAllBody(
        count: Int,
        size: String,
    ): String = tplCleanupAllBody.format("count" to CompanionStrings.receiptsCount(count), "size" to size)

    fun cleanupDone(
        count: Int,
        size: String,
    ): String = tplCleanupDone.format("count" to CompanionStrings.receiptsCount(count), "size" to size)
}
