package com.usbprinter

import android.content.Context
import android.graphics.Bitmap
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.dantsu.escposprinter.EscPosCharsetEncoding
import com.dantsu.escposprinter.EscPosPrinter
import com.dantsu.escposprinter.connection.usb.UsbConnection
import com.dantsu.escposprinter.textparser.PrinterTextParserImg
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap

/**
 * Motor de impressão alternativo baseado na lib madura DantSu/ESCPOS-ThermalPrinter-Android,
 * selecionável via a opção "engine": 'dantsu' em vez dos comandos ESC/POS escritos à mão
 * (motor "custom", padrão desta lib). Reaproveita a resolução/permissão de dispositivo já
 * feita em UsbDevicePermissionChecker e a tabela de codepages de CodepageHelper.
 */
object DantSuEngine {
    private const val TAG = "DantSuEngine"
    private const val DEFAULT_DPI = 203
    private const val DEFAULT_WIDTH_MM = 48f
    private const val DEFAULT_CHARS_PER_LINE = 32
    private const val DEFAULT_CUT_FEED_MM = 20f
    private const val DEFAULT_CUT_FEED_MM_EXTRA = 30f

    private fun buildEncoding(options: ReadableMap): EscPosCharsetEncoding {
        if (!options.hasKey("codepage")) {
            return EscPosCharsetEncoding("UTF-8", 0)
        }
        val codepage = options.getInt("codepage")
        val charsetName = CodepageHelper.charsetNameFor(codepage) ?: return EscPosCharsetEncoding("UTF-8", 0)
        return EscPosCharsetEncoding(charsetName, codepage)
    }

    private fun buildPrinter(context: Context, options: ReadableMap, device: UsbDevice): EscPosPrinter {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val connection = UsbConnection(usbManager, device)
        connection.connect()

        val dpi = if (options.hasKey("printerDpi")) options.getInt("printerDpi") else DEFAULT_DPI
        val widthMm = if (options.hasKey("printerWidthMm")) options.getDouble("printerWidthMm").toFloat() else DEFAULT_WIDTH_MM
        val charsPerLine = if (options.hasKey("printerCharsPerLine")) options.getInt("printerCharsPerLine") else DEFAULT_CHARS_PER_LINE

        return EscPosPrinter(connection, dpi, widthMm, charsPerLine, buildEncoding(options))
    }

    /**
     * Mapeia o multiplicador de tamanho (1-8, mesma faixa do motor custom) para os presets
     * nomeados que a sintaxe de marcação da DantSu expõe. A lib não permite multiplicadores
     * arbitrários via markup, então valores 7 e 8 são limitados ao maior preset disponível (big-6, 7x).
     */
    private fun sizeTag(size: Int?): String = when (size ?: 1) {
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
    private fun escapeMarkup(text: String): String = text.replace("<", "&lt;").replace(">", "&gt;")

    fun printText(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        return try {
            val printer = buildPrinter(context, options, device)
            val text = options.getString("text") ?: ""
            val align = if (options.hasKey("align")) options.getString("align") else null
            val size = if (options.hasKey("size")) options.getInt("size") else null
            val bold = options.hasKey("bold") && options.getBoolean("bold")
            val underline = options.hasKey("underline") && options.getBoolean("underline")
            val cut = options.hasKey("cut") && options.getBoolean("cut")
            val tailingLine = options.hasKey("tailingLine") && options.getBoolean("tailingLine")

            var body = escapeMarkup(text)
            if (bold) body = "<b>$body</b>"
            if (underline) body = "<u>$body</u>"
            var formatted = "${alignTag(align)}<font size='${sizeTag(size)}'>$body</font>\n"
            if (tailingLine) formatted += "[L]\n[L]\n[L]\n"

            if (cut) {
                printer.printFormattedTextAndCut(formatted, DEFAULT_CUT_FEED_MM)
            } else {
                printer.printFormattedText(formatted)
            }
            printer.disconnectPrinter()
            UsbConnectionHelper.createSuccessResponse("Texto impresso com sucesso (dantsu)")
        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao imprimir texto via DantSu", e)
            UsbConnectionHelper.createErrorResponse("Erro ao imprimir (dantsu): ${e.localizedMessage}")
        }
    }

    fun cut(context: Context, tailingLine: Boolean, device: UsbDevice): WritableMap {
        return try {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            val connection = UsbConnection(usbManager, device)
            connection.connect()
            val printer = EscPosPrinter(connection, DEFAULT_DPI, DEFAULT_WIDTH_MM, DEFAULT_CHARS_PER_LINE)
            val feed = if (tailingLine) DEFAULT_CUT_FEED_MM_EXTRA else DEFAULT_CUT_FEED_MM
            printer.printFormattedTextAndCut("", feed)
            printer.disconnectPrinter()
            UsbConnectionHelper.createSuccessResponse("Corte realizado com sucesso (dantsu)")
        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao cortar via DantSu", e)
            UsbConnectionHelper.createErrorResponse("Erro ao cortar (dantsu): ${e.localizedMessage}")
        }
    }

    fun printBarcode(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        return try {
            val printer = buildPrinter(context, options, device)
            val text = options.getString("text") ?: ""
            val height = if (options.hasKey("height")) options.getDouble("height") else 100.0
            val formatted = "[C]<barcode type='code128' height='${height.toInt()}'>${escapeMarkup(text)}</barcode>\n"
            printer.printFormattedText(formatted)
            printer.disconnectPrinter()
            UsbConnectionHelper.createSuccessResponse("Código de barras impresso com sucesso (dantsu)")
        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao imprimir código de barras via DantSu", e)
            UsbConnectionHelper.createErrorResponse("Erro ao imprimir código de barras (dantsu): ${e.localizedMessage}")
        }
    }

    fun printQrCode(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        return try {
            val printer = buildPrinter(context, options, device)
            val text = options.getString("text") ?: ""
            val size = if (options.hasKey("size")) options.getDouble("size") else 6.0
            val align = if (options.hasKey("align")) options.getString("align") else null
            val formatted = "${alignTag(align)}<qrcode size='${size.toInt()}'>${escapeMarkup(text)}</qrcode>\n"
            printer.printFormattedText(formatted)
            printer.disconnectPrinter()
            UsbConnectionHelper.createSuccessResponse("QR Code impresso com sucesso (dantsu)")
        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao imprimir QR Code via DantSu", e)
            UsbConnectionHelper.createErrorResponse("Erro ao imprimir QR Code (dantsu): ${e.localizedMessage}")
        }
    }

    fun printBitmap(context: Context, options: ReadableMap, device: UsbDevice, bitmap: Bitmap, align: String?): WritableMap {
        return try {
            val printer = buildPrinter(context, options, device)
            val hex = PrinterTextParserImg.bitmapToHexadecimalString(printer, bitmap)
            val formatted = "${alignTag(align)}<img>$hex</img>\n"
            printer.printFormattedText(formatted)
            printer.disconnectPrinter()
            UsbConnectionHelper.createSuccessResponse("Imagem impressa com sucesso (dantsu)")
        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao imprimir imagem via DantSu", e)
            UsbConnectionHelper.createErrorResponse("Erro ao imprimir imagem (dantsu): ${e.localizedMessage}")
        }
    }
}
