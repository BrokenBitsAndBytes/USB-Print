package com.github.brotherprint.pcl

import com.github.brotherprint.model.PaperSize
import com.github.brotherprint.model.PrintSettings
import com.github.brotherprint.renderer.MonochromePage
import java.io.ByteArrayOutputStream

object PclDriver {

    private const val ESC = "\u001B"
    private const val FF = "\u000C"
    private const val UEL = "\u001B%-12345X"

    /**
     * Creates the PJL & PCL job initialization header with duplexing and copies.
     */
    fun generateJobHeader(settings: PrintSettings): ByteArray {
        val paperCode = when (settings.paperSize) {
            PaperSize.LETTER -> 2
            PaperSize.LEGAL -> 3
            PaperSize.A4 -> 26
        }

        val header = buildString {
            append(UEL)
            append("@PJL\r\n")
            append("@PJL SET COPIES = ${settings.copies}\r\n")
            append("@PJL ENTER LANGUAGE = PCL\r\n")
            append("${ESC}E")                              // PCL Reset
            append("${ESC}&l${paperCode}A")                 // Set Paper Size
            append("${ESC}&l0O")                            // Portrait physical feed
            append("${ESC}&l0E")                            // Top margin = 0 lines
            append("${ESC}&l${settings.duplex.pclCode}S")   // Duplex Mode: 0=Simplex, 1=Long Edge, 2=Short Edge
            append("${ESC}&l${settings.copies}X")           // PCL Copies
            append("${ESC}*t${settings.resolution.dpi}R")   // Graphics DPI (300 or 600)
        }
        return header.toByteArray(Charsets.US_ASCII)
    }

    /**
     * Converts a single MonochromePage into a PCL raster graphics block and form feed.
     */
    fun generatePageRaster(page: MonochromePage): ByteArray {
        val stream = ByteArrayOutputStream()
        val height = page.heightPx
        val stride = page.rowStrideBytes
        val data = page.data

        // Move cursor to (0,0) and start raster graphics
        val startRaster = "${ESC}*p0x0Y${ESC}*r1A".toByteArray(Charsets.US_ASCII)
        stream.write(startRaster)

        // Command prefix for transferring each horizontal row
        val rowHeader = "${ESC}*b${stride}W".toByteArray(Charsets.US_ASCII)

        for (y in 0 until height) {
            val rowOffset = y * stride
            stream.write(rowHeader)
            stream.write(data, rowOffset, stride)
        }

        // End raster graphics and eject the page
        val endRasterAndEject = "${ESC}*rB$FF".toByteArray(Charsets.US_ASCII)
        stream.write(endRasterAndEject)

        return stream.toByteArray()
    }

    /**
     * Creates the final reset and Universal Exit Language sequence to release the printer.
     */
    fun generateJobFooter(): ByteArray {
        val footer = buildString {
            append("${ESC}E") // Reset
            append(UEL)       // Universal Exit Language
        }
        return footer.toByteArray(Charsets.US_ASCII)
    }
}
