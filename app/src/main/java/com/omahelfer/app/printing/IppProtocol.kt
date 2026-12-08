package com.omahelfer.app.printing

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

data class NormalizedPrinterEndpoint(
    val httpUrl: String,
    val ippUri: String,
    val isTls: Boolean
)

data class IppResponse(
    val majorVersion: Int,
    val minorVersion: Int,
    val statusCode: Int,
    val requestId: Int,
    val attributes: Map<String, List<String>>,
    val intAttributes: Map<String, List<Int>>
) {
    val isSuccess: Boolean
        get() = statusCode in 0x0000..0x00FF

    val statusDescription: String
        get() = when (statusCode) {
            0x0000 -> "successful-ok"
            0x0001 -> "successful-ok-ignored-or-substituted-attributes"
            0x0002 -> "successful-ok-conflicting-attributes"
            0x0400 -> "client-error-bad-request"
            0x0401 -> "client-error-forbidden"
            0x0402 -> "client-error-not-authenticated"
            0x0403 -> "client-error-not-authorized"
            0x0406 -> "client-error-not-found"
            0x040A -> "client-error-document-format-not-supported"
            0x040B -> "client-error-attributes-or-values-not-supported"
            0x0500 -> "server-error-internal-error"
            0x0503 -> "server-error-version-not-supported"
            0x0507 -> "server-error-busy"
            else -> "IPP-Status 0x${statusCode.toString(16).padStart(4, '0')}"
        }
}

/**
 * Schlanke, standardkonforme IPP-Binärkodierung nach RFC 8010 / RFC 8011.
 */
object IppProtocol {

    const val OP_PRINT_JOB: Short = 0x0002
    const val OP_GET_PRINTER_ATTRIBUTES: Short = 0x000B

    private const val TAG_OPERATION_ATTRIBUTES = 0x01
    private const val TAG_JOB_ATTRIBUTES = 0x02
    private const val TAG_END_OF_ATTRIBUTES = 0x03

    private const val TAG_INTEGER = 0x21
    private const val TAG_ENUM = 0x23
    private const val TAG_RESOLUTION = 0x32
    private const val TAG_BEG_COLLECTION = 0x34
    private const val TAG_TEXT_WITH_LANG = 0x35
    private const val TAG_NAME_WITH_LANG = 0x36
    private const val TAG_END_COLLECTION = 0x37
    private const val TAG_TEXT_WITHOUT_LANG = 0x41
    private const val TAG_NAME_WITHOUT_LANG = 0x42
    private const val TAG_KEYWORD = 0x44
    private const val TAG_URI = 0x45
    private const val TAG_CHARSET = 0x47
    private const val TAG_NATURAL_LANGUAGE = 0x48
    private const val TAG_MIME_MEDIA_TYPE = 0x49

    fun normalizeEndpoint(rawInput: String): NormalizedPrinterEndpoint {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) {
            throw IllegalArgumentException("Keine Drucker-Adresse eingetragen.")
        }

        val lower = trimmed.lowercase()
        val isTls = lower.startsWith("ipps://") || lower.startsWith("https://")
        val withoutScheme = when {
            lower.startsWith("ipps://") -> trimmed.substring(7)
            lower.startsWith("https://") -> trimmed.substring(8)
            lower.startsWith("ipp://") -> trimmed.substring(6)
            lower.startsWith("http://") -> trimmed.substring(7)
            else -> trimmed
        }.trimStart('/')

        val slashIdx = withoutScheme.indexOf('/')
        val hostPortRaw = if (slashIdx >= 0) withoutScheme.substring(0, slashIdx) else withoutScheme
        val pathRaw = if (slashIdx >= 0) withoutScheme.substring(slashIdx) else "/ipp/print"
        val cleanPath = if (pathRaw.isBlank() || pathRaw == "/") "/ipp/print" else pathRaw

        val hasPort = if (hostPortRaw.startsWith("[")) {
            val closeBracket = hostPortRaw.indexOf(']')
            closeBracket >= 0 && hostPortRaw.indexOf(':', closeBracket) > closeBracket
        } else {
            hostPortRaw.contains(':')
        }

        val defaultPort = 631
        val hostPort = if (hasPort) hostPortRaw else "$hostPortRaw:$defaultPort"

        val httpScheme = if (isTls) "https" else "http"
        val ippScheme = if (isTls) "ipps" else "ipp"

        return NormalizedPrinterEndpoint(
            httpUrl = "$httpScheme://$hostPort$cleanPath",
            ippUri = "$ippScheme://$hostPort$cleanPath",
            isTls = isTls
        )
    }

    fun buildGetPrinterAttributesHeader(
        ippUri: String,
        versionMajor: Int = 2,
        versionMinor: Int = 0,
        requestId: Int = 1
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)

        dos.writeByte(versionMajor)
        dos.writeByte(versionMinor)
        dos.writeShort(OP_GET_PRINTER_ATTRIBUTES.toInt())
        dos.writeInt(requestId)

        dos.writeByte(TAG_OPERATION_ATTRIBUTES)
        writeStringAttr(dos, TAG_CHARSET, "attributes-charset", "utf-8")
        writeStringAttr(dos, TAG_NATURAL_LANGUAGE, "attributes-natural-language", "en-us")
        writeStringAttr(dos, TAG_URI, "printer-uri", ippUri)
        writeStringAttr(dos, TAG_NAME_WITHOUT_LANG, "requesting-user-name", "Oma-Helfer")

        val requested = listOf(
            "printer-name",
            "printer-make-and-model",
            "printer-state",
            "printer-state-reasons",
            "document-format-supported",
            "pwg-raster-document-type-supported",
            "pwg-raster-document-resolution-supported"
        )
        requested.forEachIndexed { idx, keyword ->
            writeStringAttr(dos, TAG_KEYWORD, if (idx == 0) "requested-attributes" else "", keyword)
        }

        dos.writeByte(TAG_END_OF_ATTRIBUTES)
        dos.flush()
        return baos.toByteArray()
    }

    fun buildPrintJobHeader(
        ippUri: String,
        jobName: String,
        documentFormat: String,
        copies: Int = 1,
        mediaKeyword: String? = "iso_a4_210x297mm",
        includeJobAttributes: Boolean = true,
        versionMajor: Int = 2,
        versionMinor: Int = 0,
        requestId: Int = 2
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)

        dos.writeByte(versionMajor)
        dos.writeByte(versionMinor)
        dos.writeShort(OP_PRINT_JOB.toInt())
        dos.writeInt(requestId)

        dos.writeByte(TAG_OPERATION_ATTRIBUTES)
        writeStringAttr(dos, TAG_CHARSET, "attributes-charset", "utf-8")
        writeStringAttr(dos, TAG_NATURAL_LANGUAGE, "attributes-natural-language", "en-us")
        writeStringAttr(dos, TAG_URI, "printer-uri", ippUri)
        writeStringAttr(dos, TAG_NAME_WITHOUT_LANG, "requesting-user-name", "Oma-Helfer")
        writeStringAttr(dos, TAG_NAME_WITHOUT_LANG, "job-name", sanitizeJobName(jobName))
        writeStringAttr(dos, TAG_MIME_MEDIA_TYPE, "document-format", documentFormat)

        val safeCopies = copies.coerceIn(1, 5)
        val hasCopies = includeJobAttributes && safeCopies > 1
        val hasMedia = includeJobAttributes && !mediaKeyword.isNullOrBlank()
        if (hasCopies || hasMedia) {
            dos.writeByte(TAG_JOB_ATTRIBUTES)
            if (hasCopies) {
                writeIntAttr(dos, TAG_INTEGER, "copies", safeCopies)
            }
            if (hasMedia && mediaKeyword != null) {
                writeStringAttr(dos, TAG_KEYWORD, "media", mediaKeyword)
            }
        }

        dos.writeByte(TAG_END_OF_ATTRIBUTES)
        dos.flush()
        return baos.toByteArray()
    }

    fun parseResponse(bytes: ByteArray): IppResponse {
        if (bytes.size < 8) {
            throw IllegalStateException("Ungültige IPP-Antwort (${bytes.size} Bytes).")
        }

        val major = bytes[0].toInt() and 0xFF
        val minor = bytes[1].toInt() and 0xFF
        val statusCode = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
        val requestId = ((bytes[4].toInt() and 0xFF) shl 24) or
            ((bytes[5].toInt() and 0xFF) shl 16) or
            ((bytes[6].toInt() and 0xFF) shl 8) or
            (bytes[7].toInt() and 0xFF)

        val strAttrs = linkedMapOf<String, MutableList<String>>()
        val intAttrs = linkedMapOf<String, MutableList<Int>>()

        var pos = 8
        var currentName = ""
        var collectionDepth = 0

        while (pos < bytes.size) {
            val tag = bytes[pos].toInt() and 0xFF
            pos++

            if (tag == TAG_END_OF_ATTRIBUTES) {
                break
            }
            if (tag in 0x00..0x0F) {
                currentName = ""
                collectionDepth = 0
                continue
            }

            if (pos + 2 > bytes.size) break
            val nameLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            pos += 2
            if (pos + nameLen > bytes.size) break
            if (nameLen > 0 && collectionDepth == 0) {
                currentName = String(bytes, pos, nameLen, StandardCharsets.UTF_8)
            }
            pos += nameLen

            if (pos + 2 > bytes.size) break
            val valLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            pos += 2
            if (pos + valLen > bytes.size) break

            if (tag == TAG_BEG_COLLECTION) {
                collectionDepth++
                pos += valLen
                continue
            }
            if (tag == TAG_END_COLLECTION) {
                if (collectionDepth > 0) collectionDepth--
                pos += valLen
                continue
            }

            if (collectionDepth == 0 && currentName.isNotBlank()) {
                when (tag) {
                    TAG_INTEGER, TAG_ENUM -> {
                        if (valLen == 4) {
                            val v = ((bytes[pos].toInt() and 0xFF) shl 24) or
                                ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                                (bytes[pos + 3].toInt() and 0xFF)
                            intAttrs.getOrPut(currentName) { mutableListOf() }.add(v)
                            strAttrs.getOrPut(currentName) { mutableListOf() }.add(v.toString())
                        }
                    }
                    TAG_RESOLUTION -> {
                        if (valLen == 9) {
                            val x = ((bytes[pos].toInt() and 0xFF) shl 24) or
                                ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                                (bytes[pos + 3].toInt() and 0xFF)
                            val y = ((bytes[pos + 4].toInt() and 0xFF) shl 24) or
                                ((bytes[pos + 5].toInt() and 0xFF) shl 16) or
                                ((bytes[pos + 6].toInt() and 0xFF) shl 8) or
                                (bytes[pos + 7].toInt() and 0xFF)
                            val unit = if ((bytes[pos + 8].toInt() and 0xFF) == 3) "dpi" else "dpcm"
                            strAttrs.getOrPut(currentName) { mutableListOf() }.add("${x}x${y}$unit")
                        }
                    }
                    TAG_TEXT_WITH_LANG, TAG_NAME_WITH_LANG -> {
                        // Format: 2-byte langLen, lang, 2-byte textLen, text
                        if (valLen >= 4) {
                            val langLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                            val textLenPos = pos + 2 + langLen
                            if (textLenPos + 2 <= pos + valLen) {
                                val textLen = ((bytes[textLenPos].toInt() and 0xFF) shl 8) or
                                    (bytes[textLenPos + 1].toInt() and 0xFF)
                                val textStart = textLenPos + 2
                                if (textStart + textLen <= pos + valLen) {
                                    val s = String(bytes, textStart, textLen, StandardCharsets.UTF_8)
                                    strAttrs.getOrPut(currentName) { mutableListOf() }.add(s)
                                }
                            }
                        }
                    }
                    TAG_TEXT_WITHOUT_LANG, TAG_NAME_WITHOUT_LANG, TAG_KEYWORD, TAG_URI,
                    TAG_CHARSET, TAG_NATURAL_LANGUAGE, TAG_MIME_MEDIA_TYPE -> {
                        val s = String(bytes, pos, valLen, StandardCharsets.UTF_8)
                        strAttrs.getOrPut(currentName) { mutableListOf() }.add(s)
                    }
                    else -> {
                        // Nicht benötigte Wert-Tags sicher überspringen
                    }
                }
            }
            pos += valLen
        }

        return IppResponse(
            majorVersion = major,
            minorVersion = minor,
            statusCode = statusCode,
            requestId = requestId,
            attributes = strAttrs,
            intAttributes = intAttrs
        )
    }

    private fun writeStringAttr(dos: DataOutputStream, tag: Int, name: String, value: String) {
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        val valBytes = value.toByteArray(StandardCharsets.UTF_8)
        dos.writeByte(tag)
        dos.writeShort(nameBytes.size)
        if (nameBytes.isNotEmpty()) dos.write(nameBytes)
        dos.writeShort(valBytes.size)
        if (valBytes.isNotEmpty()) dos.write(valBytes)
    }

    private fun writeIntAttr(dos: DataOutputStream, tag: Int, name: String, value: Int) {
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        dos.writeByte(tag)
        dos.writeShort(nameBytes.size)
        if (nameBytes.isNotEmpty()) dos.write(nameBytes)
        dos.writeShort(4)
        dos.writeInt(value)
    }

    private fun sanitizeJobName(title: String): String {
        val clean = title
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .trim()
            .take(60)
        return clean.ifBlank { "Oma-Helfer Dokument" }
    }
}
