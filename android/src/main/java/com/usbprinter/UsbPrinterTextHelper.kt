package com.usbprinter

import android.content.Context
import android.hardware.usb.UsbDevice
import android.util.Log
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap

object UsbPrinterTextHelper {
    private const val TAG = "UsbPrinterTextHelper"

    fun printText(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        val engine = options.optString("engine") ?: "custom"
        if (engine == "dantsu") return DantSuEngine.printText(context, options, device)

        val text = options.optString("text") ?: ""
        val size = options.optInt("size")
        val align = options.optString("align")
        val encoding = options.optString("encoding")
        val codepage = options.optInt("codepage")
        val bold = options.optBoolean("bold")
        val font = options.optString("font")
        val cut = options.optBoolean("cut")
        val beep = options.optBoolean("beep")
        val underline = options.optBoolean("underline")
        val tailingLine = options.optBoolean("tailingLine")

        val connectionData = UsbConnectionHelper.establishPrinterConnection(context, device)
        if (connectionData == null) {
            Logger.logError(context, TAG, "Falha ao estabelecer conexao USB para texto")
            return UsbConnectionHelper.createErrorResponse("Falha ao conectar com a impressora")
        }

        try {
            val commands = mutableListOf<Byte>()

            // Alinhamento
            when (align) {
                "center" -> commands.addAll(listOf(0x1B, 0x61, 0x01).map { it.toByte() })
                "right" -> commands.addAll(listOf(0x1B, 0x61, 0x02).map { it.toByte() })
                else -> commands.addAll(listOf(0x1B, 0x61, 0x00).map { it.toByte() })
            }
            // Fonte
            when (font?.uppercase()) {
                "B" -> commands.addAll(listOf(0x1B, 0x4D, 0x01).map { it.toByte() })
                "C" -> commands.addAll(listOf(0x1B, 0x4D, 0x02).map { it.toByte() })
                else -> commands.addAll(listOf(0x1B, 0x4D, 0x00).map { it.toByte() })
            }
            // Tamanho (GS ! n: nibble alto = largura-1, nibble baixo = altura-1, cada um 0-7 -> 1x-8x)
            // 8x é o teto real do protocolo ESC/POS para este comando; valores maiores são
            // grampeados em 8 para não enviar um byte inválido/indefinido para a impressora.
            val requestedSize = size ?: 1
            val clampedSize = when {
                requestedSize < 1 -> 1
                requestedSize > 8 -> {
                    Log.w(TAG, "size $requestedSize solicitado, mas o máximo suportado pelo protocolo ESC/POS é 8. Usando 8.")
                    8
                }
                else -> requestedSize
            }
            val sizeByte = (((clampedSize - 1) and 0x0F) shl 4) or ((clampedSize - 1) and 0x0F)
            commands.addAll(listOf(0x1D, 0x21, sizeByte).map { it.toByte() })
            // Negrito
            if (bold == true) commands.addAll(listOf(0x1B, 0x45, 0x01).map { it.toByte() })
            else if (bold == false) commands.addAll(listOf(0x1B, 0x45, 0x00).map { it.toByte() })
            // Sublinhado
            if (underline == true) commands.addAll(listOf(0x1B, 0x2D, 0x01).map { it.toByte() })
            else if (underline == false) commands.addAll(listOf(0x1B, 0x2D, 0x00).map { it.toByte() })

            // Texto com codificação adequada
            val resolvedCodepage = codepage ?: CodepageHelper.codepageForEncodingName(encoding)
            val textBytes = if (resolvedCodepage != null) {
                // Página de código explícita ou inferida de `encoding` (ex: "CP850"):
                // seleciona a tabela via ESC t e codifica com a tabela pura correspondente.
                commands.addAll(CodepageHelper.selectCommand(resolvedCodepage).toList())
                CodepageHelper.encode(text, resolvedCodepage)
            } else {
                when (encoding?.trim()?.lowercase()) {
                    "iso-8859-1", "latin1" -> text.toByteArray(Charsets.ISO_8859_1)
                    "utf8", "utf-8" -> text.toByteArray(Charsets.UTF_8)
                    else -> text.toByteArray(Charsets.UTF_8)
                }
            }
            commands.addAll(textBytes.toList())
            commands.add(0x0A) // Line feed

            // Beep
            if (beep == true) commands.addAll(listOf(0x1B, 0x42, 0x03, 0x01).map { it.toByte() })

            // Corte / Tailing line (evita duplo avanço de papel quando ambos estão ativos)
            if (cut == true) {
                UsbConnectionHelper.appendCutCommand(commands, extraFeed = tailingLine == true)
            } else if (tailingLine == true) {
                commands.addAll(listOf(0x0A, 0x0A, 0x0A).map { it.toByte() })
            }

            Log.d(TAG, "Sending ${commands.size} bytes to thermal printer")
            val success = UsbConnectionHelper.sendDataInChunks(
                connectionData.connection,
                connectionData.endpoint,
                commands.toByteArray(),
                context
            )

            return if (success) {
                if (cut == true) UsbConnectionHelper.awaitCutMechanism()
                UsbConnectionHelper.createSuccessResponse("Texto impresso com sucesso")
            } else {
                UsbConnectionHelper.createErrorResponse("Falha ao enviar dados para a impressora")
            }

        } catch (e: Exception) {
            Logger.logError(context, TAG, "Error printing text", e)
            return UsbConnectionHelper.createErrorResponse("Erro ao imprimir: ${e.localizedMessage}")
        } finally {
            UsbConnectionHelper.closeConnection(connectionData)
        }
    }
}
