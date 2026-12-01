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
import java.net.HttpURLConnection
import java.net.URL

object UsbPrinterImageHelper {
    private const val TAG = "UsbPrinterImageHelper"
    private const val HTTP_CONNECT_TIMEOUT_MS = 10_000
    private const val HTTP_READ_TIMEOUT_MS = 15_000

    private fun stripBase64DataUriPrefix(raw: String): String {
        val trimmed = raw.trim()
        val commaIndex = trimmed.indexOf(',')
        return if (trimmed.startsWith("data:", ignoreCase = true) && commaIndex != -1) {
            trimmed.substring(commaIndex + 1)
        } else {
            trimmed
        }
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
            decoded = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
            if (decoded == null) {
                return UsbConnectionHelper.createErrorResponse("Não foi possível decodificar a imagem base64.")
            }
            scaled = scaleBitmapForPrinter(decoded, pageWidthMm)
            printBitmap(context, options, scaled, device, align)
        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao decodificar imagem base64", e)
            UsbConnectionHelper.createErrorResponse("Erro ao decodificar imagem base64: ${e.localizedMessage}")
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
     * Imprime uma imagem a partir de uma URI (http://, https://, content:// ou file://).
     */
    fun printImageUri(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        var decoded: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val imageUri = options.optString("imageUri") ?: ""
            if (imageUri.isBlank()) {
                return UsbConnectionHelper.createErrorResponse("URI da imagem vazia.")
            }
            val align = options.optString("align")
            val pageWidthMm = options.optInt("pageWidth")

            decoded = when {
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
                        conn.inputStream.use { stream ->
                            BitmapFactory.decodeStream(stream)
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
                else -> {
                    val uri = Uri.parse(imageUri)
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                }
            }

            if (decoded == null) {
                return UsbConnectionHelper.createErrorResponse("Não foi possível carregar a imagem da URI.")
            }

            scaled = scaleBitmapForPrinter(decoded, pageWidthMm)
            printBitmap(context, options, scaled, device, align)
        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao carregar imagem da URI", e)
            UsbConnectionHelper.createErrorResponse("Erro ao carregar imagem da URI: ${e.localizedMessage}")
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

        val connectionData = UsbConnectionHelper.establishPrinterConnection(context, device)
        if (connectionData == null) {
            Logger.logError(context, TAG, "Falha ao conectar com a impressora para imagem")
            return UsbConnectionHelper.createErrorResponse("Falha ao conectar com a impressora para imagem")
        }

        try {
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
            val success = UsbConnectionHelper.sendDataInChunks(
                connectionData.connection,
                connectionData.endpoint,
                payload,
                context
            )

            return if (success) {
                UsbConnectionHelper.createSuccessResponse("Imagem impressa com sucesso.")
            } else {
                UsbConnectionHelper.createErrorResponse("Falha ao enviar os dados da imagem.")
            }
        } catch (e: Exception) {
            Logger.logError(context, TAG, "Error printing image", e)
            return UsbConnectionHelper.createErrorResponse("Erro ao imprimir imagem: ${e.localizedMessage}")
        } finally {
            UsbConnectionHelper.closeConnection(connectionData)
        }
    }
}
