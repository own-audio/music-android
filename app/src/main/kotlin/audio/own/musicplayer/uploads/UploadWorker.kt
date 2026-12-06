package audio.own.musicplayer.uploads

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import audio.own.musicplayer.R
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * The upload queue as a foreground job with a progress notification. WorkManager keeps the job
 * across a kill and a reboot and runs it again; [MusicUploads.run] goes on from what it wrote down.
 */
class UploadWorker(
    context: Context,
    params: WorkerParameters,
    private val uploads: MusicUploads,
) : CoroutineWorker(context, params) {

    @OptIn(FlowPreview::class)
    override suspend fun doWork(): Result = coroutineScope {
        if (uploads.state.value.jobs.none { !it.isFinished }) return@coroutineScope Result.success()
        foreground(uploads.state.value)
        val progress = launch {
            uploads.state.map { Counts.of(it) }.distinctUntilChanged().sample(1_000).collect { foreground(uploads.state.value) }
        }
        val outcome = uploads.run(runAttemptCount)
        progress.cancel()
        when (outcome) {
            MusicUploads.Outcome.DONE -> Result.success()
            MusicUploads.Outcome.RETRY -> Result.retry()
            MusicUploads.Outcome.FAILED -> Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(applicationContext, uploads.state.value)

    /** Android 12+ may refuse a foreground start from the background; the upload still runs then. */
    private suspend fun foreground(snapshot: UploadsSnapshot) {
        try {
            setForeground(foregroundInfo(applicationContext, snapshot))
        } catch (_: IllegalStateException) {
        }
    }

    /** What the notification shows: songs to go, of how many. */
    private data class Counts(val pending: Int, val total: Int) {
        companion object {
            fun of(s: UploadsSnapshot) = Counts(s.jobs.count { !it.isFinished }, s.jobs.size)
        }
    }

    companion object {
        const val WORK_NAME = "music-uploads"
        const val TAG = "upload"
        const val CHANNEL = "uploads"
        private const val NOTIFICATION_ID = 0x0FA0

        fun foregroundInfo(context: Context, snapshot: UploadsSnapshot): ForegroundInfo {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager?.getNotificationChannel(CHANNEL) == null) {
                manager?.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.uploads_channel), NotificationManager.IMPORTANCE_LOW))
            }
            // Finished songs stay in the list until it is cleared, so they count towards the bar.
            val pending = snapshot.jobs.count { !it.isFinished }
            val total = snapshot.jobs.size
            val finished = total - pending
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_upload)
                .setContentTitle(context.getString(R.string.songs_left_to_upload, pending))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setProgress(total.coerceAtLeast(1), finished, total == 0)
                .build()
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                ForegroundInfo(NOTIFICATION_ID, notification)
            }
        }

        fun factory(uploads: () -> MusicUploads) = object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
                if (workerClassName == UploadWorker::class.java.name) UploadWorker(appContext, workerParameters, uploads()) else null
        }
    }
}

/**
 * One queue for every server, on any network: the listener chose to upload. A job added while the
 * queue runs is picked up by that run; one added as it ends gets the next, appended after it.
 */
class WorkManagerUploadScheduler(private val workManager: () -> WorkManager) : UploadScheduler {
    override fun enqueue() {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(UploadWorker.TAG)
            .build()
        workManager().enqueueUniqueWork(UploadWorker.WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}
