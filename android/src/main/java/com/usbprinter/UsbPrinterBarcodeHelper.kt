package com.usbprinter

import android.content.Context
import android.hardware.usb.UsbDevice
import android.util.Log
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap

object UsbPrinterBarcodeHelper {
    private const val TAG = "UsbPrinterBarcodeHelper"

    fun printBarcode(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        val engine = options.optString("engine") ?: "custom"
        if (engine == "dantsu") return DantSuEngine.printBarcode(context, options, device)

        val text = options.optString("text") ?: ""
        if (text.isEmpty()) {
            return UsbConnectionHelper.createErrorResponse("Texto do código de barras não pode ser vazio")
        }

        val width = (options.optInt("width") ?: 2).coerceIn(1, 6)
        val height = (options.optInt("height") ?: 100).coerceIn(1, 255)

        Log.d(TAG, "Iniciando impressão de código de barras: '$text' (largura: $width, altura: $height)")

        // Dados do código de barras: CODE128 exige um prefixo de code-set ('{' + A/B/C)
        // como os 2 primeiros bytes dos dados. Além disso, qualquer '{' literal no texto
        // precisa ser escapado como '{{' no CODE128 ESC/POS.
        val escapedText = text.replace("{", "{{")
        val codeSetBPrefix = byteArrayOf(0x7B, 0x42) // '{' 'B'
        val textBytes = escapedText.toByteArray(Charsets.ISO_8859_1)
        val dataLength = codeSetBPrefix.size + textBytes.size
        if (dataLength > 255) {
            return UsbConnectionHelper.createErrorResponse("Código de barras excede o limite de 253 caracteres do protocolo ESC/POS")
        }

        val connectionData = UsbConnectionHelper.establishPrinterConnection(context, device)
        if (connectionData == null) {
            return UsbConnectionHelper.createErrorResponse("Falha ao conectar com a impressora para código de barras")
        }

        try {
            val commands = mutableListOf<Byte>()

            // Alinhamento central por padrão para códigos de barras
            commands.addAll(listOf(0x1B, 0x61, 0x01).map { it.toByte() })

            // Configurações do código de barras
            commands.addAll(listOf(0x1D, 0x68, height.toByte()).map { it.toByte() }) // GS h (height 1..255)
            commands.addAll(listOf(0x1D, 0x77, width.toByte()).map { it.toByte() })  // GS w (width 1..6)

            // Posição do texto HRI (Human Readable Interpretation: abaixo)
            commands.addAll(listOf(0x1D, 0x48, 0x02).map { it.toByte() }) // GS H
            // Fonte do texto HRI (Fonte A)
            commands.addAll(listOf(0x1D, 0x66, 0x00).map { it.toByte() }) // GS f

            // GS k 73 n {B <data>
            commands.addAll(listOf(0x1D, 0x6B, 0x49, dataLength.toByte()).map { it.toByte() })
            commands.addAll(codeSetBPrefix.toList())
            commands.addAll(textBytes.toList())

            // Restaura alinhamento à esquerda e alimenta papel
            commands.addAll(listOf(0x1B, 0x61, 0x00, 0x0A, 0x0A).map { it.toByte() })

            Log.i(TAG, "Enviando ${commands.size} bytes para impressão de código de barras")
            val success = UsbConnectionHelper.sendDataInChunks(
                connectionData.connection,
                connectionData.endpoint,
                commands.toByteArray(),
                context
            )

            return if (success) {
                UsbConnectionHelper.createSuccessResponse("Código de barras impresso com sucesso")
            } else {
                UsbConnectionHelper.createErrorResponse("Falha ao enviar dados do código de barras")
            }

        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao imprimir código de barras", e)
            return UsbConnectionHelper.createErrorResponse("Erro ao imprimir código de barras: ${e.localizedMessage}")
        } finally {
            UsbConnectionHelper.closeConnection(connectionData)
        }
    }
}
