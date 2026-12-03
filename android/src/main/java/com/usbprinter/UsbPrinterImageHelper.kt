package com.usbprinter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbDevice
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

object UsbPrinterImageHelper {
    private const val TAG = "UsbPrinterImageHelper"
    private const val HTTP_CONNECT_TIMEOUT_MS = 10_000
    private const val HTTP_READ_TIMEOUT_MS = 15_000
    // Limite de 10 MB para evitar downloads gigantes ou OOM em terminais POS
    private const val MAX_IMAGE_DOWNLOAD_BYTES = 10 * 1024 * 1024

    private fun stripBase64DataUriPrefix(raw: String): String {
        val trimmed = raw.trim()
        val commaIndex = trimmed.indexOf(',')
        return if (trimmed.startsWith("data:", ignoreCase = true) && commaIndex != -1) {
            trimmed.substring(commaIndex + 1)
        } else {
            trimmed
        }
    }

    private fun resolveTargetWidthPx(pageWidthMm: Int?): Int {
        return if (pageWidthMm != null && pageWidthMm > 0) {
            UtilsImage.pageWidthMmToDots(pageWidthMm)
        } else {
            UtilsImage.DEFAULT_MAX_WIDTH_PX
        }
    }

    /**
     * Calcula uma potência de 2 para `BitmapFactory.Options.inSampleSize` de forma a evitar
     * decodificar fotos de alta resolução (ex: 4000x3000) em tamanho real na RAM antes de
     * reduzir para a largura da impressora térmica (384px ou 576px).
     */
    private fun calculateInSampleSize(srcWidth: Int, targetWidth: Int): Int {
        var inSampleSize = 1
        if (srcWidth > targetWidth && targetWidth > 0) {
            while ((srcWidth / (inSampleSize * 2)) >= targetWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun decodeBytesSafely(imageBytes: ByteArray, pageWidthMm: Int?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null
        }

        val targetWidth = resolveTargetWidthPx(pageWidthMm)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, targetWidth)
        }
        return BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, decodeOpts)
    }

    private fun readStreamWithLimit(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                return null
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun scaleBitmapForPrinter(bitmap: Bitmap, pageWidthMm: Int?): Bitmap {
        val targetWidth = when {
            pageWidthMm != null && pageWidthMm > 0 -> UtilsImage.pageWidthMmToDots(pageWidthMm)
            bitmap.width > UtilsImage.DEFAULT_MAX_WIDTH_PX -> UtilsImage.DEFAULT_MAX_WIDTH_PX
            else -> return bitmap
        }
        if (bitmap.width == targetWidth || bitmap.width <= 0) return bitmap
        val aspect = bitmap.height.toFloat() / bitmap.width.toFloat()
        val newHeight = (targetWidth * aspect).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetWidth, newHeight, true)
    }

    /**
     * Imprime uma imagem a partir de um base64 PNG/JPG (aceita com ou sem prefixo data:image/...;base64,).
     */
    fun printImageBase64(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        var decoded: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val base64Raw = options.optString("base64Image") ?: ""
            if (base64Raw.isBlank()) {
                return UsbConnectionHelper.createErrorResponse("Imagem base64 vazia.")
            }
            val align = options.optString("align")
            val pageWidthMm = options.optInt("pageWidth")
            val cleanBase64 = stripBase64DataUriPrefix(base64Raw)
            val imageBytes = Base64.decode(cleanBase64, Base64.DEFAULT)
            decoded = decodeBytesSafely(imageBytes, pageWidthMm)
            if (decoded == null) {
                return UsbConnectionHelper.createErrorResponse("Não foi possível decodificar a imagem base64.")
            }
            scaled = scaleBitmapForPrinter(decoded, pageWidthMm)
            printBitmap(context, options, scaled, device, align)
        } catch (t: Throwable) {
            Logger.logError(context, TAG, "Erro ao decodificar imagem base64", t)
            UsbConnectionHelper.createErrorResponse("Erro ao decodificar imagem base64: ${t.localizedMessage ?: t.javaClass.simpleName}")
        } finally {
            if (scaled != null && scaled !== decoded && !scaled.isRecycled) {
                scaled.recycle()
            }
            if (decoded != null && !decoded.isRecycled) {
                decoded.recycle()
            }
        }
    }

    /**
     * Imprime uma imagem a partir de uma URI (http://, https://, content://, file:// ou caminho local).
     */
    fun printImageUri(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        var decoded: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val imageUri = options.optString("imageUri")?.trim() ?: ""
            if (imageUri.isBlank()) {
                return UsbConnectionHelper.createErrorResponse("URI da imagem vazia.")
            }
            val align = options.optString("align")
            val pageWidthMm = options.optInt("pageWidth")

            val imageBytes: ByteArray? = when {
                imageUri.startsWith("https://", ignoreCase = true) ||
                    imageUri.startsWith("http://", ignoreCase = true) -> {
                    val url = URL(imageUri)
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = HTTP_CONNECT_TIMEOUT_MS
                        readTimeout = HTTP_READ_TIMEOUT_MS
                        instanceFollowRedirects = true
                    }
                    try {
                        conn.connect()
                        val code = conn.responseCode
                        if (code !in 200..299) {
                            return UsbConnectionHelper.createErrorResponse("Erro HTTP $code ao baixar imagem.")
                        }
                        if (conn.contentLengthLong > MAX_IMAGE_DOWNLOAD_BYTES) {
                            return UsbConnectionHelper.createErrorResponse("Imagem excede o tamanho máximo permitido de 10 MB.")
                        }
                        conn.inputStream.use { stream ->
                            readStreamWithLimit(stream, MAX_IMAGE_DOWNLOAD_BYTES)
                                ?: return UsbConnectionHelper.createErrorResponse("Imagem excede o tamanho máximo permitido de 10 MB.")
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
                imageUri.startsWith("/") -> {
                    val file = File(imageUri)
                    if (!file.exists()) {
                        return UsbConnectionHelper.createErrorResponse("Arquivo de imagem não encontrado.")
                    }
                    if (file.length() > MAX_IMAGE_DOWNLOAD_BYTES) {
                        return UsbConnectionHelper.createErrorResponse("Imagem excede o tamanho máximo permitido de 10 MB.")
                    }
                    file.readBytes()
                }
                else -> {
                    val uri = Uri.parse(imageUri)
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        readStreamWithLimit(stream, MAX_IMAGE_DOWNLOAD_BYTES)
                            ?: return UsbConnectionHelper.createErrorResponse("Imagem excede o tamanho máximo permitido de 10 MB.")
                    }
                }
            }

            if (imageBytes == null || imageBytes.isEmpty()) {
                return UsbConnectionHelper.createErrorResponse("Não foi possível carregar a imagem da URI.")
            }

            decoded = decodeBytesSafely(imageBytes, pageWidthMm)
            if (decoded == null) {
                return UsbConnectionHelper.createErrorResponse("Não foi possível decodificar a imagem da URI.")
            }

            scaled = scaleBitmapForPrinter(decoded, pageWidthMm)
            printBitmap(context, options, scaled, device, align)
        } catch (t: Throwable) {
            Logger.logError(context, TAG, "Erro ao carregar imagem da URI", t)
            UsbConnectionHelper.createErrorResponse("Erro ao carregar imagem da URI: ${t.localizedMessage ?: t.javaClass.simpleName}")
        } finally {
            if (scaled != null && scaled !== decoded && !scaled.isRecycled) {
                scaled.recycle()
            }
            if (decoded != null && !decoded.isRecycled) {
                decoded.recycle()
            }
        }
    }

    /**
     * Converte o Bitmap para comandos ESC/POS raster (`GS v 0`) e envia para a impressora.
     */
    fun printBitmap(
        context: Context,
        options: ReadableMap,
        bitmap: Bitmap?,
        device: UsbDevice,
        align: String? = null
    ): WritableMap {
        if (bitmap == null || bitmap.isRecycled) {
            return UsbConnectionHelper.createErrorResponse("Bitmap inválido ou nulo.")
        }

        val engine = options.optString("engine") ?: "custom"
        if (engine == "dantsu") {
            return DantSuEngine.printBitmap(context, options, device, bitmap, align)
        }

        return try {
            val commands = ByteArrayOutputStream()

            // Configuração de alinhamento
            val alignCommands = when (align) {
                "center" -> byteArrayOf(0x1B, 0x61, 0x01)
                "right" -> byteArrayOf(0x1B, 0x61, 0x02)
                else -> byteArrayOf(0x1B, 0x61, 0x00)
            }
            commands.write(alignCommands)

            Log.d(TAG, "Compiling image ${bitmap.width}x${bitmap.height} into ESC/POS GS v 0 raster commands")
            val rasterPayload = UtilsImage.bitmapToRasterEscPos(bitmap)
            commands.write(rasterPayload)

            // Restaura alinhamento à esquerda, espaçamento padrão (ESC 2) e avança linha
            commands.write(byteArrayOf(0x1B, 0x61, 0x00, 0x1B, 0x32, 0x0A))

            val payload = commands.toByteArray()
            Log.d(TAG, "Sending compiled image commands of size ${payload.size} bytes")
            val success = UsbConnectionHelper.sendWithPooledConnection(
                context,
                device,
                payload,
                sendInit = true
            )

            if (success) {
                UsbConnectionHelper.createSuccessResponse("Imagem impressa com sucesso.")
            } else {
                UsbConnectionHelper.createErrorResponse("Falha ao conectar ou enviar os dados da imagem.")
            }
        } catch (t: Throwable) {
            Logger.logError(context, TAG, "Error printing image", t)
            UsbConnectionHelper.createErrorResponse("Erro ao imprimir imagem: ${t.localizedMessage ?: t.javaClass.simpleName}")
        }
    }
}
