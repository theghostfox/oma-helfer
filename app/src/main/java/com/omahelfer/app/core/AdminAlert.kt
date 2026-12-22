package com.omahelfer.app.core

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.omahelfer.app.scans.ScanDeliveryService
import java.util.concurrent.TimeUnit

/**
 * Schickt Angehörigen eine kurze Nachricht, wenn etwas dauerhaft nicht klappt. Genutzt wird der
 * vorhandene Telegram-Bot, sonst die E-Mail-Einrichtung. Wartet bei Bedarf auf eine Internetverbindung.
 */
object AdminAlert {

    private const val MAX_DETAIL_LENGTH = 1500

    fun isPossible(settings: AppSettings): Boolean = hasTelegram(settings) || hasEmail(settings)

    fun hasTelegram(settings: AppSettings): Boolean =
        settings.telegramEnabled && settings.telegramBotToken.isNotBlank() && settings.telegramChatId.isNotBlank()

    fun hasEmail(settings: AppSettings): Boolean =
        settings.smtpEnabled && settings.smtpHost.isNotBlank() && settings.smtpUsername.isNotBlank() &&
            settings.smtpPassword.isNotBlank() && settings.smtpRecipient.isNotBlank()

    /**
     * @param throttleKey Gleiche Meldungen mit diesem Schlüssel werden höchstens alle [throttleHours] Stunden gesendet.
     */
    fun send(
        context: Context,
        settings: AppSettings,
        subject: String,
        details: String,
        throttleKey: String? = null,
        throttleHours: Long = 12
    ) {
        if (!settings.adminAlertEnabled || !isPossible(settings)) return
        if (throttleKey != null) {
            val now = System.currentTimeMillis()
            val elapsed = now - settings.getLastAlertMillis(throttleKey)
            if (elapsed in 0 until TimeUnit.HOURS.toMillis(throttleHours)) return
            settings.setLastAlertMillis(throttleKey, now)
        }

        val request = OneTimeWorkRequestBuilder<AdminAlertWorker>()
            .setInputData(
                workDataOf(
                    AdminAlertWorker.KEY_SUBJECT to subject,
                    AdminAlertWorker.KEY_DETAILS to details.take(MAX_DETAIL_LENGTH)
                )
            )
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueue(request)
    }

    /** Sendet sofort und wirft eine Ausnahme, wenn kein Weg funktioniert hat. */
    fun deliver(settings: AppSettings, subject: String, details: String): String {
        val service = ScanDeliveryService()
        var telegramError: Exception? = null
        if (hasTelegram(settings)) {
            try {
                service.sendPlainTelegram(settings, "Oma-Helfer: $subject\n\n$details")
                return "Telegram"
            } catch (e: Exception) {
                telegramError = e
            }
        }
        if (hasEmail(settings)) {
            service.sendPlainEmail(settings, "Oma-Helfer: $subject", details)
            return "E-Mail"
        }
        throw telegramError ?: IllegalStateException("Weder Telegram noch E-Mail ist eingerichtet und eingeschaltet.")
    }
}

class AdminAlertWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_SUBJECT = "subject"
        const val KEY_DETAILS = "details"
        private const val MAX_RETRIES = 6
    }

    override suspend fun doWork(): Result {
        val subject = inputData.getString(KEY_SUBJECT) ?: return Result.failure()
        val details = inputData.getString(KEY_DETAILS).orEmpty()
        return try {
            val channel = AdminAlert.deliver(AppSettings(applicationContext), subject, details)
            AppLogger.info("Meldung", "Angehörige per $channel informiert: $subject")
            Result.success()
        } catch (e: Exception) {
            AppLogger.warn("Meldung", "Meldung an Angehörige fehlgeschlagen: ${e.message}")
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
        }
    }
}
