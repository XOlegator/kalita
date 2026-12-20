// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import kalita.storage.api.DbLocation
import kalita.sync.CloudReceiptInbox
import kalita.sync.CloudReceiptMetaInput
import kalita.sync.CloudReceiptUploadFrame
import kalita.sync.NextcloudClient
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime

internal fun AndroidAppController.rememberedCloudCaptureMode(): CloudCaptureMode? =
    CloudCapturePreferenceStore(filesDir).rememberedMode()

internal fun AndroidAppController.setRememberedCloudCaptureMode(mode: CloudCaptureMode?) =
    CloudCapturePreferenceStore(filesDir).setRememberedMode(mode)

internal fun AndroidAppController.pendingUploadQueueCount(): Int =
    (activeNextcloudLocation ?: rememberedNextcloudLocation())
        ?.let { CloudReceiptUploadQueue(File(it.dataDirectory, "cloud-receipt-queue")).list().size }
        ?: 0

internal suspend fun AndroidAppController.saveOrQueueCloudReceipt(
    frames: List<CloudReceiptUploadFrame>,
    accountHint: String?,
    accountIdHint: Long?,
    note: String?,
): CloudSaveOutcome =
    withContext(ioDispatcher) {
        val loc = activeNextcloudLocation ?: error("Nextcloud database is not open")
        val queue = CloudReceiptUploadQueue(File(loc.dataDirectory, "cloud-receipt-queue"))
        val capturedAt = LocalDateTime.now().withNano(0)
        val queued =
            queue.enqueue(
                NewCloudReceiptUpload(
                    capturedAt = capturedAt.toString(),
                    device = "android",
                    accountHint = accountHint,
                    accountIdHint = accountIdHint,
                    note = note?.trim()?.ifEmpty { null },
                    frames = frames.map { it.bytes to it.extension },
                ),
            )
        tryUploadQueuedItem(loc, queue, queued)
    }

internal suspend fun AndroidAppController.flushCloudReceiptQueue(): Int =
    withContext(ioDispatcher) {
        val loc = activeNextcloudLocation ?: rememberedNextcloudLocation() ?: return@withContext 0
        flushCloudReceiptQueueForLocation(loc)
    }

internal fun flushCloudReceiptQueueForLocation(loc: DbLocation.Nextcloud): Int {
    val queue = CloudReceiptUploadQueue(File(loc.dataDirectory, "cloud-receipt-queue"))
    var uploaded = 0
    for (item in queue.list()) {
        if (tryUploadQueuedItem(loc, queue, item) is CloudSaveOutcome.Uploaded) {
            uploaded++
        }
    }
    return uploaded
}

private fun tryUploadQueuedItem(
    loc: DbLocation.Nextcloud,
    queue: CloudReceiptUploadQueue,
    item: QueuedCloudReceipt,
): CloudSaveOutcome {
    val inbox = cloudInboxFor(loc)
    val frames =
        item.frameFiles.map { file ->
            CloudReceiptUploadFrame(file.readBytes(), file.extension.ifBlank { "jpg" })
        }
    val captured = runCatching { LocalDateTime.parse(item.capturedAt) }.getOrElse { LocalDateTime.now() }
    val meta =
        CloudReceiptMetaInput(
            device = item.device,
            capturedAt = captured,
            accountHint = item.accountHint,
            accountIdHint = item.accountIdHint,
            note = item.note,
        )
    return try {
        val group = inbox.uploadReceiptGroup(frames, meta)
        queue.remove(item.id)
        CloudSaveOutcome.Uploaded(group)
    } catch (e: IOException) {
        val msg = e.message ?: e.javaClass.simpleName
        queue.updateError(item.id, msg)
        CloudSaveOutcome.Queued(item.copy(lastError = msg), msg)
    }
}

internal fun cloudInboxFor(loc: DbLocation.Nextcloud): CloudReceiptInbox =
    CloudReceiptInbox(
        client = NextcloudClient(loc.server, loc.loginName, loc.appPassword),
        dbRemotePath = loc.remotePath,
        cacheRoot = File(loc.dataDirectory, "cloud-receipts"),
    )
