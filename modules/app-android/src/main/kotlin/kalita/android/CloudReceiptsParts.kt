// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kalita.presentation.CompanionCleanupStrings
import kalita.presentation.CompanionFormatStrings
import kalita.presentation.CompanionStrings
import kalita.presentation.Strings
import kalita.sync.CloudReceiptGroup
import kalita.sync.CloudReceiptRetentionPolicy
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private const val QUEUE_CARD_DARK_BG = 0xFF332919L
private const val QUEUE_CARD_DARK_BORDER = 0xFF7B5D2EL
private const val QUEUE_CARD_LIGHT_BG = 0xFFFFF4E0L
private const val QUEUE_CARD_LIGHT_BORDER = 0xFFD0A254L
private const val TEAL_ACCENT_DARK = 0xFF4EA8A6L
private const val TEAL_ACCENT_LIGHT = 0xFF006A68L
private const val QR_BADGE_DARK_BG = 0xFF1E3A2AL
private const val QR_BADGE_DARK_FG = 0xFF81C784L
private const val QR_BADGE_LIGHT_BG = 0xFFE3F4E7L
private const val QR_BADGE_LIGHT_FG = 0xFF1B5E20L

@Composable
internal fun OfflineUploadQueueCard(
    queued: List<QueuedCloudReceipt>,
    remoteInboxFolder: String,
    busy: Boolean,
    onRetry: () -> Unit,
) {
    val dark = isSystemInDarkTheme()
    val bg = Color(if (dark) QUEUE_CARD_DARK_BG else QUEUE_CARD_LIGHT_BG)
    val border = Color(if (dark) QUEUE_CARD_DARK_BORDER else QUEUE_CARD_LIGHT_BORDER)
    val todayFolder = "$remoteInboxFolder/${LocalDate.now()}"
    Surface(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, border),
        color = bg,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "⏳ ${CompanionFormatStrings.uploadQueueHeader(queued.size)}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            for (item in queued) {
                val timePart = item.capturedAt.substringAfter('T', "").take(5)
                val notePart = item.note?.let { " · «$it»" }.orEmpty()
                val sizeText = CompanionStrings.formatByteSize(item.totalBytes)
                val framesText = CompanionStrings.framesCount(item.frameFiles.size)
                Text(
                    "$timePart · $framesText ($sizeText)$notePart",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    CompanionFormatStrings.uploadQueueHint(todayFolder),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                OutlinedButton(
                    onClick = onRetry,
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(CompanionStrings.UPLOAD_RETRY_BUTTON)
                }
            }
        }
    }
}

@Composable
internal fun CloudReceiptCard(
    group: CloudReceiptGroup,
    highlightCandidate: Boolean,
    busy: Boolean,
    onDelete: (() -> Unit)?,
) {
    val dark = isSystemInDarkTheme()
    val accent = Color(if (dark) TEAL_ACCENT_DARK else TEAL_ACCENT_LIGHT)
    val borderColor =
        if (highlightCandidate) {
            MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.outlineVariant
        }
    val container =
        if (highlightCandidate) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        }
    Surface(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, borderColor),
        color = container,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CloudReceiptIconBox()
            CloudReceiptBodyColumn(group, accent, dark, Modifier.weight(1f))
            if (onDelete != null) {
                IconButton(onClick = onDelete, enabled = !busy, modifier = Modifier.size(48.dp)) {
                    Icon(
                        painterResource(R.drawable.material_delete_forever),
                        contentDescription = Strings.DELETE,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CloudReceiptIconBox() {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.size(48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text("🧾", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun CloudReceiptBodyColumn(
    group: CloudReceiptGroup,
    accent: Color,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        CloudReceiptTitleRow(group, accent, dark)
        val account = group.meta?.accountHint ?: CompanionStrings.NO_ACCOUNT_HINT
        val note = group.meta?.note?.let { "«$it»" } ?: CompanionStrings.NO_NOTE
        Text(
            "$account · $note",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val size = CompanionStrings.formatByteSize(group.totalBytes)
        val ageSuffix =
            group.parsedDate
                ?.let { d ->
                    val days =
                        ChronoUnit.DAYS
                            .between(d, LocalDate.now())
                            .toInt()
                            .coerceAtLeast(0)
                    " · ${CompanionStrings.daysCount(days)}"
                }.orEmpty()
        Text(
            "$size · ✓ ${CompanionStrings.STATUS_IN_CLOUD}$ageSuffix",
            style = MaterialTheme.typography.labelSmall,
            color = accent,
        )
    }
}

@Composable
private fun CloudReceiptTitleRow(
    group: CloudReceiptGroup,
    accent: Color,
    dark: Boolean,
) {
    val timeLabel =
        group.prefix
            .substringBefore('_')
            .replace('-', ':')
            .take(5)
    val shortId = group.prefix.substringAfter('_', group.prefix)
    val framesText = CompanionStrings.framesCount(group.pages.size)
    val hasQr = !group.meta?.qrUrl.isNullOrBlank()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$timeLabel · $shortId · $framesText",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(end = 6.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!group.processed) {
            val badgeBg =
                if (hasQr) {
                    Color(if (dark) QR_BADGE_DARK_BG else QR_BADGE_LIGHT_BG)
                } else {
                    accent.copy(alpha = 0.16f)
                }
            val badgeFg =
                if (hasQr) {
                    Color(if (dark) QR_BADGE_DARK_FG else QR_BADGE_LIGHT_FG)
                } else {
                    accent
                }
            Surface(color = badgeBg, shape = RoundedCornerShape(10.dp)) {
                Text(
                    if (hasQr) CompanionStrings.STATUS_QR_FOUND else CompanionStrings.STATUS_WAITING_PC,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeFg,
                )
            }
        }
    }
}

internal data class CleanupCardState(
    val processed: List<CloudReceiptGroup>,
    val policy: CloudReceiptRetentionPolicy,
    val busy: Boolean,
)

@Composable
internal fun ProcessedCleanupCard(
    state: CleanupCardState,
    onSelectPolicy: (CloudReceiptRetentionPolicy) -> Unit,
    onDeleteOlder: (days: Int) -> Unit,
    onRequestDeleteAll: () -> Unit,
) {
    val processed = state.processed
    val totalBytes = processed.sumOf { it.totalBytes }
    val thresholdDays = state.policy.days?.takeIf { it > 0 }
    val candidates =
        if (thresholdDays == null) {
            emptyList()
        } else {
            val today = LocalDate.now()
            processed.filter { g -> g.parsedDate?.let { ChronoUnit.DAYS.between(it, today) > thresholdDays } == true }
        }
    val candidateBytes = candidates.sumOf { it.totalBytes }

    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                CompanionStrings.CLEANUP_SECTION_TITLE,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                CompanionCleanupStrings.cleanupDesc(processed.size, CompanionStrings.formatByteSize(totalBytes)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            RetentionPolicyDropdownRow(state.policy, state.busy, onSelectPolicy)
            CleanupActionButtons(
                CleanupButtonsState(
                    thresholdDays = thresholdDays,
                    candidateCount = candidates.size,
                    candidateBytes = candidateBytes,
                    processedCount = processed.size,
                    totalBytes = totalBytes,
                    busy = state.busy,
                ),
                onDeleteOlder = onDeleteOlder,
                onRequestDeleteAll = onRequestDeleteAll,
            )
        }
    }
}

private data class CleanupButtonsState(
    val thresholdDays: Int?,
    val candidateCount: Int,
    val candidateBytes: Long,
    val processedCount: Int,
    val totalBytes: Long,
    val busy: Boolean,
)

@Composable
private fun CleanupActionButtons(
    state: CleanupButtonsState,
    onDeleteOlder: (days: Int) -> Unit,
    onRequestDeleteAll: () -> Unit,
) {
    val thresholdDays = state.thresholdDays
    if (thresholdDays != null) {
        Button(
            onClick = { onDeleteOlder(thresholdDays) },
            enabled = !state.busy && state.candidateCount > 0,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(
                "🗑 ${
                    CompanionCleanupStrings.cleanupOlderButton(
                        thresholdDays,
                        state.candidateCount,
                        CompanionStrings.formatByteSize(state.candidateBytes),
                    )
                }",
            )
        }
    }
    OutlinedButton(
        onClick = onRequestDeleteAll,
        enabled = !state.busy && state.processedCount > 0,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(
            CompanionCleanupStrings.cleanupAllButton(
                state.processedCount,
                CompanionStrings.formatByteSize(state.totalBytes),
            ),
        )
    }
}

@Composable
private fun RetentionPolicyDropdownRow(
    policy: CloudReceiptRetentionPolicy,
    busy: Boolean,
    onSelectPolicy: (CloudReceiptRetentionPolicy) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val dark = isSystemInDarkTheme()
    val accent = Color(if (dark) TEAL_ACCENT_DARK else TEAL_ACCENT_LIGHT)
    Box {
        Surface(
            onClick = { if (!busy) expanded = true },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(CompanionStrings.CLEANUP_AUTO_LABEL, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${CompanionStrings.policyShortLabel(policy.id)} ▾",
                    style = MaterialTheme.typography.labelLarge,
                    color = accent,
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (option in CloudReceiptRetentionPolicy.entries) {
                DropdownMenuItem(
                    text = { Text(CompanionStrings.policyLabel(option.id)) },
                    onClick = {
                        expanded = false
                        onSelectPolicy(option)
                    },
                )
            }
        }
    }
}
