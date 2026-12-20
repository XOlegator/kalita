// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.presentation

import kalita.presentation.MsgRegistry.str
import kalita.presentation.MsgRegistry.tpl

/** Desktop-specific localized strings for the cloud receipt companion dialog and guide. */
object CompanionDesktopStrings {
    val BANNER_EMPTY by str(
        "companion.desktop.banner_empty",
        "Cloud receipt folder (Nextcloud · receipt-inbox/): no pending receipts",
    )
    val COPY_PROMPT_SHORT by str("companion.desktop.copy_prompt_short", "Agent prompt")
    val INBOX_CLOUD_FOOTER_HINT by str(
        "companion.desktop.inbox_footer",
        "After confirming a cloud receipt, its photos move automatically to receipt-inbox/processed/",
    )
    val DIALOG_TITLE by str("companion.desktop.dialog_title", "Cloud receipts (Nextcloud)")
    val TAB_GUIDE by str("companion.desktop.tab_guide", "Agent guide")
    val DATE_FOLDERS_HEADER by str("companion.desktop.date_folders", "Folders by capture date (YYYY-MM-DD)")
    val AGENT_TIP_TITLE by str("companion.desktop.agent_tip_title", "Tip for working with an agent")
    val AGENT_TIP_BODY by str(
        "companion.desktop.agent_tip_body",
        "Ask your agent: \"Review new cloud receipts\" — it will call list_cloud_receipts and create drafts.",
    )
    val CACHED_FOR_AGENT by str("companion.desktop.cached", "cached locally for agent")
    val NOT_CACHED by str("companion.desktop.not_cached", "not cached locally yet")
    val BADGE_WAITING_AGENT by str("companion.desktop.waiting_agent", "Awaiting agent review")
    val META_TITLE by str("companion.desktop.meta_title", "Metadata (.meta.json)")
    val META_ACCOUNT by str("companion.desktop.meta_account", "Account (hint)")
    val META_DEVICE by str("companion.desktop.meta_device", "Device")
    val META_NOTE by str("companion.desktop.meta_note", "Phone note")
    val META_CACHE by str("companion.desktop.meta_cache", "Local cache")
    val COPY_PROMPT_BTN by str("companion.desktop.copy_prompt", "Copy prompt for agent")
    val OPEN_CACHE_BTN by str("companion.desktop.open_cache", "Open cache folder")
    val MARK_PROCESSED_BTN by str("companion.desktop.mark_processed", "Move to processed")
    val PROMPT_PREVIEW_TITLE by str(
        "companion.desktop.prompt_preview",
        "Prompt that will be copied for Claude / Codex / Gemini CLI:",
    )
    val PROMPT_COPIED by str("companion.desktop.prompt_copied", "Prompt copied to clipboard")
    val CLEANUP_FOOTER_LABEL by str("companion.desktop.cleanup_footer_label", "Auto-cleanup processed (processed/):")
    val CLEANUP_OPEN_BTN by str("companion.desktop.cleanup_open_btn", "Clean up processed…")
    val PROCESSED_BANNER by str(
        "companion.desktop.processed_banner",
        "Photos in receipt-inbox/processed/ are already saved to the database or rejected. " +
            "They are skipped by agents and can be safely deleted to free Nextcloud space.",
    )
    val COL_DATE by str("companion.desktop.col_date", "Date")
    val COL_RECEIPT by str("companion.desktop.col_receipt", "Receipt / Merchant")
    val COL_FRAMES by str("companion.desktop.col_frames", "Frames")
    val COL_SIZE by str("companion.desktop.col_size", "Size")
    val COL_DB_STATUS by str("companion.desktop.col_db_status", "DB status")
    val COL_AGE by str("companion.desktop.col_age", "Age")
    val STATUS_SAVED_PLAIN by str("companion.desktop.status_saved_plain", "✓ Saved")
    val STATUS_REJECTED by str("companion.desktop.status_rejected", "× Rejected")
    val STATUS_UNKNOWN by str("companion.desktop.status_unknown", "—")
    val STATS_USED by str("companion.desktop.stats_used", "Used in receipt-inbox/processed/:")
    val STATS_CACHE by str("companion.desktop.stats_cache", "Local cache on this PC:")
    val POLICY_SECTION by str("companion.desktop.policy_section", "Auto-cleanup rule (synced across PC and Android)")
    val CLEAN_NOW_SECTION by str("companion.desktop.clean_now", "Clean up now")
    val INCLUDE_FOLDERS_AND_CACHE by str(
        "companion.desktop.include_folders_cache",
        "Delete empty date folders and local cache",
    )
    val SAFE_NOTE by str(
        "companion.desktop.safe_note",
        "Safe: pending receipts in receipt-inbox/ and Data.mdb entries are never deleted.",
    )
    val LAST_CLEANUP_NONE by str("companion.desktop.last_cleanup_none", "Last auto-cleanup: not run yet")
    val MCP_BADGE by str("companion.desktop.mcp_badge", "✓ MCP + Skill ready")

    private val tplBannerTitle by tpl(
        "companion.desktop.banner_title",
        "Cloud receipt folder (Nextcloud · receipt-inbox/): {count} from Android ({dates})",
    )
    private val tplBannerSub by tpl(
        "companion.desktop.banner_sub",
        "Processed in processed/: {count} ({size}) · auto-cleanup: {policy} · " +
            "Parse with your subscribed AI agent at no API cost",
    )
    private val tplCloudOpenBtn by tpl("companion.desktop.open_btn", "Cloud receipts… ({count})")
    private val tplStatusPending by tpl("companion.desktop.status_pending", "{count} new receipt photos")
    private val tplTabProcessed by tpl("companion.desktop.tab_processed", "Processed ({count} · {size})")
    private val tplSelectedTitle by tpl("companion.desktop.selected_title", "Receipt {date} / {prefix}")
    private val tplSelectedSub by tpl(
        "companion.desktop.selected_sub",
        "{device} · {frames} · {size} · {cacheState}",
    )
    private val tplCleanupFooterStats by tpl(
        "companion.desktop.cleanup_footer_stats",
        "Processed: {count} ({size}){older}",
    )
    private val tplCleanupOlderSuffix by tpl(
        "companion.desktop.cleanup_older_suffix",
        " · older than {days} d.: {count}",
    )
    private val tplStatsReady by tpl("companion.desktop.stats_ready", "Older than {days} d. (ready to delete):")

    fun bannerTitle(
        count: Int,
        dates: String,
    ): String = tplBannerTitle.format("count" to CompanionStrings.receiptsCount(count), "dates" to dates)

    fun bannerSub(
        count: Int,
        size: String,
        policy: String,
    ): String =
        tplBannerSub.format(
            "count" to CompanionStrings.receiptsCount(count),
            "size" to size,
            "policy" to policy,
        )

    fun cloudOpenBtn(count: Int): String = tplCloudOpenBtn.format("count" to count)

    fun statusPending(count: Int): String = tplStatusPending.format("count" to count)

    fun tabProcessed(
        count: Int,
        size: String,
    ): String = tplTabProcessed.format("count" to count, "size" to size)

    fun selectedTitle(
        date: String,
        prefix: String,
    ): String = tplSelectedTitle.format("date" to date, "prefix" to prefix)

    fun selectedSub(
        device: String,
        frames: Int,
        size: String,
        cached: Boolean,
    ): String =
        tplSelectedSub.format(
            "device" to device,
            "frames" to CompanionStrings.framesCount(frames),
            "size" to size,
            "cacheState" to if (cached) CACHED_FOR_AGENT else NOT_CACHED,
        )

    fun cleanupFooterStats(
        count: Int,
        size: String,
        days: Int?,
        olderCount: Int,
    ): String {
        val older =
            if (days != null && days > 0) {
                tplCleanupOlderSuffix.format("days" to days, "count" to olderCount)
            } else {
                ""
            }
        return tplCleanupFooterStats.format(
            "count" to CompanionStrings.receiptsCount(count),
            "size" to size,
            "older" to older,
        )
    }

    fun statsReady(days: Int): String = tplStatsReady.format("days" to days)
}

/** Guide tab and agent prompt strings for [CompanionDesktopStrings]. */
object CompanionGuideStrings {
    val HOW_TITLE by str(
        "companion.guide.how_title",
        "How companion mode works (Android ↔ Nextcloud ↔ Desktop + AI agent)",
    )
    val STEP1_TITLE by str("companion.guide.step1_title", "1. Photo on Android")
    val STEP1_BODY by str(
        "companion.guide.step1_body",
        """Tap "Receipt" → "To cloud". Zero API cost, works offline too.""",
    )
    val STEP2_TITLE by str("companion.guide.step2_title", "2. Nextcloud folder")
    val STEP2_BODY by str(
        "companion.guide.step2_body",
        "receipt-inbox/YYYY-MM-DD/ + .meta.json (account, note).",
    )
    val STEP3_TITLE by str("companion.guide.step3_title", "3. AI agent on PC")
    val STEP3_BODY by str(
        "companion.guide.step3_body",
        "On request, parses photos under your subscription → propose_receipt.",
    )
    val STEP4_TITLE by str("companion.guide.step4_title", "4. Review & cleanup")
    val STEP4_BODY by str(
        "companion.guide.step4_body",
        "Confirm in Kalita → move to processed/ and auto-cleanup.",
    )
    val TREE_TITLE by str("companion.guide.tree_title", "Folder structure next to Data.mdb")
    val TREE_DESC by str(
        "companion.guide.tree_desc",
        "The agent receives the path, structure, and pending count automatically from get_context / " +
            "kalita://context and the kalita-bookkeeping skill.",
    )
    val TOOLS_TITLE by str("companion.guide.tools_title", "Tools for AI agent (MCP and CLI)")
    val TOOL_CONTEXT_DESC by str("companion.guide.tool_context", "path, structure and pending receipt count")
    val TOOL_FETCH_DESC by str("companion.guide.tool_fetch", "list and download photos to local cache")
    val TOOL_MARK_DESC by str("companion.guide.tool_mark", "move photos to processed/ after review")
    val TOOL_PROMPT_DESC by str("companion.guide.tool_prompt", "ready command in Claude / Cursor / CLI")
    val PROMPT_TITLE by str("companion.guide.prompt_title", "Prompt for your AI agent")
    val PROMPT_DESC by str(
        "companion.guide.prompt_desc",
        "Paste into Claude Desktop, Claude Code, Codex or Gemini CLI — the agent checks the cloud " +
            "folder and creates receipt drafts:",
    )
    val OPEN_SKILL_BTN by str("companion.guide.open_skill", "Open SKILL.md")
    val LOCATIONS_TITLE by str("companion.guide.locations_title", "Locations and safety")
    val SAFETY_NOTE by str(
        "companion.guide.safety_note",
        "The agent never deletes pending photos on its own; " +
            "processed/ cleanup follows your retention rule or runs manually.",
    )
    val TIP_FOOTER by str(
        "companion.guide.tip_footer",
        "Tip: in Claude Desktop / Cursor you can launch the built-in MCP prompt " +
            "\"process_cloud_receipts\" in 1 click.",
    )

    private val tplStatusSaved by tpl("companion.desktop.status_saved", "✓ Saved ({id})")
    private val tplCandidatesLegend by tpl(
        "companion.desktop.candidates_legend",
        "Highlighted in red: {count} older than {days} d. ({size}) — " +
            "cleanup candidates under the current rule.",
    )
    private val tplLastCleanup by tpl(
        "companion.desktop.last_cleanup",
        "Last auto-cleanup: {date} (deleted {count} · {size})",
    )
    private val tplPromptBody by tpl(
        "companion.guide.prompt_body",
        """
        Check Kalita's cloud receipt folder (receipt-inbox/){dates}.
        1. List pending photos (list_cloud_receipts) and fetch frames (fetch_cloud_receipt).
        2. Group pages of multi-page receipts (_rNN_p1, _p2) and respect hints in .meta.json (account and note).
        3. Recognize items, pick budget items via get_receipt_hints, and submit drafts via propose_receipt.
        4. After my confirmation, move processed photos to receipt-inbox/processed/.
        """.trimIndent(),
    )
    private val tplPromptDates by tpl("companion.guide.prompt_dates", " for {dates}")

    fun statusSaved(id: String?): String =
        if (id.isNullOrBlank()) CompanionDesktopStrings.STATUS_SAVED_PLAIN else tplStatusSaved.format("id" to id)

    fun candidatesLegend(
        count: Int,
        days: Int,
        size: String,
    ): String =
        tplCandidatesLegend.format(
            "count" to CompanionStrings.receiptsCount(count),
            "days" to days,
            "size" to size,
        )

    fun lastCleanup(
        date: String,
        count: Int,
        size: String,
    ): String =
        tplLastCleanup.format(
            "date" to date,
            "count" to CompanionStrings.receiptsCount(count),
            "size" to size,
        )

    fun agentPrompt(datesHint: String?): String {
        val dates = if (datesHint.isNullOrBlank()) "" else tplPromptDates.format("dates" to datesHint)
        return tplPromptBody.format("dates" to dates)
    }
}
