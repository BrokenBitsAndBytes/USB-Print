package com.github.brotherprint.renderer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.github.brotherprint.model.PrintSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DocumentRenderer {

    /**
     * Retrieves the total page count of a PDF file.
     */
    suspend fun getPdfPageCount(pfd: ParcelFileDescriptor): Int = withContext(Dispatchers.IO) {
        PdfRenderer(pfd).use { renderer ->
            renderer.pageCount
        }
    }

    /**
     * Renders a single PDF page into a high-res Bitmap transformed for physical paper.
     */
    suspend fun renderPdfPage(
        pfd: ParcelFileDescriptor,
        pageIndex: Int,
        settings: PrintSettings
    ): Bitmap = withContext(Dispatchers.IO) {
        PdfRenderer(pfd).use { renderer ->
            val page = renderer.openPage(pageIndex)
            try {
                val layout = PageGeometry.calculateLayout(
                    sourceWidthPt = page.width.toFloat(),
                    sourceHeightPt = page.height.toFloat(),
                    settings = settings
                )

                val bitmap = Bitmap.createBitmap(
                    layout.canvasWidthPx,
                    layout.canvasHeightPx,
                    Bitmap.Config.ARGB_8888
                )

                // Fill with white background
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)

                // Render page content through transformation matrix
                page.render(bitmap, null, layout.transformMatrix, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                bitmap
            } finally {
                page.close()
            }
        }
    }

    /**
     * Converts a raw plain text string into paginated Bitmaps ready for printing.
     */
    suspend fun renderTextToPages(
        text: String,
        settings: PrintSettings
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        val dpi = settings.resolution.dpi
        val paperWidthPx = (settings.paperSize.widthInches * dpi).toInt()
        val paperHeightPx = (settings.paperSize.heightInches * dpi).toInt()

        // 0.5-inch margins
        val marginPx = (0.5f * dpi).toInt()
        val printableWidth = paperWidthPx - (marginPx * 2)
        val printableHeight = paperHeightPx - (marginPx * 2)

        // 12pt monospace font
        val fontSizePx = (12.0f * (dpi / 72.0f))
        val textPaint = TextPaint().apply {
            isAntiAlias = true
            textSize = fontSizePx
            typeface = Typeface.MONOSPACE
            color = Color.BLACK
        }

        val staticLayout = StaticLayout.Builder.obtain(
            text, 0, text.length, textPaint, printableWidth
        ).setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0.0f, 1.2f)
            .setIncludePad(false)
            .build()

        val pages = mutableListOf<Bitmap>()
        val totalLines = staticLayout.lineCount
        var currentLine = 0

        while (currentLine < totalLines) {
            val bitmap = Bitmap.createBitmap(paperWidthPx, paperHeightPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)

            val startY = staticLayout.getLineTop(currentLine)
            var endLine = currentLine

            while (endLine < totalLines && (staticLayout.getLineBottom(endLine) - startY) <= printableHeight) {
                endLine++
            }

            canvas.save()
            canvas.translate(marginPx.toFloat(), (marginPx - startY).toFloat())
            // Clip region to one page of text
            canvas.clipRect(0, startY, printableWidth, startY + printableHeight)
            staticLayout.draw(canvas)
            canvas.restore()

            pages.add(bitmap)
            currentLine = maxOf(endLine, currentLine + 1)
        }

        if (pages.isEmpty()) {
            val emptyBitmap = Bitmap.createBitmap(paperWidthPx, paperHeightPx, Bitmap.Config.ARGB_8888)
            Canvas(emptyBitmap).drawColor(Color.WHITE)
            pages.add(emptyBitmap)
        }

        pages
    }
}
