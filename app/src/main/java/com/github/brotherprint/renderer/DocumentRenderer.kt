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
import com.github.brotherprint.model.PrintResolution
import com.github.brotherprint.model.PrintSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object DocumentRenderer {

    /**
     * Retrieves the total page count of a PDF from a local File.
     */
    suspend fun getPdfPageCount(file: File): Int = withContext(Dispatchers.IO) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                renderer.pageCount
            }
        }
    }

    /**
     * Renders a single PDF page into a Bitmap.
     * Uses 150 DPI for snappy on-screen preview if previewMode is true.
     */
    suspend fun renderPdfPage(
        file: File,
        pageIndex: Int,
        settings: PrintSettings,
        previewMode: Boolean = false
    ): Bitmap = withContext(Dispatchers.IO) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val safeIndex = pageIndex.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
                val page = renderer.openPage(safeIndex)
                try {
                    val effectiveSettings = if (previewMode) {
                        settings.copy(resolution = PrintResolution.DPI_300)
                    } else {
                        settings
                    }

                    val layout = PageGeometry.calculateLayout(
                        sourceWidthPt = page.width.toFloat(),
                        sourceHeightPt = page.height.toFloat(),
                        settings = effectiveSettings
                    )

                    val bitmap = Bitmap.createBitmap(
                        layout.canvasWidthPx,
                        layout.canvasHeightPx,
                        Bitmap.Config.ARGB_8888
                    )

                    val canvas = Canvas(bitmap)
                    canvas.drawColor(Color.WHITE)

                    page.render(
                        bitmap,
                        null,
                        layout.transformMatrix,
                        PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                    )
                    bitmap
                } finally {
                    page.close()
                }
            }
        }
    }

    /**
     * Converts raw text into paginated Bitmaps.
     */
    suspend fun renderTextToPages(
        text: String,
        settings: PrintSettings
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        val dpi = settings.resolution.dpi
        val paperWidthPx = (settings.paperSize.widthInches * dpi).toInt()
        val paperHeightPx = (settings.paperSize.heightInches * dpi).toInt()

        val marginPx = (0.5f * dpi).toInt()
        val printableWidth = paperWidthPx - (marginPx * 2)
        val printableHeight = paperHeightPx - (marginPx * 2)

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
