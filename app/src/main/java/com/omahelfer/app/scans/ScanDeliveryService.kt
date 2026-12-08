package com.omahelfer.app.scans

import android.content.Context
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings
import com.omahelfer.app.printing.IppPrintService
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.concurrent.TimeUnit
import javax.activation.CommandMap
import javax.activation.DataHandler
import javax.activation.FileDataSource
import javax.activation.MailcapCommandMap
import javax.mail.Authenticator
import javax.mail.Message
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart

class ScanDeliveryService {

    companion object {
        @Volatile
        private var mailcapInitialized = false

        private fun ensureMailcapRegistered() {
            if (mailcapInitialized) return
            synchronized(this) {
                if (mailcapInitialized) return
                val mc = (CommandMap.getDefaultCommandMap() as? MailcapCommandMap)
                    ?: MailcapCommandMap()
                mc.addMailcap("text/html;; x-java-content-handler=com.sun.mail.handlers.text_html")
                mc.addMailcap("text/xml;; x-java-content-handler=com.sun.mail.handlers.text_xml")
                mc.addMailcap("text/plain;; x-java-content-handler=com.sun.mail.handlers.text_plain")
                mc.addMailcap("multipart/*;; x-java-content-handler=com.sun.mail.handlers.multipart_mixed")
                mc.addMailcap("message/rfc822;; x-java-content-handler=com.sun.mail.handlers.message_rfc822")
                CommandMap.setDefaultCommandMap(mc)
                mailcapInitialized = true
            }
        }
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    fun deliverDocument(
        context: Context,
        doc: ParsedScanDocument?,
        mode: ScanMode,
        title: String,
        pdfFile: File,
        originalPhoto: File?,
        settings: AppSettings
    ): String {
        val deliveredChannels = mutableListOf<String>()
        val fatalErrors = mutableListOf<String>()
        val softNotes = mutableListOf<String>()

        if (settings.smtpEnabled) {
            try {
                sendViaSmtp(doc, mode, title, pdfFile, originalPhoto, settings)
                deliveredChannels.add("E-Mail")
            } catch (e: Exception) {
                AppLogger.error("Versand/SMTP", "E-Mail-Versand fehlgeschlagen", e)
                fatalErrors.add("SMTP: ${e.message}")
            }
        }

        if (settings.telegramEnabled) {
            try {
                sendViaTelegram(mode, title, pdfFile, settings)
                deliveredChannels.add("Telegram")
            } catch (e: Exception) {
                AppLogger.error("Versand/Telegram", "Telegram-Versand fehlgeschlagen", e)
                fatalErrors.add("Telegram: ${e.message}")
            }
        }

        if (settings.webhookEnabled) {
            try {
                sendViaWebhook(doc, mode, title, pdfFile, settings)
                deliveredChannels.add("Webhook")
            } catch (e: Exception) {
                AppLogger.error("Versand/Webhook", "Webhook-Versand fehlgeschlagen", e)
                fatalErrors.add("Webhook: ${e.message}")
            }
        }

        if (settings.shouldAutoPrint(mode)) {
            try {
                IppPrintService().printPdf(
                    context = context,
                    pdfFile = pdfFile,
                    jobTitle = title,
                    rawUri = settings.ippPrinterUri,
                    copies = settings.ippCopies
                )
                deliveredChannels.add("WLAN-Drucker")
            } catch (e: Exception) {
                if (settings.ippIgnoreErrors) {
                    AppLogger.warn("Drucker", "Automatischer Druck übersprungen (ignoriert): ${e.message}")
                    softNotes.add("Drucker nicht erreichbar")
                } else {
                    AppLogger.error("Drucker", "WLAN-Druck fehlgeschlagen", e)
                    fatalErrors.add("Drucker: ${e.message}")
                }
            }
        }

        if (deliveredChannels.isEmpty() && fatalErrors.isNotEmpty()) {
            throw RuntimeException(fatalErrors.joinToString(" | "))
        }

        val baseSummary = if (deliveredChannels.isEmpty()) {
            "Nur lokal gespeichert"
        } else {
            "Ausgabe: ${deliveredChannels.joinToString(", ")}"
        }

        return if (softNotes.isEmpty()) {
            baseSummary
        } else {
            "$baseSummary (${softNotes.joinToString(", ")})"
        }
    }

    fun sendTestEmail(settings: AppSettings) {
        ensureMailcapRegistered()
        validateSmtp(settings)
        val session = createSmtpSession(settings)
        val now = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY).format(Date())
        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(settings.smtpUsername))
            setRecipients(Message.RecipientType.TO, InternetAddress.parse(settings.smtpRecipient))
            setSubject("Oma-Helfer: Test-E-Mail erfolgreich", "UTF-8")
            setText(
                "Hallo!\n\nDer automatische Hintergrund-Versand aus der Oma-Helfer App funktioniert einwandfrei.\nZeitpunkt: $now",
                "UTF-8"
            )
        }
        sendWithClassLoader(message)
        AppLogger.info("Versand/SMTP", "Test-E-Mail erfolgreich an ${settings.smtpRecipient} gesendet.")
    }

    fun sendTestTelegram(settings: AppSettings) {
        if (settings.telegramBotToken.isBlank() || settings.telegramChatId.isBlank()) {
            throw IllegalStateException("Bitte Bot-Token und Chat-ID eintragen.")
        }
        val url = "https://api.telegram.org/bot${settings.telegramBotToken}/sendMessage"
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", settings.telegramChatId)
            .addFormDataPart("text", "Oma-Helfer Test: Telegram-Versand funktioniert!")
            .build()
        val req = Request.Builder().url(url).post(body).build()
        httpClient.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Telegram HTTP ${resp.code}: ${respBody.take(250)}")
            }
        }
        AppLogger.info("Versand/Telegram", "Test-Nachricht erfolgreich gesendet.")
    }

    private fun sendViaSmtp(
        doc: ParsedScanDocument?,
        mode: ScanMode,
        title: String,
        pdfFile: File,
        originalPhoto: File?,
        settings: AppSettings
    ) {
        ensureMailcapRegistered()
        validateSmtp(settings)
        val session = createSmtpSession(settings)

        val multipart = MimeMultipart("mixed")

        val textPart = MimeBodyPart().apply {
            setText(buildEmailBody(doc, mode, title), "UTF-8")
        }
        multipart.addBodyPart(textPart)

        val pdfPart = MimeBodyPart().apply {
            dataHandler = DataHandler(TypedFileDataSource(pdfFile, "application/pdf"))
            fileName = pdfFile.name
            disposition = MimeBodyPart.ATTACHMENT
            setHeader("Content-Type", "application/pdf; name=\"${pdfFile.name}\"")
        }
        multipart.addBodyPart(pdfPart)

        if (settings.smtpAttachOriginalPhoto && originalPhoto != null && originalPhoto.exists()) {
            val photoName = "Originalfoto_${pdfFile.nameWithoutExtension}.jpg"
            val photoPart = MimeBodyPart().apply {
                dataHandler = DataHandler(TypedFileDataSource(originalPhoto, "image/jpeg"))
                fileName = photoName
                disposition = MimeBodyPart.ATTACHMENT
                setHeader("Content-Type", "image/jpeg; name=\"$photoName\"")
            }
            multipart.addBodyPart(photoPart)
        }

        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(settings.smtpUsername))
            setRecipients(Message.RecipientType.TO, InternetAddress.parse(settings.smtpRecipient))
            setSubject("${mode.emailSubjectPrefix}: $title", "UTF-8")
            setContent(multipart)
        }

        sendWithClassLoader(message)
        AppLogger.info("Versand/SMTP", "PDF '${pdfFile.name}' (${mode.badgeLabel}) per E-Mail an ${settings.smtpRecipient} gesendet.")
    }

    private fun sendWithClassLoader(message: MimeMessage) {
        val currentThread = Thread.currentThread()
        val prevLoader = currentThread.contextClassLoader
        try {
            currentThread.contextClassLoader = ScanDeliveryService::class.java.classLoader
            Transport.send(message)
        } finally {
            currentThread.contextClassLoader = prevLoader
        }
    }

    private fun validateSmtp(settings: AppSettings) {
        if (settings.smtpHost.isBlank() || settings.smtpUsername.isBlank() ||
            settings.smtpPassword.isBlank() || settings.smtpRecipient.isBlank()
        ) {
            throw IllegalStateException("SMTP-Daten sind unvollständig.")
        }
    }

    private fun createSmtpSession(settings: AppSettings): Session {
        val props = Properties().apply {
            put("mail.smtp.auth", "true")
            put("mail.smtp.host", settings.smtpHost)
            put("mail.smtp.port", settings.smtpPort.toString())
            put("mail.smtp.connectiontimeout", "15000")
            put("mail.smtp.timeout", "25000")
            put("mail.smtp.writetimeout", "25000")
            put("mail.smtp.ssl.protocols", "TLSv1.2 TLSv1.3")
            put("mail.smtp.ssl.checkserveridentity", "true")
            if (settings.smtpPort == 465) {
                put("mail.smtp.ssl.enable", "true")
                put("mail.smtp.socketFactory.port", "465")
                put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory")
            } else {
                put("mail.smtp.starttls.enable", "true")
                put("mail.smtp.starttls.required", "true")
            }
        }
        return Session.getInstance(props, object : Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication {
                return PasswordAuthentication(settings.smtpUsername, settings.smtpPassword)
            }
        })
    }

    private fun buildEmailBody(doc: ParsedScanDocument?, mode: ScanMode, title: String): String {
        val sb = StringBuilder()
        sb.appendLine("${mode.emailSubjectPrefix}: $title")
        sb.appendLine("Im Anhang befindet sich das druckfertige A4-PDF.")
        when (doc) {
            is ParsedScanDocument.Recipe -> {
                sb.appendLine()
                if (doc.servings.isNotBlank()) sb.appendLine("Menge: ${doc.servings}")
                if (doc.duration.isNotBlank()) sb.appendLine("Zeit: ${doc.duration}")
                if (doc.ingredientGroups.isNotEmpty()) {
                    sb.appendLine()
                    sb.appendLine("Zutaten:")
                    for (grp in doc.ingredientGroups) {
                        if (grp.groupTitle.isNotBlank()) sb.appendLine("  ${grp.groupTitle}:")
                        for (item in grp.items) sb.appendLine("  - $item")
                    }
                }
            }
            is ParsedScanDocument.Handwriting -> {
                sb.appendLine()
                if (doc.dateOrContext.isNotBlank()) {
                    sb.appendLine(doc.dateOrContext)
                    sb.appendLine()
                }
                for (section in doc.sections) {
                    if (section.heading.isNotBlank()) sb.appendLine(section.heading)
                    for (p in section.paragraphs) {
                        sb.appendLine(p)
                        sb.appendLine()
                    }
                    for (b in section.bullets) sb.appendLine("• $b")
                    if (section.bullets.isNotEmpty()) sb.appendLine()
                }
            }
            null -> {}
        }
        return sb.toString()
    }

    private fun sendViaTelegram(mode: ScanMode, title: String, pdfFile: File, settings: AppSettings) {
        if (settings.telegramBotToken.isBlank() || settings.telegramChatId.isBlank()) {
            throw IllegalStateException("Telegram-Token oder Chat-ID fehlt.")
        }
        val url = "https://api.telegram.org/bot${settings.telegramBotToken}/sendDocument"
        val dateStr = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date())
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", settings.telegramChatId)
            .addFormDataPart("caption", "${mode.telegramPrefix}: $title ($dateStr)")
            .addFormDataPart(
                "document",
                pdfFile.name,
                pdfFile.asRequestBody("application/pdf".toMediaType())
            )
            .build()

        val req = Request.Builder().url(url).post(body).build()
        httpClient.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Telegram HTTP ${resp.code}: ${respBody.take(250)}")
            }
        }
        AppLogger.info("Versand/Telegram", "PDF '${pdfFile.name}' (${mode.badgeLabel}) per Telegram gesendet.")
    }

    private fun sendViaWebhook(
        doc: ParsedScanDocument?,
        mode: ScanMode,
        title: String,
        pdfFile: File,
        settings: AppSettings
    ) {
        if (settings.webhookUrl.isBlank()) {
            throw IllegalStateException("Webhook-URL fehlt.")
        }
        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("mode", mode.id)
            .addFormDataPart("title", title)
            .addFormDataPart("timestamp", System.currentTimeMillis().toString())
            .addFormDataPart(
                "file",
                pdfFile.name,
                pdfFile.asRequestBody("application/pdf".toMediaType())
            )
        if (doc != null) {
            bodyBuilder.addFormDataPart("parsed_json", doc.rawJson)
        }

        val reqBuilder = Request.Builder()
            .url(settings.webhookUrl)
            .post(bodyBuilder.build())
        if (settings.webhookAuthHeader.isNotBlank()) {
            reqBuilder.header("Authorization", settings.webhookAuthHeader)
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Webhook HTTP ${resp.code}: ${respBody.take(250)}")
            }
        }
        AppLogger.info("Versand/Webhook", "PDF '${pdfFile.name}' (${mode.badgeLabel}) an Webhook gesendet.")
    }
}

private class TypedFileDataSource(
    file: File,
    private val mimeType: String
) : FileDataSource(file) {
    override fun getContentType(): String = mimeType
}
