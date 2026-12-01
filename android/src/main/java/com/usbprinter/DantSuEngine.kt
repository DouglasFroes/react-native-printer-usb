package com.usbprinter

import android.content.Context
import android.graphics.Bitmap
import android.hardware.usb.UsbDevice
import android.util.Log
import com.dantsu.escposprinter.EscPosCharsetEncoding
import com.dantsu.escposprinter.EscPosPrinter
import com.dantsu.escposprinter.connection.DeviceConnection
import com.dantsu.escposprinter.exceptions.EscPosConnectionException
import com.dantsu.escposprinter.textparser.PrinterTextParserImg
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import java.nio.charset.Charset

/**
 * Motor de impressão alternativo baseado na lib DantSu/ESCPOS-ThermalPrinter-Android,
 * selecionável via a opção "engine": 'dantsu'.
 *
 * Usa uma implementação própria de [DeviceConnection] apoiada no [UsbConnectionHelper],
 * garantindo priorização de endpoints BULK/PRINTER, retries, tratamento de escrita parcial
 * e logs detalhados também quando o motor DantSu é selecionado.
 */
object DantSuEngine {
    private const val TAG = "DantSuEngine"
    private const val DEFAULT_DPI = 203
    private const val DEFAULT_WIDTH_MM = 48f
    private const val DEFAULT_CHARS_PER_LINE = 32
    private const val DEFAULT_CUT_FEED_MM = 20f
    private const val DEFAULT_CUT_FEED_MM_EXTRA = 30f

    /**
     * Subclasse de [DeviceConnection] da DantSu que delega transporte USB ao [UsbConnectionHelper]
     * em vez do `UsbConnection` padrão da DantSu (que usa timeout de 1000ms e não trata interfaces
     * compostas/CDC nem retries).
     */
    private class RobustUsbDeviceConnection(
        private val context: Context,
        private val device: UsbDevice
    ) : DeviceConnection() {
        private var handle: UsbConnectionHelper.PooledHandle? = null
        private var failed = false

        override fun isConnected(): Boolean = handle != null

        override fun connect(): DeviceConnection {
            if (isConnected()) return this
            // sendInit = false pois o próprio EscPosPrinter da DantSu já envia ESC @
            val acquired = UsbConnectionHelper.acquireConnection(context, device, sendInit = false)
                ?: throw EscPosConnectionException("Não foi possível abrir/reivindicar a interface USB da impressora")
            handle = acquired
            failed = false
            data = ByteArray(0)
            return this
        }

        override fun disconnect(): DeviceConnection {
            val current = handle
            handle = null
            data = ByteArray(0)
            UsbConnectionHelper.releaseConnection(current, invalidate = failed)
            return this
        }

        override fun send(addWaitingTime: Int) {
            var current = handle
                ?: throw EscPosConnectionException("Conexão USB não está aberta")
            val payload = data ?: ByteArray(0)
            data = ByteArray(0)
            if (payload.isNotEmpty()) {
                var ok = UsbConnectionHelper.sendDataInChunks(
                    current.connectionData.connection,
                    current.connectionData.endpoint,
                    payload,
                    context
                )
                // Se a conexão reaproveitada do pool estava obsoleta, reabre e tenta novamente uma vez
                if (!ok && current.wasReused) {
                    Log.w(TAG, "Envio DantSu falhou em conexão reaproveitada; reconectando")
                    UsbConnectionHelper.releaseConnection(current, invalidate = true)
                    val refreshed = UsbConnectionHelper.acquireConnection(context, device, sendInit = false)
                    if (refreshed != null) {
                        handle = refreshed
                        current = refreshed
                        ok = UsbConnectionHelper.sendDataInChunks(
                            current.connectionData.connection,
                            current.connectionData.endpoint,
                            payload,
                            context
                        )
                    } else {
                        handle = null
                    }
                }
                if (!ok) {
                    failed = true
                    throw EscPosConnectionException("Falha ao enviar ${payload.size} bytes para a impressora USB")
                }
            }
            if (addWaitingTime > 0) {
                try {
                    Thread.sleep(addWaitingTime.toLong())
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
    }

    /**
     * Abre a conexão USB robusta, executa [block] e garante fechamento em `finally`.
     */
    private fun withConnection(
        context: Context,
        device: UsbDevice,
        errorPrefix: String,
        block: (DeviceConnection) -> WritableMap
    ): WritableMap {
        val connection = RobustUsbDeviceConnection(context, device)
        return try {
            connection.connect()
            block(connection)
        } catch (e: Exception) {
            Logger.logError(context, TAG, "$errorPrefix via DantSu", e)
            UsbConnectionHelper.createErrorResponse("$errorPrefix (dantsu): ${e.localizedMessage}")
        } finally {
            try {
                connection.disconnect()
            } catch (e: Exception) {
                Log.w(TAG, "Erro ao desconectar impressora (dantsu)", e)
            }
        }
    }

    private fun buildEncoding(options: ReadableMap): EscPosCharsetEncoding {
        val codepage = options.optInt("codepage")
            ?: CodepageHelper.codepageForEncodingName(options.optString("encoding"))
        if (codepage != null) {
            val charsetName = CodepageHelper.charsetNameFor(codepage)
            if (charsetName != null && Charset.isSupported(charsetName)) {
                return EscPosCharsetEncoding(charsetName, codepage)
            }
            Log.w(TAG, "Charset para codepage $codepage indisponível nesta ROM Android para DantSu; usando windows-1252 (codepage 16)")
        }
        // Padrão seguro da DantSu para idiomas latinos (evita enviar UTF-8 com ESC t 0 / PC437)
        return EscPosCharsetEncoding("windows-1252", 16)
    }

    private fun buildPrinter(connection: DeviceConnection, options: ReadableMap): EscPosPrinter {
        val dpi = options.optInt("printerDpi") ?: DEFAULT_DPI
        val widthMm = options.optDouble("printerWidthMm")?.toFloat() ?: DEFAULT_WIDTH_MM
        val charsPerLine = options.optInt("printerCharsPerLine") ?: DEFAULT_CHARS_PER_LINE

        return EscPosPrinter(connection, dpi, widthMm, charsPerLine, buildEncoding(options))
    }

    /**
     * Mapeia o multiplicador de tamanho (1-8, mesma faixa do motor custom) para os presets
     * nomeados que a sintaxe de marcação da DantSu expõe (máximo big-6 = 7x).
     */
    private fun sizeTag(size: Int?): String = when ((size ?: 1).coerceAtLeast(1)) {
        1 -> "normal"
        2 -> "big"
        3 -> "big-2"
        4 -> "big-3"
        5 -> "big-4"
        6 -> "big-5"
        else -> "big-6"
    }

    private fun alignTag(align: String?): String = when (align) {
        "center" -> "[C]"
        "right" -> "[R]"
        else -> "[L]"
    }

    /** Escapa caracteres reservados da sintaxe de marcação da DantSu no conteúdo do usuário. */
    private fun escapeMarkup(text: String): String = text
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("[L]", "&#91;L&#93;")
        .replace("[C]", "&#91;C&#93;")
        .replace("[R]", "&#91;R&#93;")

    private fun sendBeep(connection: DeviceConnection) {
        connection.write(byteArrayOf(0x1B, 0x42, 0x03, 0x01))
        connection.send()
    }

    fun printText(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        return withConnection(context, device, "Erro ao imprimir texto") { connection ->
            val printer = buildPrinter(connection, options)
            val text = options.optString("text") ?: ""
            val align = options.optString("align")
            val size = options.optInt("size")
            val bold = options.optBoolean("bold") == true
            val underline = options.optBoolean("underline") == true
            val cut = options.optBoolean("cut") == true
            val beep = options.optBoolean("beep") == true
            val tailingLine = options.optBoolean("tailingLine") == true

            val alignPrefix = alignTag(align)
            val sizeAttr = sizeTag(size)

            // O parser da DantSu aplica alinhamento e tags por linha; envolvemos cada linha individualmente
            val lines = text.replace("\r\n", "\n").split("\n")
            val sb = StringBuilder()
            for (line in lines) {
                var body = escapeMarkup(line)
                if (bold) body = "<b>$body</b>"
                if (underline) body = "<u>$body</u>"
                sb.append(alignPrefix)
                    .append("<font size='").append(sizeAttr).append("'>")
                    .append(body)
                    .append("</font>\n")
            }

            if (tailingLine && !cut) {
                sb.append("[L]\n[L]\n[L]\n")
            }

            val formatted = sb.toString()
            if (cut) {
                val feed = if (tailingLine) DEFAULT_CUT_FEED_MM_EXTRA else DEFAULT_CUT_FEED_MM
                printer.printFormattedTextAndCut(formatted, feed)
                if (beep) sendBeep(connection)
                UsbConnectionHelper.awaitCutMechanism()
            } else {
                printer.printFormattedText(formatted)
                if (beep) sendBeep(connection)
            }
            UsbConnectionHelper.createSuccessResponse("Texto impresso com sucesso (dantsu)")
        }
    }

    fun cut(context: Context, tailingLine: Boolean, beep: Boolean, device: UsbDevice): WritableMap {
        return withConnection(context, device, "Erro ao cortar") { connection ->
            val printer = EscPosPrinter(connection, DEFAULT_DPI, DEFAULT_WIDTH_MM, DEFAULT_CHARS_PER_LINE)
            if (beep) sendBeep(connection)
            val feed = if (tailingLine) DEFAULT_CUT_FEED_MM_EXTRA else DEFAULT_CUT_FEED_MM
            printer.printFormattedTextAndCut("", feed)
            UsbConnectionHelper.awaitCutMechanism()
            UsbConnectionHelper.createSuccessResponse("Corte realizado com sucesso (dantsu)")
        }
    }

    fun printBarcode(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        return withConnection(context, device, "Erro ao imprimir código de barras") { connection ->
            val printer = buildPrinter(connection, options)
            val text = options.optString("text") ?: ""
            if (text.isEmpty()) {
                return@withConnection UsbConnectionHelper.createErrorResponse("Texto do código de barras não pode ser vazio")
            }
            val height = (options.optInt("height") ?: 100).coerceIn(1, 255)
            val formatted = "[C]<barcode type='code128' height='$height'>${escapeMarkup(text)}</barcode>\n"
            printer.printFormattedText(formatted)
            UsbConnectionHelper.createSuccessResponse("Código de barras impresso com sucesso (dantsu)")
        }
    }

    fun printQrCode(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        return withConnection(context, device, "Erro ao imprimir QR Code") { connection ->
            val printer = buildPrinter(connection, options)
            val text = options.optString("text") ?: ""
            if (text.isEmpty()) {
                return@withConnection UsbConnectionHelper.createErrorResponse("Texto do QR Code não pode ser vazio")
            }
            val size = (options.optInt("size") ?: 6).coerceIn(1, 16)
            val align = options.optString("align")
            val formatted = "${alignTag(align)}<qrcode size='$size'>${escapeMarkup(text)}</qrcode>\n"
            printer.printFormattedText(formatted)
            UsbConnectionHelper.createSuccessResponse("QR Code impresso com sucesso (dantsu)")
        }
    }

    fun printBitmap(context: Context, options: ReadableMap, device: UsbDevice, bitmap: Bitmap, align: String?): WritableMap {
        return withConnection(context, device, "Erro ao imprimir imagem") { connection ->
            val printer = buildPrinter(connection, options)
            val hex = PrinterTextParserImg.bitmapToHexadecimalString(printer, bitmap)
            val formatted = "${alignTag(align)}<img>$hex</img>\n"
            printer.printFormattedText(formatted)
            UsbConnectionHelper.createSuccessResponse("Imagem impressa com sucesso (dantsu)")
        }
    }
}
