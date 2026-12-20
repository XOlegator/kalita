// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val CLOUD_UPLOAD_JOB_ID = 4107

/**
 * Background uploader triggered by Android [JobScheduler] once network connectivity is available,
 * draining any offline receipt photo batches stored in [CloudReceiptUploadQueue].
 */
class CloudReceiptUploadJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + AppDispatchers().io)

    override fun onStartJob(params: JobParameters): Boolean {
        serviceScope.launch {
            val stillPending =
                runCatching {
                    val controller = AndroidAppController(filesDir, AndroidSecretStore(applicationContext))
                    controller.rememberedNextcloudLocation()?.let { location ->
                        flushCloudReceiptQueueForLocation(location)
                        controller.pendingUploadQueueCount() > 0
                    } ?: false
                }.getOrDefault(false)
            jobFinished(params, stillPending)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val info =
                JobInfo
                    .Builder(
                        CLOUD_UPLOAD_JOB_ID,
                        ComponentName(context, CloudReceiptUploadJobService::class.java),
                    ).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(false)
                    .build()
            scheduler.schedule(info)
        }
    }
}
