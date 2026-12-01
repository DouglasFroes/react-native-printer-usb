package com.usbprinter

import android.content.Context
import android.hardware.usb.UsbDevice
import android.util.Log
import com.facebook.react.bridge.WritableMap

object UsbPrinterResetHelper {
    private const val TAG = "UsbPrinterResetHelper"

    fun reset(context: Context, device: UsbDevice): WritableMap {
        Log.d(TAG, "Iniciando operação de reset")

        // Descarta qualquer conexão em cache no pool para forçar reabertura limpa da interface USB
        UsbConnectionHelper.invalidateDevice(device.deviceId)

        val connectionData = UsbConnectionHelper.establishPrinterConnection(context, device, sendInit = false)
        if (connectionData == null) {
            return UsbConnectionHelper.createErrorResponse("Falha ao conectar com a impressora para reset")
        }

        try {
            // Sequência de recuperação de travamento (DLE ENQ + CAN + ESC @)
            UsbConnectionHelper.sendUnfreezeRecovery(connectionData.connection, connectionData.endpoint)

            // Restaura modos padrão de formatação
            val commands = byteArrayOf(
                0x1B, 0x40,       // ESC @ - Reset completo
                0x1B, 0x61, 0x00, // ESC a - alinhamento à esquerda
                0x1B, 0x21, 0x00, // ESC ! - fonte padrão
                0x1D, 0x21, 0x00, // GS !  - tamanho 1x
                0x1B, 0x45, 0x00, // ESC E - desabilita negrito
                0x1B, 0x2D, 0x00, // ESC - - desabilita sublinhado
                0x1B, 0x4D, 0x00, // ESC M - fonte A
                0x1B, 0x32        // ESC 2 - espaçamento de linha padrão
            )

            Log.i(TAG, "Enviando ${commands.size} bytes para reset completo")
            val success = UsbConnectionHelper.sendDataInChunks(
                connectionData.connection,
                connectionData.endpoint,
                commands,
                context
            )

            return if (success) {
                Thread.sleep(250)
                Log.i(TAG, "Reset executado com sucesso")
                UsbConnectionHelper.createSuccessResponse("Reset executado com sucesso - impressora reinicializada")
            } else {
                UsbConnectionHelper.createErrorResponse("Falha ao enviar comando de reset")
            }

        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao executar reset", e)
            return UsbConnectionHelper.createErrorResponse("Erro ao executar reset: ${e.localizedMessage}")
        } finally {
            UsbConnectionHelper.closeConnection(connectionData)
        }
    }
}
