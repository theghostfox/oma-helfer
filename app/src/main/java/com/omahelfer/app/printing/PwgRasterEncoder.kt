package com.omahelfer.app.printing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Konvertiert mehrseitige PDFs mithilfe von Android PdfRenderer direkt in:
 * - PWG-Raster v2 ("RaS2", PWG 5102.4) für IPP Everywhere / Mopria / HP / Canon / Epson / Brother
 * - oder hochauflösende JPEGs als zweiten Fallback.
 */
object PwgRasterEncoder {

    private const val A4_WIDTH_PT = 595
    private const val A4_HEIGHT_PT = 842
    private const val DEFAULT_DPI = 300
    private const val A4_WIDTH_300DPI = 2480
    private const val A4_HEIGHT_300DPI = 3508

    /**
     * Erzeugt eine temporäre PWG-Raster-Datei (alle Seiten des PDFs in einem Druckauftrag).
     * Aufrufer muss die zurückgegebene Datei nach dem Drucken löschen.
     */
    fun convertPdfToPwgRaster(
        context: Context,
        pdfFile: File,
        useColorSrgb: Boolean = true,
        dpi: Int = DEFAULT_DPI
    ): File {
        val outFile = File(context.cacheDir, "print_${System.currentTimeMillis()}.pwg")
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val pageCount = renderer.pageCount
                if (pageCount <= 0) {
                    throw IllegalStateException("PDF enthält keine Seiten.")
                }

                val targetW = if (dpi == 300) A4_WIDTH_300DPI else (210.0 / 25.4 * dpi).toInt()
                val targetH = if (dpi == 300) A4_HEIGHT_300DPI else (297.0 / 25.4 * dpi).toInt()
                val bpp = if (useColorSrgb) 3 else 1

                BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
                    // 4-Byte PWG-Raster Sync-Word (Big Endian v2)
                    bos.write("RaS2".toByteArray(StandardCharsets.US_ASCII))

                    val pixelRow = IntArray(targetW)
                    var currentLine = ByteArray(targetW * bpp)
                    var previousLine = ByteArray(targetW * bpp)
                    val lineBuffer = ByteArrayOutputStream(targetW * bpp + 64)

                    for (pageIndex in 0 until pageCount) {
                        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bitmap).drawColor(Color.WHITE)
                            renderer.openPage(pageIndex).use { page ->
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            }

                            val header = buildPwgPageHeader(
                                widthPx = targetW,
                                heightPx = targetH,
                                dpi = dpi,
                                useColorSrgb = useColorSrgb,
                                totalPages = pageCount
                            )
                            bos.write(header)

                            // Scanlines mit Zeilen-Wiederholung (0..255) und PWG-PackBits komprimieren
                            var hasPrev = false
                            var repeatCount = 0

                            for (y in 0 until targetH) {
                                bitmap.getPixels(pixelRow, 0, targetW, 0, y, targetW, 1)
                                convertArgbRow(pixelRow, currentLine, useColorSrgb)

                                if (!hasPrev) {
                                    val tmp = previousLine
                                    previousLine = currentLine
                                    currentLine = tmp
                                    repeatCount = 1
                                    hasPrev = true
                                } else if (repeatCount < 256 && currentLine.contentEquals(previousLine)) {
                                    repeatCount++
                                } else {
                                    writeCompressedLine(bos, previousLine, targetW, bpp, repeatCount, lineBuffer)
                                    val tmp = previousLine
                                    previousLine = currentLine
                                    currentLine = tmp
                                    repeatCount = 1
                                }
                            }
                            if (hasPrev && repeatCount > 0) {
                                writeCompressedLine(bos, previousLine, targetW, bpp, repeatCount, lineBuffer)
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    bos.flush()
                }
            }
        }
        return outFile
    }

    /**
     * Rendert jede PDF-Seite als JPEG-Datei (Fallback für Drucker, die nur image/jpeg annehmen).
     */
    fun convertPdfToJpegPages(context: Context, pdfFile: File, dpi: Int = 200): List<File> {
        val resultFiles = mutableListOf<File>()
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        val targetW = (210.0 / 25.4 * dpi).toInt()
        val targetH = (297.0 / 25.4 * dpi).toInt()

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                for (pageIndex in 0 until renderer.pageCount) {
                    val outFile = File(context.cacheDir, "print_${System.currentTimeMillis()}_p$pageIndex.jpg")
                    val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    try {
                        Canvas(bitmap).drawColor(Color.WHITE)
                        renderer.openPage(pageIndex).use { page ->
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        }
                        FileOutputStream(outFile).use { fos ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                        }
                        resultFiles.add(outFile)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
        return resultFiles
    }

    private fun convertArgbRow(argb: IntArray, dest: ByteArray, useColorSrgb: Boolean) {
        if (useColorSrgb) {
            var d = 0
            for (pixel in argb) {
                dest[d++] = ((pixel ushr 16) and 0xFF).toByte()
                dest[d++] = ((pixel ushr 8) and 0xFF).toByte()
                dest[d++] = (pixel and 0xFF).toByte()
            }
        } else {
            for (i in argb.indices) {
                val p = argb[i]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                // Rec. 709 Luminanz
                val gray = ((r * 2126 + g * 7152 + b * 722) / 10000).coerceIn(0, 255)
                dest[i] = gray.toByte()
            }
        }
    }

    private fun writeCompressedLine(
        bos: BufferedOutputStream,
        line: ByteArray,
        widthPx: Int,
        bpp: Int,
        repeatCount: Int,
        buf: ByteArrayOutputStream
    ) {
        buf.reset()
        // 1 Byte: Zeilen-Wiederholungszähler (0 = 1x, 255 = 256x)
        buf.write((repeatCount - 1) and 0xFF)

        var i = 0
        while (i < widthPx) {
            var runLen = 1
            while (i + runLen < widthPx && runLen < 128 && pixelsEqual(line, i, i + runLen, bpp)) {
                runLen++
            }
            if (runLen >= 2) {
                buf.write(runLen - 1) // 1..127 -> 2..128 Wiederholungen
                buf.write(line, i * bpp, bpp)
                i += runLen
            } else {
                val litStart = i
                var litCount = 1
                i++
                while (i < widthPx && litCount < 129) {
                    if (i + 1 < widthPx && pixelsEqual(line, i, i + 1, bpp)) {
                        break
                    }
                    litCount++
                    i++
                }
                if (litCount == 1) {
                    buf.write(0) // 1 einzelnes Pixel
                    buf.write(line, litStart * bpp, bpp)
                } else {
                    buf.write(257 - litCount) // 128..255 -> 129..2 Literal-Pixel
                    buf.write(line, litStart * bpp, litCount * bpp)
                }
            }
        }
        buf.writeTo(bos)
    }

    private fun pixelsEqual(line: ByteArray, p1: Int, p2: Int, bpp: Int): Boolean {
        val o1 = p1 * bpp
        val o2 = p2 * bpp
        if (bpp == 1) return line[o1] == line[o2]
        return line[o1] == line[o2] && line[o1 + 1] == line[o2 + 1] && line[o1 + 2] == line[o2 + 2]
    }

    /**
     * Erzeugt den exakt 1796 Bytes großen PWG-Raster-Seitenheader (Big Endian, PWG 5102.4).
     */
    private fun buildPwgPageHeader(
        widthPx: Int,
        heightPx: Int,
        dpi: Int,
        useColorSrgb: Boolean,
        totalPages: Int
    ): ByteArray {
        val buf = ByteBuffer.allocate(1796).order(ByteOrder.BIG_ENDIAN)

        // 0..63: MediaClass = "PwgRaster"
        putAsciiFixed(buf, 0, "PwgRaster", 64)
        // 276..283: HWResolution[2]
        buf.putInt(276, dpi)
        buf.putInt(280, dpi)
        // 340..343: NumCopies
        buf.putInt(340, 1)
        // 352..359: PageSize[2] in Points (A4)
        buf.putInt(352, A4_WIDTH_PT)
        buf.putInt(356, A4_HEIGHT_PT)
        // 372..379: Width, Height in Pixeln
        buf.putInt(372, widthPx)
        buf.putInt(376, heightPx)
        // 384..403: Farbtiefe & Farbraum
        val bpp = if (useColorSrgb) 3 else 1
        buf.putInt(384, 8) // BitsPerColor
        buf.putInt(388, bpp * 8) // BitsPerPixel (24 oder 8)
        buf.putInt(392, widthPx * bpp) // BytesPerLine
        buf.putInt(396, 0) // ColorOrder = Chunky
        buf.putInt(400, if (useColorSrgb) 19 else 18) // ColorSpace: 19=sRGB, 18=sGray
        // 420..423: NumColors
        buf.putInt(420, bpp)
        // 452..487: PWG Integer-Felder
        buf.putInt(452, totalPages) // TotalPageCount
        buf.putInt(456, 1) // CrossFeedTransform = Normal
        buf.putInt(460, 1) // FeedTransform = Normal
        buf.putInt(480, 0x00FFFFFF) // AlternatePrimary = Weiß
        buf.putInt(484, 4) // PrintQuality = Normal
        // 1732..1795: PageSizeName
        putAsciiFixed(buf, 1732, "iso_a4_210x297mm", 64)

        return buf.array()
    }

    private fun putAsciiFixed(buf: ByteBuffer, offset: Int, text: String, maxLen: Int) {
        val bytes = text.toByteArray(StandardCharsets.US_ASCII)
        val len = bytes.size.coerceAtMost(maxLen - 1)
        for (i in 0 until len) {
            buf.put(offset + i, bytes[i])
        }
    }
}
