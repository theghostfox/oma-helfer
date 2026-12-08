package com.omahelfer.app.scans

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

class ScanProcessingWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val KEY_PHOTO_PATH = "photo_path"
        const val KEY_RECORD_ID = "record_id"
        const val KEY_SCAN_MODE = "scan_mode"
        private const val MAX_RETRIES = 4

        fun enqueue(context: Context, photoFile: File, mode: ScanMode): String {
            val recordId = UUID.randomUUID().toString()
            val history = ScanHistoryStore(context)
            history.upsert(
                ScanRecord(
                    id = recordId,
                    mode = mode,
                    createdAtMillis = System.currentTimeMillis(),
                    title = "Wird verarbeitet...",
                    status = ScanJobStatus.PENDING,
                    pdfPath = "",
                    photoPath = photoFile.absolutePath,
                    deliveryInfo = "",
                    errorDetails = ""
                )
            )

            val input = Data.Builder()
                .putString(KEY_PHOTO_PATH, photoFile.absolutePath)
                .putString(KEY_RECORD_ID, recordId)
                .putString(KEY_SCAN_MODE, mode.id)
                .build()

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<ScanProcessingWorker>()
                .setInputData(input)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 25, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context).enqueue(request)
            AppLogger.info("ScanWorker", "Neuer Auftrag eingereiht (${mode.badgeLabel}, ID=${recordId.take(8)})")
            return recordId
        }
    }

    override suspend fun doWork(): Result {
        val photoPath = inputData.getString(KEY_PHOTO_PATH) ?: return Result.failure()
        val recordId = inputData.getString(KEY_RECORD_ID) ?: UUID.randomUUID().toString()
        val mode = ScanMode.fromId(inputData.getString(KEY_SCAN_MODE))
        val photoFile = File(photoPath)
        val settings = AppSettings(applicationContext)
        val history = ScanHistoryStore(applicationContext)

        val existingRecord = history.getAll().firstOrNull { it.id == recordId }
        val existingPdf = existingRecord?.pdfPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }

        if (existingPdf == null && !photoFile.exists()) {
            val msg = "Fotodatei nicht mehr vorhanden: $photoPath"
            AppLogger.error("ScanWorker", msg)
            history.updateById(recordId) {
                it.copy(status = ScanJobStatus.FAILED, title = "Fehler", errorDetails = msg)
            }
            settings.pendingOmaError = mode.omaGenericError
            return Result.failure()
        }

        history.updateById(recordId) { it.copy(status = ScanJobStatus.PROCESSING) }

        return try {
            var parsedDoc: ParsedScanDocument? = null
            val docTitle: String
            val pdfFile: File

            if (existingPdf != null && existingRecord != null) {
                // Bei einem Retry wurde das PDF bereits erstellt -> kein doppelter KI-Aufruf!
                AppLogger.info("ScanWorker", "Retry (Versuch ${runAttemptCount + 1}): Nutze bestehendes PDF '${existingPdf.name}'...")
                docTitle = existingRecord.title.ifBlank { mode.filePrefix }
                pdfFile = existingPdf
            } else {
                AppLogger.info("ScanWorker", "Verarbeite ${mode.badgeLabel}-Foto (Versuch ${runAttemptCount + 1})...")
                val jpegBytes = ImagePreprocessor.prepareJpegBytes(photoFile)

                val aiClient = ScanAiClient()
                val extracted = aiClient.extractDocument(jpegBytes, mode, settings)
                parsedDoc = extracted
                docTitle = extracted.title
                AppLogger.info("ScanWorker", "${mode.badgeLabel} erkannt: '$docTitle'")

                val pdfGenerator = DocumentPdfGenerator(applicationContext)
                pdfFile = pdfGenerator.generatePdf(extracted)
                AppLogger.info("ScanWorker", "PDF erzeugt: ${pdfFile.name} (${pdfFile.length() / 1024} KB)")

                // PDF-Pfad sofort sichern, damit es bei Versandfehlern im Archiv bleibt und Retries es wiederverwenden
                history.updateById(recordId) {
                    it.copy(
                        title = docTitle,
                        pdfPath = pdfFile.absolutePath
                    )
                }
            }

            val deliveryService = ScanDeliveryService()
            val deliveryInfo = deliveryService.deliverDocument(
                context = applicationContext,
                doc = parsedDoc,
                mode = mode,
                title = docTitle,
                pdfFile = pdfFile,
                originalPhoto = photoFile.takeIf { it.exists() },
                settings = settings
            )

            // Rohfoto nach erfolgreichem Durchlauf aufräumen (PDF bleibt im Archiv erhalten)
            if (photoFile.exists()) {
                photoFile.delete()
            }

            history.updateById(recordId) {
                it.copy(
                    title = docTitle,
                    status = ScanJobStatus.DONE,
                    pdfPath = pdfFile.absolutePath,
                    photoPath = "",
                    deliveryInfo = deliveryInfo,
                    errorDetails = ""
                )
            }

            AppLogger.info("ScanWorker", "Auftrag abgeschlossen: '$docTitle' ($deliveryInfo)")
            Result.success()

        } catch (permanent: PermanentAiException) {
            AppLogger.error("ScanWorker", "Dauerhafter Fehler (${mode.badgeLabel}): ${permanent.message}", permanent)
            history.updateById(recordId) {
                it.copy(
                    title = "Nicht erkannt",
                    status = ScanJobStatus.FAILED,
                    errorDetails = permanent.message ?: "Unbekannter KI-Fehler"
                )
            }
            settings.pendingOmaError = permanent.omaMessage
            Result.failure()

        } catch (e: Exception) {
            AppLogger.error("ScanWorker", "Fehler bei Versuch ${runAttemptCount + 1} (${mode.badgeLabel}): ${e.message}", e)
            if (runAttemptCount < MAX_RETRIES) {
                Result.retry()
            } else {
                history.updateById(recordId) {
                    it.copy(
                        title = if (it.pdfPath.isNotBlank()) it.title else "Fehlgeschlagen",
                        status = ScanJobStatus.FAILED,
                        errorDetails = "${e.javaClass.simpleName}: ${e.message}"
                    )
                }
                settings.pendingOmaError = mode.omaGenericError
                Result.failure()
            }
        }
    }
}
