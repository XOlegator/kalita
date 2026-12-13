// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kalita.agent.api.ReceiptProposal
import kalita.agent.api.ReceiptReviewModel
import kalita.core.Dataset
import kalita.core.DuplicatePlan
import kalita.core.DuplicateReport
import kalita.core.DuplicateSession
import kalita.core.DuplicateSource
import kalita.presentation.AndroidUiStrings
import kalita.presentation.AppStrings
import kalita.presentation.InboxUiStrings
import kalita.presentation.ReceiptDuplicateTexts
import kalita.presentation.Strings
import kalita.storage.api.SubmitResult
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private const val FRAME_THUMB_MAX_SIDE = 1600
private const val FRAME_DIALOG_MAX_HEIGHT_DP = 600

data class ReceiptReviewOptions(
    val frames: List<File>,
    val readOnly: Boolean,
    val checkOnSave: Boolean,
    val hasBankTx: Boolean = false,
)

data class ReceiptReviewCallbacks(
    val onDeleteFrames: () -> Result<Unit>,
    val onCheck: (ReceiptReviewModel) -> DuplicateReport,
    val onPreview: (ReceiptReviewModel) -> DuplicateReport = onCheck,
    val onSave: (ReceiptReviewModel, DuplicatePlan, List<Long>) -> SubmitResult,
    val onReject: (ReceiptReviewModel, String?, Boolean) -> Result<Unit>,
    val onLater: (ReceiptReviewModel) -> Result<Unit>,
)

private class ReviewDialogState {
    var saveError by mutableStateOf<String?>(null)
    var pickingDate by mutableStateOf(false)
    var rejecting by mutableStateOf(false)
    var duplicateSession by mutableStateOf<DuplicateSession?>(null)
    var cleanInfo by mutableStateOf(false)
    var truncatedInfo by mutableStateOf(false)
    var selectedFrame by mutableStateOf<Int?>(null)
    var framesRemoved by mutableStateOf(false)
    var confirmingFrameDeletion by mutableStateOf(false)
    var frameError by mutableStateOf<String?>(null)
}

private data class ReviewDialogContext(
    val dataset: Dataset,
    val model: ReceiptReviewModel,
    val options: ReceiptReviewOptions,
    val ui: ReviewDialogState,
)

private data class ReviewBodyInput(
    val dataset: Dataset,
    val proposal: ReceiptProposal,
    val model: ReceiptReviewModel,
    val options: ReceiptReviewOptions,
    val ui: ReviewDialogState,
    val duplicateReport: DuplicateReport,
)

/**
 * The receipt review window (dev_plan.md §12.19) on Android.
 */
@Composable
fun ReceiptReviewScreen(
    dataset: Dataset,
    proposal: ReceiptProposal,
    options: ReceiptReviewOptions,
    callbacks: ReceiptReviewCallbacks,
) {
    val model =
        remember(proposal.id) {
            ReceiptReviewModel(proposal, dataset).also {
                if (it.date == null && proposal.reviewDraft == null) it.date = LocalDate.now()
            }
        }
    var tick by remember(proposal.id) { mutableIntStateOf(0) }
    val touch: () -> Unit = { tick++ }
    check(tick >= 0)
    val ui = remember(proposal.id) { ReviewDialogState() }
    val problems = model.problems()
    val previewDuplicates = callbacks.onPreview(model)

    Column(modifier = Modifier.fillMaxSize()) {
        ReceiptReviewTopBar {
            callbacks.onLater(model).onFailure {
                ui.saveError =
                    InboxUiStrings.receiptDraftSaveError(it.message ?: it.toString())
            }
        }
        HorizontalDivider()
        ReceiptReviewBodyContent(
            review = buildReviewBodyModel(ReviewBodyInput(dataset, proposal, model, options, ui, previewDuplicates)),
            cb =
                ReceiptReviewBodyCallbacks(
                    onTouch = touch,
                    onPickDate = { ui.pickingDate = true },
                    onSelectFrame = { ui.selectedFrame = it },
                    onDeleteFrames = { ui.confirmingFrameDeletion = true },
                    onCheckDuplicates = {
                        runDuplicateReportAction(
                            model,
                            ui,
                            callbacks.onCheck,
                            showCleanDialog = true,
                        )
                    },
                ),
            modifier = Modifier.weight(1f),
        )
        HorizontalDivider()
        ReceiptReviewFooter(
            canSave = problems.isEmpty() && !options.readOnly,
            onReject = { ui.rejecting = true },
            onSave = {
                val allInserts = DuplicatePlan(inserts = model.drafts().indices.toSet())
                if (options.checkOnSave) {
                    runDuplicateReportAction(model, ui, callbacks.onCheck, showCleanDialog = false) {
                        submitReview(model, allInserts, ui, callbacks)
                    }
                } else {
                    submitReview(model, allInserts, ui, callbacks)
                }
            },
        )
    }
    ReceiptReviewDialogs(ReviewDialogContext(dataset, model, options, ui), touch, callbacks)
}

private fun buildReviewBodyModel(input: ReviewBodyInput): ReceiptReviewBodyModel {
    val choices = input.model.itemChoices()
    val choiceItems =
        choices.mapTo(HashSet()) { it.first }.let { ids -> input.dataset.budgetItems.filter { it.id in ids } }
    return ReceiptReviewBodyModel(
        dataset = input.dataset,
        proposal = input.proposal,
        model = input.model,
        frames = if (input.ui.framesRemoved) emptyList() else input.options.frames,
        frameError = input.ui.frameError,
        choices = choices,
        choiceItems = choiceItems,
        readOnly = input.options.readOnly,
        saveError = input.ui.saveError,
        problems = input.model.problems(),
        duplicateLines = ReceiptDuplicateTexts.lines(input.dataset, input.duplicateReport, input.model.rows.size),
        duplicateTruncated = input.duplicateReport.truncated,
    )
}

@Composable
private fun ReceiptReviewTopBar(onLater: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(Strings.RECEIPT_TITLE, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        TextButton(onClick = onLater) { Text(Strings.RECEIPT_LATER) }
    }
}

private fun runDuplicateReportAction(
    model: ReceiptReviewModel,
    ui: ReviewDialogState,
    onCheck: (ReceiptReviewModel) -> DuplicateReport,
    showCleanDialog: Boolean,
    onClean: () -> Unit = {},
) {
    val report = onCheck(model)
    if (report.clean) {
        ui.truncatedInfo = report.truncated
        if (showCleanDialog) ui.cleanInfo = true
        onClean()
    } else {
        ui.duplicateSession = DuplicateSession(model.duplicateCandidates(), report, DuplicateSource.RECEIPT)
    }
}

private fun submitReview(
    model: ReceiptReviewModel,
    plan: DuplicatePlan,
    ui: ReviewDialogState,
    callbacks: ReceiptReviewCallbacks,
    matchedRowIds: List<Long> = emptyList(),
) {
    model.duplicateWarning = null
    ui.saveError =
        when (val result = callbacks.onSave(model, plan, matchedRowIds)) {
            is SubmitResult.Applied -> null
            is SubmitResult.Failed -> result.reason
            is SubmitResult.Conflicts -> InboxUiStrings.receiptConflicts(result.conflicts.size)
        }
}

@Composable
private fun ReceiptReviewDialogs(
    ctx: ReviewDialogContext,
    touch: () -> Unit,
    callbacks: ReceiptReviewCallbacks,
) {
    val (dataset, model, options, ui) = ctx
    ReceiptFrameAndDateDialogs(options, ui, model, touch, callbacks.onDeleteFrames)
    ReceiptReviewDecisionDialogs(
        dataset = dataset,
        state =
            DecisionDialogsState(
                ui.duplicateSession,
                ui.cleanInfo,
                ui.truncatedInfo,
                ui.rejecting,
                options.hasBankTx,
            ),
        actions =
            DecisionDialogsActions(
                onDuplicateResult = { session, result ->
                    ui.duplicateSession = null
                    handleReviewDuplicateResult(model, session, result, ui, callbacks)
                },
                onDismissClean = { ui.cleanInfo = false },
                onDismissReject = { ui.rejecting = false },
                onConfirmReject = { reason, ignoreBankTx ->
                    ui.rejecting = false
                    callbacks.onReject(model, reason, ignoreBankTx).onFailure {
                        ui.saveError = InboxUiStrings.receiptRejectError(it.message ?: it.toString())
                    }
                },
            ),
    )
}

@Composable
private fun ReceiptFrameAndDateDialogs(
    options: ReceiptReviewOptions,
    ui: ReviewDialogState,
    model: ReceiptReviewModel,
    touch: () -> Unit,
    onDeleteFrames: () -> Result<Unit>,
) {
    val dispatchers = remember { AppDispatchers() }
    if (ui.confirmingFrameDeletion) {
        ConfirmDeleteFramesDialog({ ui.confirmingFrameDeletion = false }) {
            ui.confirmingFrameDeletion = false
            onDeleteFrames().fold(
                onSuccess = {
                    ui.framesRemoved = true
                    ui.frameError = null
                },
                onFailure = { ui.frameError = it.message ?: InboxUiStrings.RECEIPT_DELETE_FRAMES_ERROR },
            )
        }
    }
    ui.selectedFrame?.let { index ->
        FramePreviewDialog(options.frames, index, dispatchers) { ui.selectedFrame = it }
    }
    if (ui.pickingDate) {
        ReceiptDatePickerDialog(model.date, { ui.pickingDate = false }) { picked ->
            model.date = picked
            touch()
            ui.pickingDate = false
        }
    }
}

private fun handleReviewDuplicateResult(
    model: ReceiptReviewModel,
    session: DuplicateSession,
    result: DuplicateSessionResult,
    ui: ReviewDialogState,
    callbacks: ReceiptReviewCallbacks,
) {
    when (result) {
        DuplicateSessionResult.APPLIED -> {
            val matched =
                model
                    .drafts()
                    .indices
                    .mapNotNull { i -> session.outcome(i) as? DuplicateSession.Outcome.Merge }
                    .flatMap { it.rows }
                    .distinct()
            submitReview(model, session.plan(), ui, callbacks, matched)
        }
        DuplicateSessionResult.LATER ->
            callbacks.onLater(model).onFailure {
                ui.saveError = InboxUiStrings.receiptDraftSaveError(it.message ?: it.toString())
            }
        DuplicateSessionResult.CANCELLED -> Unit
    }
}

@Composable
private fun ConfirmDeleteFramesDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AndroidUiStrings.DELETE_PHOTOS_TITLE) },
        text = { Text(AndroidUiStrings.DELETE_PHOTOS_TEXT) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(Strings.DELETE) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    )
}

@Composable
private fun FramePreviewDialog(
    frames: List<File>,
    index: Int,
    dispatchers: AppDispatchers,
    onIndexChange: (Int?) -> Unit,
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, frames[index]) {
        value =
            withContext(dispatchers.io) {
                runCatching {
                    ReceiptImagePrep
                        .thumbnail(
                            context,
                            Uri.fromFile(frames[index]),
                            FRAME_THUMB_MAX_SIDE,
                        )?.asImageBitmap()
                }.getOrNull()
            }
    }
    AlertDialog(
        onDismissRequest = { onIndexChange(null) },
        title = { Text(AndroidUiStrings.frameTitle(index + 1, frames.size)) },
        text = {
            bitmap?.let {
                Image(
                    it,
                    contentDescription = AndroidUiStrings.frameDesc(index + 1),
                    modifier = Modifier.fillMaxWidth().heightIn(max = FRAME_DIALOG_MAX_HEIGHT_DP.dp),
                )
            } ?: Text(AndroidUiStrings.PHOTO_UNAVAILABLE)
        },
        confirmButton = { TextButton(onClick = { onIndexChange(null) }) { Text(Strings.CLOSE) } },
        dismissButton = {
            Row {
                TextButton(onClick = { onIndexChange(index - 1) }, enabled = index > 0) { Text(AppStrings.BACK) }
                TextButton(onClick = { onIndexChange(index + 1) }, enabled = index + 1 < frames.size) {
                    Text(AppStrings.NEXT)
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReceiptDatePickerDialog(
    initialDate: LocalDate?,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
) {
    val initial = (initialDate ?: LocalDate.now()).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = initial)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                pickerState.selectedDateMillis?.let {
                    onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                }
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Strings.CANCEL) } },
    ) { DatePicker(state = pickerState) }
}
