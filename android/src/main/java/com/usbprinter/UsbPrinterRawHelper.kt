package com.usbprinter

import android.content.Context
import android.hardware.usb.UsbDevice
import android.util.Base64
import android.util.Log
import com.facebook.react.bridge.WritableMap

/**
 * Envia dados brutos (comando ESC/POS em base64) diretamente para a impressora USB,
 * sem injetar comandos extras de inicialização antes do payload do usuário.
 */
object UsbPrinterRawHelper {
    private const val TAG = "UsbPrinterRawHelper"

    private fun containsCutCommand(bytes: ByteArray): Boolean {
        for (i in 0 until bytes.size - 1) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            // GS V (0x1D 0x56), ESC i (0x1B 0x69), ESC m (0x1B 0x6D)
            if ((b0 == 0x1D && b1 == 0x56) || (b0 == 0x1B && (b1 == 0x69 || b1 == 0x6D))) {
                return true
            }
        }
        return false
    }

    fun sendRawData(context: Context, base64Data: String, device: UsbDevice): WritableMap {
        Log.d(TAG, "Iniciando envio de dados RAW (${base64Data.length} caracteres base64)")

        val rawBytes = try {
            Base64.decode(base64Data, Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            Logger.logError(context, TAG, "Dados base64 inválidos em sendRawData", e)
            return UsbConnectionHelper.createErrorResponse("Dados base64 inválidos")
        }

        // sendInit = false para respeitar integralmente os bytes brutos fornecidos pelo chamador
        val connectionData = UsbConnectionHelper.establishPrinterConnection(context, device, sendInit = false)
        if (connectionData == null) {
            return UsbConnectionHelper.createErrorResponse("Falha ao conectar com a impressora para dados RAW")
        }

        try {
            Log.i(TAG, "Enviando ${rawBytes.size} bytes de dados RAW para impressora")
            val success = UsbConnectionHelper.sendDataInChunks(
                connectionData.connection,
                connectionData.endpoint,
                rawBytes,
                context
            )

            return if (success) {
                if (containsCutCommand(rawBytes)) {
                    UsbConnectionHelper.awaitCutMechanism()
                }
                UsbConnectionHelper.createSuccessResponse("Dados RAW enviados com sucesso")
            } else {
                UsbConnectionHelper.createErrorResponse("Falha ao enviar dados RAW")
            }

        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao enviar dados RAW", e)
            return UsbConnectionHelper.createErrorResponse("Erro ao enviar dados RAW: ${e.localizedMessage}")
        } finally {
            UsbConnectionHelper.closeConnection(connectionData)
        }
    }
}
