package com.omahelfer.app.scans

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.omahelfer.app.core.AdminAlert
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

class ScanProcessingWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val KEY_PHOTO_PATH = "photo_path"
        const val KEY_RECORD_ID = "record_id"
        const val KEY_SCAN_MODE = "scan_mode"
        /** 25 s, 50 s, 100 s, ... zusammen rund 1¾ Stunden, damit auch ein längerer Ausfall überbrückt wird. */
        private const val MAX_RETRIES = 8

        fun enqueue(context: Context, photoFile: File, mode: ScanMode): String {
            val record = ScanRecord(
                id = UUID.randomUUID().toString(),
                mode = mode,
                createdAtMillis = System.currentTimeMillis(),
                title = "Wird verarbeitet...",
                status = ScanJobStatus.PENDING,
                pdfPath = "",
                photoPath = photoFile.absolutePath,
                deliveryInfo = "",
                errorDetails = ""
            )
            ScanHistoryStore(context).upsert(record)
            enqueueWork(context, record)
            AppLogger.info("ScanWorker", "Neuer Auftrag eingereiht (${mode.badgeLabel}, ID=${record.id.take(8)})")
            return record.id
        }

        /** Kann der Auftrag mit dem vorhandenen PDF oder Foto fortgesetzt werden? */
        fun canRetry(record: ScanRecord): Boolean {
            if (record.status != ScanJobStatus.FAILED && record.status != ScanJobStatus.PARTIAL) return false
            return listOf(record.pdfPath, record.photoPath).any { it.isNotBlank() && File(it).exists() }
        }

        /** Setzt einen fehlgeschlagenen Auftrag fort. Bereits erfolgreiche Versandwege werden nicht wiederholt. */
        fun retry(context: Context, recordId: String): Boolean {
            val history = ScanHistoryStore(context)
            val record = history.getById(recordId)?.takeIf(::canRetry) ?: return false
            history.updateById(recordId) { it.copy(status = ScanJobStatus.PENDING, errorDetails = "") }
            enqueueWork(context, record)
            AppLogger.info("ScanWorker", "Auftrag erneut gestartet (ID=${recordId.take(8)})")
            return true
        }

        private fun enqueueWork(context: Context, record: ScanRecord) {
            val request = OneTimeWorkRequestBuilder<ScanProcessingWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PHOTO_PATH to record.photoPath,
                        KEY_RECORD_ID to record.id,
                        KEY_SCAN_MODE to record.mode.id
                    )
                )
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 25, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("scan_${record.id}", ExistingWorkPolicy.KEEP, request)
        }

        /** Erkannter Inhalt neben dem PDF, damit auch spätere Mails den vollständigen Text enthalten. */
        private fun sidecarFor(pdfFile: File) = File(pdfFile.parentFile, "${pdfFile.nameWithoutExtension}.json")

        fun loadParsedDocument(pdfFile: File, mode: ScanMode): ParsedScanDocument? = runCatching {
            val json = sidecarFor(pdfFile).takeIf { it.exists() }?.readText() ?: return null
            when (mode) {
                ScanMode.RECIPE -> ScanAiClient().parseRecipeJson(json)
                ScanMode.HANDWRITING -> ScanAiClient().parseHandwritingJson(json)
            }
        }.getOrNull()
    }

    private val settings = AppSettings(applicationContext)
    private val history = ScanHistoryStore(applicationContext)

    override suspend fun doWork(): Result {
        val recordId = inputData.getString(KEY_RECORD_ID) ?: return Result.failure()
        val mode = ScanMode.fromId(inputData.getString(KEY_SCAN_MODE))
        val photoFile = inputData.getString(KEY_PHOTO_PATH)?.takeIf { it.isNotBlank() }?.let { File(it) }

        val record = history.getById(recordId)
        val existingPdf = record?.pdfPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }

        if (existingPdf == null && photoFile?.exists() != true) {
            val msg = "Fotodatei nicht mehr vorhanden: ${photoFile?.name}"
            AppLogger.error("ScanWorker", msg)
            history.updateById(recordId) {
                it.copy(status = ScanJobStatus.FAILED, title = "Fehler", errorDetails = msg)
            }
            return failForGood(mode, mode.omaGenericError, msg)
        }

        history.updateById(recordId) { it.copy(status = ScanJobStatus.PROCESSING) }

        return try {
            val doc: ParsedScanDocument?
            val docTitle: String
            val pdfFile: File

            if (existingPdf != null) {
                // Bei einem Retry wurde das PDF bereits erstellt -> kein doppelter KI-Aufruf!
                AppLogger.info("ScanWorker", "Retry (Versuch ${runAttemptCount + 1}): Nutze bestehendes PDF '${existingPdf.name}'...")
                doc = loadParsedDocument(existingPdf, mode)
                docTitle = record.title.ifBlank { mode.filePrefix }
                pdfFile = existingPdf
            } else {
                AppLogger.info("ScanWorker", "Verarbeite ${mode.badgeLabel}-Foto (Versuch ${runAttemptCount + 1})...")
                val jpegBytes = ImagePreprocessor.prepareJpegBytes(photoFile!!)
                val extracted = ScanAiClient().extractDocument(jpegBytes, mode, settings)
                doc = extracted
                docTitle = extracted.title
                AppLogger.info("ScanWorker", "${mode.badgeLabel} erkannt: '$docTitle'")

                pdfFile = DocumentPdfGenerator(applicationContext).generatePdf(extracted)
                AppLogger.info("ScanWorker", "PDF erzeugt: ${pdfFile.name} (${pdfFile.length() / 1024} KB)")
                runCatching { sidecarFor(pdfFile).writeText(extracted.rawJson) }

                // PDF-Pfad sofort sichern, damit es bei Versandfehlern im Archiv bleibt und Retries es wiederverwenden
                history.updateById(recordId) { it.copy(title = docTitle, pdfPath = pdfFile.absolutePath) }
            }

            val result = ScanDeliveryService().deliverDocument(
                context = applicationContext,
                doc = doc,
                mode = mode,
                title = docTitle,
                pdfFile = pdfFile,
                originalPhoto = photoFile?.takeIf { it.exists() },
                settings = settings,
                alreadyDelivered = record?.deliveredChannels.orEmpty(),
                // Sofort merken: Bricht Android den Auftrag ab, wird trotzdem nichts doppelt verschickt
                onDelivered = { channel ->
                    history.updateById(recordId) { it.copy(deliveredChannels = it.deliveredChannels + channel) }
                }
            )
            finishDelivery(recordId, mode, docTitle, result, photoFile)

        } catch (cancelled: CancellationException) {
            throw cancelled

        } catch (permanent: PermanentAiException) {
            AppLogger.error("ScanWorker", "Dauerhafter Fehler (${mode.badgeLabel}): ${permanent.message}", permanent)
            val details = permanent.message ?: "Unbekannter KI-Fehler"
            history.updateById(recordId) {
                it.copy(title = "Nicht erkannt", status = ScanJobStatus.FAILED, errorDetails = details)
            }
            if (permanent.isUnreadablePhoto) {
                settings.pendingOmaError = permanent.omaMessage
                Result.failure()
            } else {
                failForGood(mode, permanent.omaMessage, details)
            }

        } catch (e: Exception) {
            AppLogger.error("ScanWorker", "Fehler bei Versuch ${runAttemptCount + 1} (${mode.badgeLabel}): ${e.message}", e)
            val details = "${e.javaClass.simpleName}: ${e.message}"
            if (runAttemptCount < MAX_RETRIES) {
                retryLater(recordId, details)
            } else {
                history.updateById(recordId) {
                    it.copy(
                        title = if (it.pdfPath.isNotBlank()) it.title else "Fehlgeschlagen",
                        status = ScanJobStatus.FAILED,
                        errorDetails = details
                    )
                }
                failForGood(mode, mode.omaGenericError, details)
            }
        }
    }

    private fun finishDelivery(
        recordId: String,
        mode: ScanMode,
        title: String,
        result: DeliveryResult,
        photoFile: File?
    ): Result {
        val details = result.errors.joinToString(" | ")
        history.updateById(recordId) { it.copy(deliveryInfo = result.summary) }

        if (result.errors.isEmpty()) {
            history.updateById(recordId) {
                it.copy(status = ScanJobStatus.DONE, photoPath = "", errorDetails = "")
            }
            // Rohfoto erst aufräumen, wenn alles angekommen ist (PDF bleibt im Archiv erhalten)
            photoFile?.delete()
            AppLogger.info("ScanWorker", "Auftrag abgeschlossen: '$title' (${result.summary})")
            return Result.success()
        }

        if (runAttemptCount < MAX_RETRIES) return retryLater(recordId, details)

        val nothingDelivered = result.delivered.isEmpty()
        history.updateById(recordId) {
            it.copy(
                status = if (nothingDelivered) ScanJobStatus.FAILED else ScanJobStatus.PARTIAL,
                errorDetails = details
            )
        }
        if (nothingDelivered) return failForGood(mode, mode.omaDeliveryError, details)

        // Ein Teil ist angekommen: Oma muss nichts tun, nur die Angehörigen erfahren davon
        AppLogger.error("ScanWorker", "Nur teilweise verschickt: '$title' ($details)")
        alertAdmin("${mode.cameraLabel} nur teilweise verschickt", "${result.summary}\nNicht geklappt: $details")
        return Result.failure()
    }

    private fun retryLater(recordId: String, details: String): Result {
        history.updateById(recordId) {
            it.copy(status = ScanJobStatus.PENDING, errorDetails = "Neuer Versuch folgt automatisch. $details")
        }
        return Result.retry()
    }

    private fun failForGood(mode: ScanMode, omaMessage: String, details: String): Result {
        settings.pendingOmaError = omaMessage
        alertAdmin("${mode.cameraLabel} nicht angekommen", details)
        return Result.failure()
    }

    private fun alertAdmin(subject: String, details: String) {
        AdminAlert.send(
            context = applicationContext,
            settings = settings,
            subject = subject,
            details = "${details.take(1000)}\n\nIn der App unter Einstellungen > Scans gibt es dafür „Nochmal versuchen“."
        )
    }
}
