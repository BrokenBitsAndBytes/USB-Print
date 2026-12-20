package com.github.brotherprint.renderer

import android.graphics.Matrix
import com.github.brotherprint.model.PageOrientation
import com.github.brotherprint.model.PrintSettings
import com.github.brotherprint.model.ScalePolicy
import kotlin.math.max
import kotlin.math.min

data class PageLayout(
    val canvasWidthPx: Int,
    val canvasHeightPx: Int,
    val transformMatrix: Matrix,
    val rotated: Boolean
)

object PageGeometry {

    /**
     * Calculates the target canvas pixel size and transformation Matrix
     * to draw a source document page onto physical paper.
     */
    fun calculateLayout(
        sourceWidthPt: Float,
        sourceHeightPt: Float,
        settings: PrintSettings
    ): PageLayout {
        val dpi = settings.resolution.dpi

        // The HL-5340D paper tray feeds short-edge first (Portrait physical orientation)
        val paperWidthPx = (settings.paperSize.widthInches * dpi).toInt()
        val paperHeightPx = (settings.paperSize.heightInches * dpi).toInt()

        val sourceIsLandscape = sourceWidthPt > sourceHeightPt

        // Determine if rotation is needed to align document with physical sheet
        val shouldRotate = when (settings.orientation) {
            PageOrientation.AUTO -> sourceIsLandscape
            PageOrientation.LANDSCAPE -> true
            PageOrientation.PORTRAIT -> false
        }

        // Calculate source dimensions after applying any rotation
        val effectiveSourceW = if (shouldRotate) sourceHeightPt else sourceWidthPt
        val effectiveSourceH = if (shouldRotate) sourceWidthPt else sourceHeightPt

        // Calculate scaling factor
        val scaleX = paperWidthPx.toFloat() / effectiveSourceW
        val scaleY = paperHeightPx.toFloat() / effectiveSourceH

        val scale = when (settings.scalePolicy) {
            ScalePolicy.FIT_PAGE -> min(scaleX, scaleY)
            ScalePolicy.FILL_PAGE -> max(scaleX, scaleY)
            ScalePolicy.ACTUAL_SIZE -> dpi / 72.0f // 72 pt = 1 inch
        }

        // Center the scaled content onto the physical page canvas
        val finalContentW = effectiveSourceW * scale
        val finalContentH = effectiveSourceH * scale
        val dx = (paperWidthPx - finalContentW) / 2.0f
        val dy = (paperHeightPx - finalContentH) / 2.0f

        val matrix = Matrix().apply {
            if (shouldRotate) {
                // Rotate 90 degrees clockwise and translate back into positive coordinate space
                postRotate(90.0f)
                postTranslate(sourceHeightPt, 0.0f)
            }
            postScale(scale, scale)
            postTranslate(dx, dy)
        }

        return PageLayout(
            canvasWidthPx = paperWidthPx,
            canvasHeightPx = paperHeightPx,
            transformMatrix = matrix,
            rotated = shouldRotate
        )
    }
}
