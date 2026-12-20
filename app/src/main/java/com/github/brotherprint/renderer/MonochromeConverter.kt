package com.github.brotherprint.renderer

import android.graphics.Bitmap
import kotlin.math.roundToInt

data class MonochromePage(
    val widthPx: Int,
    val heightPx: Int,
    val rowStrideBytes: Int,
    val data: ByteArray
)

object MonochromeConverter {

    /**
     * Converts a 32-bit ARGB Bitmap into a packed 1-bit monochrome byte array.
     * Each byte represents 8 horizontal pixels: 1 = black dot, 0 = white space.
     * Uses Floyd-Steinberg error diffusion for smooth gradients and crisp text.
     */
    fun toMonochrome1Bit(bitmap: Bitmap): MonochromePage {
        val width = bitmap.width
        val height = bitmap.height
        val rowStride = (width + 7) / 8
        val output = ByteArray(rowStride * height)

        val pixels = IntArray(width)
        var currentRowError = FloatArray(width)
        var nextRowError = FloatArray(width)

        for (y in 0 until height) {
            bitmap.getPixels(pixels, 0, width, 0, y, width, 1)

            for (x in 0 until width) {
                val pixel = pixels[x]
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF

                // Standard luminance formula
                val luminance = (0.299f * r + 0.587f * g + 0.114f * b) + currentRowError[x]

                val isBlack = luminance < 128.0f
                val quantized = if (isBlack) 0.0f else 255.0f
                val error = luminance - quantized

                if (isBlack) {
                    val byteIndex = y * rowStride + (x shr 3)
                    val bitMask = (0x80 ushr (x and 7))
                    output[byteIndex] = (output[byteIndex].toInt() or bitMask).toByte()
                }

                // Distribute Floyd-Steinberg error
                if (x + 1 < width) {
                    currentRowError[x + 1] += error * (7.0f / 16.0f)
                }
                if (y + 1 < height) {
                    if (x > 0) {
                        nextRowError[x - 1] += error * (3.0f / 16.0f)
                    }
                    nextRowError[x] += error * (5.0f / 16.0f)
                    if (x + 1 < width) {
                        nextRowError[x + 1] += error * (1.0f / 16.0f)
                    }
                }
            }

            // Slide error buffers down one row
            val temp = currentRowError
            currentRowError = nextRowError
            nextRowError = temp
            nextRowError.fill(0.0f)
        }

        return MonochromePage(
            widthPx = width,
            heightPx = height,
            rowStrideBytes = rowStride,
            data = output
        )
    }
}
