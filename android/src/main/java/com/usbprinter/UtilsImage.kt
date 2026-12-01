package com.usbprinter

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream

object UtilsImage {
    const val DEFAULT_MAX_WIDTH_PX = 576
    private const val RASTER_STRIP_HEIGHT = 128

    /**
     * Converte largura de bobina/página em milímetros para largura imprimível em dots (203 DPI ≈ 8 dots/mm).
     * Bobinas comerciais têm margem física (~10mm no total):
     * - 58mm -> 48mm imprimíveis -> 384 dots
     * - 80mm -> 72mm imprimíveis -> 576 dots
     */
    fun pageWidthMmToDots(pageWidthMm: Int): Int {
        val rawDots = when (pageWidthMm) {
            58 -> 384
            80 -> 576
            else -> (pageWidthMm * 8).coerceIn(64, DEFAULT_MAX_WIDTH_PX)
        }
        // Alinha para múltiplo de 8 para compatibilidade perfeita com comandos raster
        return (rawDots / 8) * 8
    }

    fun getBitmapResized(image: Bitmap, decreaseSizeBy: Float, imageWidth: Int, imageHeight: Int): Bitmap {
        var imageWidthForResize = image.width
        var imageHeightForResize = image.height
        if (imageWidth > 0) {
            imageWidthForResize = imageWidth
        }
        if (imageHeight > 0) {
            imageHeightForResize = imageHeight
        }
        val targetW = (imageWidthForResize * decreaseSizeBy).toInt().coerceAtLeast(1)
        val targetH = (imageHeightForResize * decreaseSizeBy).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(image, targetW, targetH, true)
    }

    fun getRGB(bmpOriginal: Bitmap, col: Int, row: Int): Int {
        val pixel = bmpOriginal.getPixel(col, row)
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return Color.rgb(r, g, b)
    }

    fun resizeTheImageForPrinting(image: Bitmap, imageWidth: Int, imageHeight: Int): Bitmap {
        val width = image.width
        val height = image.height
        if (imageWidth > 0 || imageHeight > 0) {
            if (imageWidth == width && (imageHeight <= 0 || imageHeight == height)) {
                return image
            }
            return getBitmapResized(image, 1f, imageWidth, imageHeight)
        }
        if (width > DEFAULT_MAX_WIDTH_PX) {
            val decreaseSizeBy = DEFAULT_MAX_WIDTH_PX.toFloat() / width
            return getBitmapResized(image, decreaseSizeBy, 0, 0)
        }
        return image
    }

    /**
     * Decide se um pixel ARGB deve ser impresso (preto), compondo corretamente pixels
     * transparentes ou semitransparentes sobre fundo branco.
     */
    fun shouldPrintColor(col: Int): Boolean {
        val threshold = 128
        val a = (col ushr 24) and 0xFF
        if (a == 0) return false
        val r = (col ushr 16) and 0xFF
        val g = (col ushr 8) and 0xFF
        val b = col and 0xFF

        val finalR: Int
        val finalG: Int
        val finalB: Int
        if (a == 0xFF) {
            finalR = r
            finalG = g
            finalB = b
        } else {
            val invA = 255 - a
            finalR = (r * a + 255 * invA) / 255
            finalG = (g * a + 255 * invA) / 255
            finalB = (b * a + 255 * invA) / 255
        }

        val luminance = (0.299 * finalR + 0.587 * finalG + 0.114 * finalB).toInt()
        return luminance < threshold
    }

    /**
     * Converte o Bitmap em comandos ESC/POS raster (`GS v 0`), dividido em faixas horizontais
     * de até [stripHeight] linhas para não estourar a RAM de impressoras térmicas econômicas
     * e eliminar faixas/listras entre bandas presentes no modo `ESC *`.
     */
    fun bitmapToRasterEscPos(bitmap: Bitmap, stripHeight: Int = RASTER_STRIP_HEIGHT): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val widthBytes = (width + 7) / 8
        val flatPixels = IntArray(width * height)
        bitmap.getPixels(flatPixels, 0, width, 0, 0, width, height)

        val out = ByteArrayOutputStream(widthBytes * height + (height / stripHeight + 1) * 8)
        val xL = (widthBytes and 0xFF).toByte()
        val xH = ((widthBytes ushr 8) and 0xFF).toByte()

        var yStart = 0
        while (yStart < height) {
            val currentHeight = minOf(stripHeight, height - yStart)
            val yL = (currentHeight and 0xFF).toByte()
            val yH = ((currentHeight ushr 8) and 0xFF).toByte()

            // GS v 0 m xL xH yL yH (m = 0 -> modo normal)
            out.write(0x1D)
            out.write(0x76)
            out.write(0x30)
            out.write(0x00)
            out.write(xL.toInt() and 0xFF)
            out.write(xH.toInt() and 0xFF)
            out.write(yL.toInt() and 0xFF)
            out.write(yH.toInt() and 0xFF)

            val rowBytes = ByteArray(widthBytes)
            for (dy in 0 until currentHeight) {
                val rowOffset = (yStart + dy) * width
                java.util.Arrays.fill(rowBytes, 0)
                for (x in 0 until width) {
                    if (shouldPrintColor(flatPixels[rowOffset + x])) {
                        val byteIdx = x ushr 3
                        val bitMask = 0x80 ushr (x and 7)
                        rowBytes[byteIdx] = (rowBytes[byteIdx].toInt() or bitMask).toByte()
                    }
                }
                out.write(rowBytes)
            }

            yStart += currentHeight
        }

        return out.toByteArray()
    }

    fun recollectSlice(y: Int, x: Int, img: Array<IntArray>): ByteArray {
        val slices = ByteArray(3) { 0 }
        for ((i, yy) in (y until y + 24 step 8).withIndex()) {
            var slice = 0
            for (b in 0 until 8) {
                val yyy = yy + b
                if (yyy >= img.size) continue
                val col = img[yyy][x]
                if (shouldPrintColor(col)) {
                    slice = slice or (1 shl (7 - b))
                }
            }
            slices[i] = slice.toByte()
        }
        return slices
    }

    fun getPixelsSlow(image2: Bitmap, imageWidth: Int, imageHeight: Int): Array<IntArray> {
        val image = resizeTheImageForPrinting(image2, imageWidth, imageHeight)
        val width = image.width
        val height = image.height
        val result = Array(height) { IntArray(width) }
        val flatPixels = IntArray(width * height)
        image.getPixels(flatPixels, 0, width, 0, 0, width, height)
        for (row in 0 until height) {
            val offset = row * width
            for (col in 0 until width) {
                // Preserva o canal alpha original para transparências funcionarem corretamente
                result[row][col] = flatPixels[offset + col]
            }
        }
        return result
    }
}
