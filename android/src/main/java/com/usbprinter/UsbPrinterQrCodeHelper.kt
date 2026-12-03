package com.usbprinter

import android.content.Context
import android.hardware.usb.UsbDevice
import android.util.Log
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap

object UsbPrinterQrCodeHelper {
    private const val TAG = "UsbPrinterQrCodeHelper"
    // Limite máximo de payload em modo byte para QR Code Model 2 ECC M
    private const val MAX_QR_PAYLOAD_BYTES = 2331

    fun printQrCode(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        val engine = options.optString("engine") ?: "custom"
        if (engine == "dantsu") return DantSuEngine.printQrCode(context, options, device)

        val text = options.optString("text") ?: ""
        if (text.isEmpty()) {
            return UsbConnectionHelper.createErrorResponse("Texto do QR Code não pode ser vazio")
        }

        // Tamanho de módulo válido no protocolo ESC/POS: 1..16
        val size = (options.optInt("size") ?: 6).coerceIn(1, 16)
        val align = options.optString("align")

        Log.d(TAG, "Iniciando impressão de QR Code: '$text' (tamanho: $size, alinhamento: $align)")

        return try {
            val commands = mutableListOf<Byte>()

            // Alinhamento
            when (align) {
                "center" -> commands.addAll(listOf(0x1B, 0x61, 0x01).map { it.toByte() })
                "right" -> commands.addAll(listOf(0x1B, 0x61, 0x02).map { it.toByte() })
                else -> commands.addAll(listOf(0x1B, 0x61, 0x00).map { it.toByte() })
            }

            // Configuração do QR Code
            val textBytes = text.toByteArray(Charsets.UTF_8)
            if (textBytes.size > MAX_QR_PAYLOAD_BYTES) {
                return UsbConnectionHelper.createErrorResponse(
                    "Texto do QR Code excede o limite máximo de $MAX_QR_PAYLOAD_BYTES bytes (${textBytes.size} bytes enviados)"
                )
            }
            val storeLen = textBytes.size + 3
            val pL = (storeLen and 0xFF).toByte()
            val pH = ((storeLen shr 8) and 0xFF).toByte()

            // Seleciona modelo de QR Code (modelo 2)
            commands.addAll(listOf(0x1D, 0x28, 0x6B, 0x04, 0x00, 0x31, 0x41, 0x32, 0x00).map { it.toByte() })
            // Define tamanho do módulo (1..16)
            commands.addAll(listOf(0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x43, size.toByte()).map { it.toByte() })
            // Nível de correção de erro (L=48, M=49, Q=50, H=51)
            commands.addAll(listOf(0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x45, 0x31).map { it.toByte() })
            // Armazena dados no símbolo
            commands.addAll(listOf(0x1D, 0x28, 0x6B, pL, pH, 0x31, 0x50, 0x30).map { it.toByte() })
            commands.addAll(textBytes.toList())
            // Imprime o símbolo
            commands.addAll(listOf(0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x51, 0x30).map { it.toByte() })

            // Restaura alinhamento à esquerda e alimenta papel
            commands.addAll(listOf(0x1B, 0x61, 0x00, 0x0A, 0x0A).map { it.toByte() })

            Log.i(TAG, "Enviando ${commands.size} bytes para impressão de QR Code")
            val success = UsbConnectionHelper.sendWithPooledConnection(
                context,
                device,
                commands.toByteArray(),
                sendInit = true
            )

            if (success) {
                UsbConnectionHelper.createSuccessResponse("QR Code impresso com sucesso")
            } else {
                UsbConnectionHelper.createErrorResponse("Falha ao conectar ou enviar dados do QR Code")
            }

        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao imprimir QR Code", e)
            UsbConnectionHelper.createErrorResponse("Erro ao imprimir QR Code: ${e.localizedMessage}")
        }
    }
}
