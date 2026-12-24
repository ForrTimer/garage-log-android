package com.garagelog.app.data.ai

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.garagelog.app.MainActivity
import com.garagelog.app.R
import com.garagelog.app.notifications.AI_NOTIFICATION_CHANNEL_ID
import com.garagelog.app.notifications.canPostNotifications
import kotlinx.coroutines.CancellationException

/**
 * Runs one assistant request as background work so it survives leaving the screen, switching apps,
 * or closing the app entirely — the answer lands in the database either way.
 *
 * That durability is the whole point: a request costs real money, and the previous
 * viewModelScope-based version could be torn down with the UI after the call had already been
 * billed but before the answer was saved.
 *
 * Deliberately never retries. [ListenableWorker.Result.retry] would re-run a request that may
 * already have been charged for, so a failure is reported to the user and left for them to
 * re-trigger by hand.
 */
class AiWorker(
    appContext: Context,
    params: WorkerParameters,
    private val repository: AiRepository,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val kind = inputData.getString(KEY_KIND) ?: return Result.failure()
        val targetId = inputData.getString(KEY_TARGET_ID) ?: return Result.failure()

        val issueId = inputData.getString(KEY_ISSUE_ID)
        // Success or failure, the notification leads to the screen the request was made from.
        val open = when (kind) {
            KIND_DIAGNOSIS -> MainActivity.diagnosisIntent(applicationContext, targetId)
            KIND_CHAT -> MainActivity.chatIntent(applicationContext, targetId, issueId)
            else -> return Result.failure()
        }
        // One notification per diagnosis or chat, so two answers don't replace each other.
        val key = "$kind/$targetId/${issueId.orEmpty()}"

        return try {
            when (kind) {
                KIND_DIAGNOSIS -> {
                    repository.runDiagnosis(targetId)
                    notify(key, open, "Diagnosis ready", inputData.getString(KEY_LABEL).orEmpty())
                }
                KIND_CHAT -> {
                    val question = inputData.getString(KEY_QUESTION) ?: return Result.failure()
                    repository.runChat(targetId, issueId, question)
                    notify(key, open, "$ASSISTANT_NAME replied", inputData.getString(KEY_LABEL).orEmpty())
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            // WorkManager stopping this worker is not something to report — rethrow so it's
            // recorded as stopped rather than dressed up as a failed request the owner caused.
            throw e
        } catch (e: Throwable) {
            // The failure is already recorded against the run key for the UI; the notification is
            // for the case where the owner has left the app and would otherwise never find out.
            val reason = (e as? ClaudeException)?.userMessage ?: e.message.orEmpty()
            val label = inputData.getString(KEY_LABEL).orEmpty()
            notify(key, open, "Couldn't finish that request", if (label.isEmpty()) reason else "$label: $reason")
            Result.failure()
        }
    }

    /**
     * Makes this a foreground service while it runs, which is what actually lets it survive the
     * app being closed. Android freezes a backgrounded process, and a frozen process can't hold an
     * HTTP stream open — without this, leaving the app killed the request mid-flight.
     */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, AI_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_wrench)
            .setContentTitle("$ASSISTANT_NAME is working")
            .setContentText(inputData.getString(KEY_LABEL).orEmpty())
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(RUNNING_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(RUNNING_NOTIFICATION_ID, notification)
        }
    }

    // canPostNotifications() runs first; lint can't see the check through the helper.
    @SuppressLint("MissingPermission")
    private fun notify(key: String, open: Intent, title: String, body: String) {
        val context = applicationContext
        if (!canPostNotifications(context) || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        // The request code tells the PendingIntents apart; extras alone don't, so without it every
        // notification would lead to the latest answer.
        val openApp = PendingIntent.getActivity(
            context,
            key.hashCode(),
            open,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, AI_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_wrench)
            .setContentTitle(title)
            .setContentText(body)
            // Error messages say what to do and run past one line; let the notification expand.
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(key, ANSWER_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val KEY_KIND = "kind"
        private const val KEY_TARGET_ID = "targetId"
        private const val KEY_ISSUE_ID = "issueId"
        private const val KEY_QUESTION = "question"
        private const val KEY_LABEL = "label"
        private const val KIND_DIAGNOSIS = "diagnosis"
        private const val KIND_CHAT = "chat"
        private const val RUNNING_NOTIFICATION_ID = 8801
        private const val ANSWER_NOTIFICATION_ID = 8802

        fun enqueueDiagnosis(context: Context, issueId: String, label: String) {
            enqueue(
                context,
                uniqueName = "ai-diagnosis-$issueId",
                data = workDataOf(
                    KEY_KIND to KIND_DIAGNOSIS,
                    KEY_TARGET_ID to issueId,
                    KEY_LABEL to label,
                ),
            )
        }

        fun enqueueChat(context: Context, vehicleId: String, issueId: String?, question: String, label: String) {
            enqueue(
                context,
                uniqueName = "ai-chat-${issueId ?: vehicleId}",
                data = workDataOf(
                    KEY_KIND to KIND_CHAT,
                    KEY_TARGET_ID to vehicleId,
                    KEY_ISSUE_ID to issueId,
                    KEY_QUESTION to question,
                    KEY_LABEL to label,
                ),
            )
        }

        private fun enqueue(context: Context, uniqueName: String, data: androidx.work.Data) {
            val request = OneTimeWorkRequestBuilder<AiWorker>()
                .setInputData(data)
                // Expedited so it starts now rather than waiting on WorkManager's own scheduling —
                // someone is looking at a spinner. Falls back to a normal job if the app is out of
                // expedited quota rather than throwing.
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            // KEEP, not REPLACE: if a request for this target is already in flight, a second tap
            // shouldn't cancel it and pay for a fresh one.
            WorkManager.getInstance(context).enqueueUniqueWork(uniqueName, ExistingWorkPolicy.KEEP, request)
        }
    }
}

class AiWorkerFactory(private val repository: AiRepository) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? = when (workerClassName) {
        AiWorker::class.java.name -> AiWorker(appContext, workerParameters, repository)
        else -> null
    }
}
