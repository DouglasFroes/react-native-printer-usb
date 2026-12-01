package com.usbprinter

import android.content.Context
import android.hardware.usb.UsbDevice
import android.util.Log
import com.facebook.react.bridge.WritableMap

object UsbPrinterCutHelper {
    private const val TAG = "UsbPrinterCutHelper"

    fun printCut(context: Context, tailingLine: Boolean, beep: Boolean, device: UsbDevice, engine: String? = null): WritableMap {
        Log.d(TAG, "Iniciando operação de corte (tailingLine: $tailingLine, beep: $beep, engine: $engine)")

        if (engine == "dantsu") {
            return DantSuEngine.cut(context, tailingLine, beep, device)
        }

        return try {
            val commands = mutableListOf<Byte>()

            // Adiciona beep se solicitado
            if (beep) {
                Log.d(TAG, "Adicionando comando de beep")
                commands.addAll(listOf(0x1B, 0x42, 0x03, 0x01).map { it.toByte() }) // ESC B (beep)
            }

            // Alimenta papel suficiente e adiciona o comando de corte
            Log.d(TAG, "Adicionando alimentação de papel e comando de corte")
            UsbConnectionHelper.appendCutCommand(commands, extraFeed = tailingLine)

            Log.i(TAG, "Enviando ${commands.size} bytes para operação de corte")
            val success = UsbConnectionHelper.sendWithPooledConnection(
                context,
                device,
                commands.toByteArray(),
                sendInit = true
            )

            if (success) {
                UsbConnectionHelper.awaitCutMechanism()
                UsbConnectionHelper.createSuccessResponse("Corte realizado com sucesso")
            } else {
                UsbConnectionHelper.createErrorResponse("Falha ao conectar ou enviar comando de corte")
            }

        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao realizar corte", e)
            UsbConnectionHelper.createErrorResponse("Erro ao cortar: ${e.localizedMessage}")
        }
    }
}
