package com.omahelfer.app.printing

import android.content.Context
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.scans.DocumentPdfGenerator
import com.omahelfer.app.scans.ParsedScanDocument
import com.omahelfer.app.scans.TextSection
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class IppPrinterInfo(
    val name: String,
    val stateLabel: String,
    val supportedFormats: List<String>,
    val supportsPdf: Boolean,
    val supportsPwgRaster: Boolean,
    val supportsJpeg: Boolean,
    val pwgPrefersColor: Boolean,
    val pwgPreferredDpi: Int,
    val ippVersionMajor: Int,
    val ippVersionMinor: Int
) {
    val summary: String
        get() {
            val fmts = mutableListOf<String>()
            if (supportsPdf) fmts.add("PDF")
            if (supportsPwgRaster) fmts.add(if (pwgPrefersColor) "PWG-Raster ${pwgPreferredDpi}dpi (Farbe)" else "PWG-Raster ${pwgPreferredDpi}dpi (SW)")
            if (supportsJpeg) fmts.add("JPEG")
            val fmtStr = if (fmts.isEmpty()) "Standard" else fmts.joinToString(", ")
            return "$name ($stateLabel) • Formate: $fmtStr"
        }
}

class IppPrintService {

    companion object {
        private val IPP_MEDIA_TYPE = "application/ipp".toMediaType()
    }

    private val localPrinterHttpClient: OkHttpClient by lazy {
        val builder = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)

        try {
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustAll)
            builder.hostnameVerifier { _, _ -> true }
        } catch (e: Exception) {
            AppLogger.warn("Drucker", "Konnte lokales IPPS-SSL-Setup nicht initialisieren: ${e.message}")
        }
        builder.build()
    }

    fun probePrinter(rawUri: String): IppPrinterInfo {
        val endpoint = IppProtocol.normalizeEndpoint(rawUri)
        val (resp, vMajor, vMinor) = sendWithVersionFallback(endpoint) { maj, min ->
            IppProtocol.buildGetPrinterAttributesHeader(
                ippUri = endpoint.ippUri,
                versionMajor = maj,
                versionMinor = min
            )
        }

        if (!resp.isSuccess) {
            throw IllegalStateException("Drucker meldete Fehler: ${resp.statusDescription}")
        }

        val name = resp.attributes["printer-make-and-model"]?.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: resp.attributes["printer-name"]?.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: endpoint.httpUrl

        val stateCode = resp.intAttributes["printer-state"]?.firstOrNull() ?: 0
        val stateLabel = when (stateCode) {
            3 -> "Bereit"
            4 -> "Druckt gerade"
            5 -> "Angehalten / Fehler"
            else -> "Online"
        }

        val formats = resp.attributes["document-format-supported"].orEmpty().map { it.lowercase() }
        val pwgTypes = resp.attributes["pwg-raster-document-type-supported"].orEmpty().map { it.lowercase() }
        val pwgResolutions = resp.attributes["pwg-raster-document-resolution-supported"].orEmpty()
        val supportsPdf = formats.any { it == "application/pdf" }
        val supportsPwg = formats.any { it == "image/pwg-raster" }
        val supportsJpeg = formats.any { it == "image/jpeg" }
        val pwgColor = pwgTypes.isEmpty() || pwgTypes.any { it.contains("srgb") }
        val pwgDpi = pickBestPwgDpi(pwgResolutions)

        return IppPrinterInfo(
            name = name,
            stateLabel = stateLabel,
            supportedFormats = formats,
            supportsPdf = supportsPdf,
            supportsPwgRaster = supportsPwg,
            supportsJpeg = supportsJpeg,
            pwgPrefersColor = pwgColor,
            pwgPreferredDpi = pwgDpi,
            ippVersionMajor = vMajor,
            ippVersionMinor = vMinor
        )
    }

    private fun pickBestPwgDpi(resolutions: List<String>): Int {
        val squareDpis = resolutions.mapNotNull { entry ->
            val m = Regex("^(\\d+)x(\\d+)dpi$").matchEntire(entry.lowercase())
            if (m != null && m.groupValues[1] == m.groupValues[2]) {
                m.groupValues[1].toIntOrNull()
            } else {
                null
            }
        }
        return when {
            300 in squareDpis -> 300
            squareDpis.isNotEmpty() -> squareDpis.minByOrNull { kotlin.math.abs(it - 300) }?.coerceIn(150, 600) ?: 300
            else -> 300
        }
    }

    fun printPdf(
        context: Context,
        pdfFile: File,
        jobTitle: String,
        rawUri: String,
        copies: Int = 1
    ): String {
        if (!pdfFile.exists()) {
            throw IllegalStateException("PDF-Datei nicht gefunden: ${pdfFile.name}")
        }
        val endpoint = IppProtocol.normalizeEndpoint(rawUri)

        val info = runCatching { probePrinter(rawUri) }.getOrNull()
        val vMajor = info?.ippVersionMajor ?: 2
        val vMinor = info?.ippVersionMinor ?: 0

        // 1. Bevorzugt: Direktes PDF, falls der Drucker es unterstützt
        if (info == null || info.supportsPdf) {
            AppLogger.info("Drucker", "Sende PDF direkt an ${endpoint.httpUrl} ('${pdfFile.name}')...")
            val resp = executePrintJob(
                endpoint = endpoint,
                jobTitle = jobTitle,
                mimeType = "application/pdf",
                documentFile = pdfFile,
                copies = copies,
                versionMajor = vMajor,
                versionMinor = vMinor
            )
            if (resp.isSuccess) {
                AppLogger.info("Drucker", "PDF erfolgreich gedruckt (${info?.name ?: endpoint.httpUrl}).")
                return "Gedruckt (PDF) auf ${info?.name ?: "WLAN-Drucker"}"
            }
            if (resp.statusCode != 0x040A) {
                throw IllegalStateException("Druck fehlgeschlagen: ${resp.statusDescription}")
            }
            AppLogger.warn("Drucker", "Drucker lehnt application/pdf ab – wechsle auf PWG-Raster.")
        }

        // 2. Universeller Fallback für Tintenstrahler (Mopria / IPP Everywhere): PWG-Raster
        if (info == null || info.supportsPwgRaster) {
            val useColor = info?.pwgPrefersColor ?: true
            val dpi = info?.pwgPreferredDpi ?: 300
            AppLogger.info("Drucker", "Rendere PDF in PWG-Raster (${if (useColor) "Farbe" else "SW"}, ${dpi} DPI)...")
            val pwgFile = PwgRasterEncoder.convertPdfToPwgRaster(context, pdfFile, useColorSrgb = useColor, dpi = dpi)
            try {
                val resp = executePrintJob(
                    endpoint = endpoint,
                    jobTitle = jobTitle,
                    mimeType = "image/pwg-raster",
                    documentFile = pwgFile,
                    copies = copies,
                    versionMajor = vMajor,
                    versionMinor = vMinor
                )
                if (resp.isSuccess) {
                    AppLogger.info("Drucker", "PWG-Raster erfolgreich gedruckt (${pwgFile.length() / 1024} KB).")
                    return "Gedruckt (PWG-Raster) auf ${info?.name ?: "WLAN-Drucker"}"
                }
                if (resp.statusCode != 0x040A) {
                    throw IllegalStateException("PWG-Druck fehlgeschlagen: ${resp.statusDescription}")
                }
            } finally {
                if (pwgFile.exists()) pwgFile.delete()
            }
        }

        // 3. Zweiter Fallback: JPEG-Seiten einzeln drucken
        if (info != null && info.supportsJpeg) {
            AppLogger.info("Drucker", "Rendere PDF-Seiten als JPEG...")
            val jpegFiles = PwgRasterEncoder.convertPdfToJpegPages(context, pdfFile)
            try {
                jpegFiles.forEachIndexed { idx, jpg ->
                    val resp = executePrintJob(
                        endpoint = endpoint,
                        jobTitle = "$jobTitle (S.${idx + 1})",
                        mimeType = "image/jpeg",
                        documentFile = jpg,
                        copies = copies,
                        versionMajor = vMajor,
                        versionMinor = vMinor
                    )
                    if (!resp.isSuccess) {
                        throw IllegalStateException("JPEG-Druck (Seite ${idx + 1}) fehlgeschlagen: ${resp.statusDescription}")
                    }
                }
                AppLogger.info("Drucker", "${jpegFiles.size} JPEG-Seite(n) erfolgreich gedruckt.")
                return "Gedruckt (JPEG) auf ${info.name}"
            } finally {
                jpegFiles.forEach { if (it.exists()) it.delete() }
            }
        }

        // 4. Letzter Versuch: application/octet-stream
        AppLogger.info("Drucker", "Versuche Fallback application/octet-stream...")
        val fallbackResp = executePrintJob(
            endpoint = endpoint,
            jobTitle = jobTitle,
            mimeType = "application/octet-stream",
            documentFile = pdfFile,
            copies = copies,
            versionMajor = vMajor,
            versionMinor = vMinor
        )
        if (fallbackResp.isSuccess) {
            return "Gedruckt (Auto) auf ${info?.name ?: "WLAN-Drucker"}"
        }
        throw IllegalStateException("Drucker lehnte alle Formate ab: ${fallbackResp.statusDescription}")
    }

    fun printTestPage(context: Context, rawUri: String): String {
        val now = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY).format(Date())
        val testDoc = ParsedScanDocument.Handwriting(
            isReadableText = true,
            title = "Oma-Helfer: Testdruck",
            dateOrContext = "Erstellt am $now",
            sections = listOf(
                TextSection(
                    heading = "Verbindung erfolgreich",
                    paragraphs = listOf(
                        "Wenn diese Seite sauber aus dem Drucker kommt, funktioniert der automatische WLAN-Direktdruck (IPP) ohne PC und ohne Cloud.",
                        "Zukünftige Rezepte und handschriftliche Texte werden im Hintergrund genau in diesem A4-Format ausgedruckt."
                    ),
                    bullets = listOf(
                        "Drucker-Adresse: $rawUri",
                        "Format: A4 Hochformat"
                    )
                )
            ),
            notes = emptyList(),
            rawJson = "{}"
        )
        val pdfFile = DocumentPdfGenerator(context).generatePdf(testDoc)
        return try {
            printPdf(context, pdfFile, "Oma-Helfer Testdruck", rawUri, copies = 1)
        } finally {
            if (pdfFile.exists()) pdfFile.delete()
        }
    }

    private fun sendWithVersionFallback(
        endpoint: NormalizedPrinterEndpoint,
        headerBuilder: (Int, Int) -> ByteArray
    ): Triple<IppResponse, Int, Int> {
        val header20 = headerBuilder(2, 0)
        val resp20 = executeRawIpp(endpoint, header20, null)
        if (resp20.statusCode == 0x0503) {
            val header11 = headerBuilder(1, 1)
            val resp11 = executeRawIpp(endpoint, header11, null)
            return Triple(resp11, 1, 1)
        }
        return Triple(resp20, 2, 0)
    }

    private fun executePrintJob(
        endpoint: NormalizedPrinterEndpoint,
        jobTitle: String,
        mimeType: String,
        documentFile: File,
        copies: Int,
        versionMajor: Int,
        versionMinor: Int
    ): IppResponse {
        var maj = versionMajor
        var min = versionMinor

        var header = IppProtocol.buildPrintJobHeader(
            ippUri = endpoint.ippUri,
            jobName = jobTitle,
            documentFormat = mimeType,
            copies = copies,
            includeJobAttributes = true,
            versionMajor = maj,
            versionMinor = min
        )
        var resp = executeRawIpp(endpoint, header, documentFile)

        // Fallback auf IPP 1.1 falls der Drucker 2.0 nicht unterstützt
        if (resp.statusCode == 0x0503 && maj == 2) {
            maj = 1
            min = 1
            header = IppProtocol.buildPrintJobHeader(
                ippUri = endpoint.ippUri,
                jobName = jobTitle,
                documentFormat = mimeType,
                copies = copies,
                includeJobAttributes = true,
                versionMajor = maj,
                versionMinor = min
            )
            resp = executeRawIpp(endpoint, header, documentFile)
        }

        // Fallback ohne Job-Attribute (copies/media), falls ein einfacher Drucker 0x040B meldet
        if (resp.statusCode == 0x040B) {
            AppLogger.warn("Drucker", "Drucker lehnte Job-Attribute ab (0x040B) – wiederhole minimalen Print-Job...")
            val minimalHeader = IppProtocol.buildPrintJobHeader(
                ippUri = endpoint.ippUri,
                jobName = jobTitle,
                documentFormat = mimeType,
                copies = 1,
                includeJobAttributes = false,
                versionMajor = maj,
                versionMinor = min
            )
            resp = executeRawIpp(endpoint, minimalHeader, documentFile)
        }

        return resp
    }

    private fun executeRawIpp(
        endpoint: NormalizedPrinterEndpoint,
        ippHeader: ByteArray,
        documentFile: File?
    ): IppResponse {
        val body = object : RequestBody() {
            override fun contentType() = IPP_MEDIA_TYPE
            override fun contentLength(): Long =
                ippHeader.size.toLong() + (documentFile?.length() ?: 0L)

            override fun writeTo(sink: BufferedSink) {
                sink.write(ippHeader)
                if (documentFile != null) {
                    documentFile.source().use { src ->
                        sink.writeAll(src)
                    }
                }
            }
        }

        val request = Request.Builder()
            .url(endpoint.httpUrl)
            .header("Accept", "application/ipp")
            .post(body)
            .build()

        localPrinterHttpClient.newCall(request).execute().use { response ->
            val respBytes = response.body?.bytes() ?: ByteArray(0)
            if (response.code !in 200..299 && respBytes.size < 8) {
                throw IllegalStateException("HTTP ${response.code} von ${endpoint.httpUrl}")
            }
            return IppProtocol.parseResponse(respBytes)
        }
    }
}
