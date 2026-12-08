package com.omahelfer.app.scans

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Erstellt druckfertige, mehrseitige A4-PDFs sowohl für Rezepte als auch für handschriftliche Texte.
 */
class DocumentPdfGenerator(private val context: Context) {

    companion object {
        private const val PAGE_WIDTH = 595 // A4 in pt (72 dpi)
        private const val PAGE_HEIGHT = 842
        private const val MARGIN_X = 48f
        private const val MARGIN_TOP = 46f
        private const val MARGIN_BOTTOM = 52f
        private const val CONTENT_WIDTH = (PAGE_WIDTH - MARGIN_X * 2).toInt()
        private const val MAX_PAGE_CONTENT_HEIGHT = PAGE_HEIGHT - MARGIN_TOP - MARGIN_BOTTOM
    }

    fun generatePdf(doc: ParsedScanDocument): File {
        val outputDir = File(context.filesDir, "scans")
        if (!outputDir.exists()) outputDir.mkdirs()

        val datePrefix = SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date())
        val safeTitle = sanitizeFileName(doc.title, doc.mode.filePrefix)
        val outFile = File(
            outputDir,
            "${datePrefix}_${doc.mode.filePrefix}_${safeTitle}_${System.currentTimeMillis() % 10000}.pdf"
        )

        val pdf = PdfDocument()
        try {
            when (doc) {
                is ParsedScanDocument.Recipe -> renderRecipe(pdf, doc)
                is ParsedScanDocument.Handwriting -> renderHandwriting(pdf, doc)
            }
            FileOutputStream(outFile).use { fos ->
                pdf.writeTo(fos)
            }
        } finally {
            pdf.close()
        }
        return outFile
    }

    private fun renderRecipe(pdf: PdfDocument, recipe: ParsedScanDocument.Recipe) {
        val writer = PageWriter(pdf, recipe.title, Color.rgb(30, 95, 92))
        writer.drawTopAccentBar()
        writer.drawTitle(recipe.title)

        if (recipe.subtitle.isNotBlank()) {
            writer.drawSubtitle(recipe.subtitle)
        }

        val metaParts = mutableListOf<String>()
        if (recipe.servings.isNotBlank()) metaParts.add("Menge / Portionen: ${recipe.servings}")
        if (recipe.duration.isNotBlank()) metaParts.add("Zeit: ${recipe.duration}")
        if (metaParts.isNotEmpty()) {
            writer.drawMetaBox(metaParts.joinToString("     |     "))
        } else {
            writer.drawDivider()
        }

        if (recipe.ingredientGroups.isNotEmpty()) {
            writer.drawSectionHeader("Zutaten")
            for (group in recipe.ingredientGroups) {
                if (group.groupTitle.isNotBlank()) {
                    writer.drawSubHeading(group.groupTitle)
                }
                for (item in group.items) {
                    writer.drawBulletItem(item)
                }
                writer.addSpace(6f)
            }
            writer.addSpace(8f)
        }

        if (recipe.steps.isNotEmpty()) {
            writer.drawSectionHeader("Zubereitung")
            recipe.steps.forEachIndexed { idx, step ->
                writer.drawNumberedItem(idx + 1, step)
            }
            writer.addSpace(6f)
        }

        if (recipe.tips.isNotEmpty()) {
            writer.drawCalloutBox("Hinweise & Tipps", recipe.tips)
        }

        writer.finish()
    }

    private fun renderHandwriting(pdf: PdfDocument, doc: ParsedScanDocument.Handwriting) {
        val writer = PageWriter(pdf, doc.title, Color.rgb(37, 83, 122))
        writer.drawTopAccentBar()
        writer.drawTitle(doc.title)

        if (doc.dateOrContext.isNotBlank()) {
            writer.drawMetaBox(doc.dateOrContext)
        } else {
            writer.drawDivider()
        }

        for (section in doc.sections) {
            if (section.heading.isNotBlank()) {
                writer.drawSectionHeader(section.heading)
            }
            for (paragraph in section.paragraphs) {
                writer.drawParagraph(paragraph)
            }
            if (section.bullets.isNotEmpty()) {
                for (bullet in section.bullets) {
                    writer.drawBulletItem(bullet)
                }
                writer.addSpace(8f)
            }
        }

        if (doc.notes.isNotEmpty()) {
            writer.addSpace(6f)
            writer.drawCalloutBox("Hinweise zur Abschrift", doc.notes)
        }

        writer.finish()
    }

    private class PageWriter(
        private val pdf: PdfDocument,
        private val docTitle: String,
        private val accentColor: Int
    ) {
        private val displayDate = SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY).format(Date())
        private val darkText = Color.rgb(28, 28, 30)
        private val mutedText = Color.rgb(96, 96, 102)
        private val boxBg = Color.rgb(244, 245, 243)
        private val dividerColor = Color.rgb(214, 218, 216)

        private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = darkText
            textSize = 21f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedText
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
        }
        private val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = darkText
            textSize = 10.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        private val sectionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = 14f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val subHeadingPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = darkText
            textSize = 12f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = darkText
            textSize = 12f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        private val markerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = 12f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedText
            textSize = 9f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = dividerColor
            strokeWidth = 1f
        }
        private val accentBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.FILL
        }
        private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = boxBg
            style = Paint.Style.FILL
        }

        private var pageNumber = 1
        private var currentPage: PdfDocument.Page = startNewPage(pageNumber)
        private var canvas: Canvas = currentPage.canvas
        private var y = MARGIN_TOP

        private fun startNewPage(num: Int): PdfDocument.Page {
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, num).create()
            return pdf.startPage(pageInfo)
        }

        private fun drawFooter() {
            val footerY = PAGE_HEIGHT - 28f
            canvas.drawLine(MARGIN_X, footerY - 12f, PAGE_WIDTH - MARGIN_X, footerY - 12f, linePaint)
            val shortTitle = if (docTitle.length > 50) docTitle.take(47) + "..." else docTitle
            canvas.drawText("$shortTitle  •  $displayDate", MARGIN_X, footerY, footerPaint)
            val pageText = "Seite $pageNumber"
            val pageTextWidth = footerPaint.measureText(pageText)
            canvas.drawText(pageText, PAGE_WIDTH - MARGIN_X - pageTextWidth, footerY, footerPaint)
        }

        private fun nextPage() {
            drawFooter()
            pdf.finishPage(currentPage)
            pageNumber++
            currentPage = startNewPage(pageNumber)
            canvas = currentPage.canvas
            y = MARGIN_TOP
        }

        private fun ensureSpace(neededHeight: Float) {
            if (y + neededHeight > PAGE_HEIGHT - MARGIN_BOTTOM && y > MARGIN_TOP + 1f) {
                nextPage()
            }
        }

        private fun buildLayout(
            text: String,
            paint: TextPaint,
            width: Int,
            lineSpacingMult: Float = 1.22f
        ): StaticLayout {
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(10))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, lineSpacingMult)
                .setIncludePad(false)
                .build()
        }

        private fun drawLayoutDirect(layout: StaticLayout, x: Float) {
            canvas.save()
            canvas.translate(x, y)
            layout.draw(canvas)
            canvas.restore()
            y += layout.height
        }

        fun addSpace(pt: Float) {
            y += pt
        }

        fun drawTopAccentBar() {
            canvas.drawRect(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + 4f, accentBarPaint)
            y += 16f
        }

        fun drawTitle(title: String) {
            val layout = buildLayout(title, titlePaint, CONTENT_WIDTH, 1.15f)
            ensureSpace(layout.height.toFloat())
            drawLayoutDirect(layout, MARGIN_X)
            y += 4f
        }

        fun drawSubtitle(subtitle: String) {
            val layout = buildLayout(subtitle, subtitlePaint, CONTENT_WIDTH, 1.15f)
            ensureSpace(layout.height.toFloat())
            drawLayoutDirect(layout, MARGIN_X)
            y += 6f
        }

        fun drawMetaBox(text: String) {
            y += 6f
            val layout = buildLayout(text, metaPaint, CONTENT_WIDTH - 24, 1.18f)
            val boxHeight = layout.height + 16f
            ensureSpace(boxHeight + 8f)
            val rect = RectF(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + boxHeight)
            canvas.drawRoundRect(rect, 6f, 6f, boxPaint)
            canvas.save()
            canvas.translate(MARGIN_X + 12f, y + 8f)
            layout.draw(canvas)
            canvas.restore()
            y += boxHeight + 14f
        }

        fun drawDivider() {
            y += 10f
            canvas.drawLine(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y, linePaint)
            y += 14f
        }

        fun drawSectionHeader(title: String) {
            ensureSpace(46f)
            val layout = buildLayout(title, sectionPaint, CONTENT_WIDTH, 1.15f)
            drawLayoutDirect(layout, MARGIN_X)
            y += 3f
            canvas.drawLine(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y, linePaint)
            y += 11f
        }

        fun drawSubHeading(title: String) {
            val layout = buildLayout(title, subHeadingPaint, CONTENT_WIDTH, 1.15f)
            ensureSpace(layout.height + 24f)
            drawLayoutDirect(layout, MARGIN_X)
            y += 4f
        }

        /**
         * Zeichnet Absätze beliebiger Länge sicher über Seitengrenzen hinweg (auch bei sehr langen Briefen).
         */
        fun drawParagraph(text: String) {
            val layout = buildLayout(text, bodyPaint, CONTENT_WIDTH, 1.32f)
            if (layout.height <= MAX_PAGE_CONTENT_HEIGHT) {
                ensureSpace(layout.height.toFloat())
                drawLayoutDirect(layout, MARGIN_X)
            } else {
                for (lineIdx in 0 until layout.lineCount) {
                    val lineStart = layout.getLineStart(lineIdx)
                    val lineEnd = layout.getLineEnd(lineIdx)
                    val lineText = text.substring(lineStart, lineEnd).trimEnd('\n')
                    val lineHeight = (layout.getLineBottom(lineIdx) - layout.getLineTop(lineIdx)).toFloat()
                    ensureSpace(lineHeight + 2f)
                    val baseline = -bodyPaint.ascent()
                    canvas.drawText(lineText, MARGIN_X, y + baseline, bodyPaint)
                    y += lineHeight
                }
            }
            y += 10f
        }

        fun drawBulletItem(text: String) {
            val indent = 16f
            val layout = buildLayout(text, bodyPaint, (CONTENT_WIDTH - indent).toInt(), 1.22f)
            ensureSpace(layout.height + 5f)
            canvas.drawText("•", MARGIN_X + 3f, y + 13f, markerPaint)
            drawLayoutDirect(layout, MARGIN_X + indent)
            y += 4f
        }

        fun drawNumberedItem(number: Int, text: String) {
            val numWidth = 26f
            val layout = buildLayout(text, bodyPaint, (CONTENT_WIDTH - numWidth).toInt(), 1.25f)
            ensureSpace(layout.height + 10f)
            canvas.drawText("$number.", MARGIN_X, y + 13f, markerPaint)
            drawLayoutDirect(layout, MARGIN_X + numWidth)
            y += 9f
        }

        fun drawCalloutBox(header: String, items: List<String>) {
            val tipText = items.joinToString("\n") { "•  $it" }
            val tipLayout = buildLayout(tipText, bodyPaint, CONTENT_WIDTH - 24, 1.2f)
            val headerHeight = 20f
            val boxHeight = headerHeight + tipLayout.height + 22f
            ensureSpace(boxHeight + 10f)

            val rect = RectF(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + boxHeight)
            canvas.drawRoundRect(rect, 6f, 6f, boxPaint)

            val tipHeaderLayout = buildLayout(header, subHeadingPaint, CONTENT_WIDTH - 24, 1.15f)
            canvas.save()
            canvas.translate(MARGIN_X + 12f, y + 10f)
            tipHeaderLayout.draw(canvas)
            canvas.restore()

            canvas.save()
            canvas.translate(MARGIN_X + 12f, y + 10f + headerHeight + 4f)
            tipLayout.draw(canvas)
            canvas.restore()

            y += boxHeight + 10f
        }

        fun finish() {
            drawFooter()
            pdf.finishPage(currentPage)
        }
    }

    private fun sanitizeFileName(title: String, fallback: String): String {
        val replaced = title
            .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
            .replace("Ä", "Ae").replace("Ö", "Oe").replace("Ü", "Ue")
            .replace(Regex("[^a-zA-Z0-9]+"), "_")
            .trim('_')
            .take(36)
        return replaced.ifBlank { fallback }
    }
}
