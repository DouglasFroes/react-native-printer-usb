package com.usbprinter

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.util.Log
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.WritableMap

object UsbConnectionHelper {
    private const val TAG = "UsbConnectionHelper"

    // A maioria dos mecanismos de corte fica alguns milímetros à frente do cabeçote de
    // impressão. Cortar sem alimentar papel suficiente antes pode falhar silenciosamente
    // (a lâmina não encontra papel na posição certa) ou cortar em cima do próprio texto.
    private const val MIN_CUT_FEED_LINES = 3
    private const val EXTRA_CUT_FEED_LINES = 5

    // Tempo para o mecanismo de corte concluir o movimento antes de a conexão USB ser
    // fechada. Fechar/liberar a interface enquanto a lâmina ainda está em movimento é a
    // causa mais comum de corte intermitente ("às vezes não corta").
    private const val CUT_MECHANISM_DELAY_MS = 350L

    // Pequeno tempo de acomodação após o último bulkTransfer antes de liberar a interface,
    // evitando que controladores USB/OTG abortem bytes finais ainda no FIFO da impressora.
    private const val FLUSH_SETTLE_DELAY_MS = 30L

    // Timeout generoso para transferências bulk: impressoras 58mm com buffer interno pequeno
    // (4-8KB) podem responder com NAK por vários segundos enquanto o cabeçote imprime imagens/HTML.
    private const val BULK_TRANSFER_TIMEOUT_MS = 8000
    private const val MAX_CHUNK_BYTES = 1024
    private const val MAX_ZERO_BYTE_RETRIES = 6
    private const val MAX_ERROR_RETRIES = 2

    data class ConnectionData(
        val connection: UsbDeviceConnection,
        val endpoint: UsbEndpoint,
        val usbInterface: UsbInterface
    )

    private data class EndpointCandidate(
        val usbInterface: UsbInterface,
        val endpoint: UsbEndpoint,
        val priority: Int,
        val interfaceIndex: Int
    )

    /**
     * Lista e ordena os candidatos (interface + endpoint OUT) por compatibilidade:
     * 1. Classe USB_CLASS_PRINTER (7) com endpoint BULK OUT
     * 2. Classe USB_CLASS_CDC_DATA (10) ou USB_CLASS_VENDOR_SPEC (255) com BULK OUT
     * 3. Qualquer outra interface com BULK OUT
     * 4. Fallback: qualquer interface com OUT não-controle
     */
    private fun findEndpointCandidates(device: UsbDevice): List<EndpointCandidate> {
        val candidates = mutableListOf<EndpointCandidate>()
        for (interfaceIndex in 0 until device.interfaceCount) {
            val usbInterface = device.getInterface(interfaceIndex)
            val intfClass = usbInterface.interfaceClass
            for (endpointIndex in 0 until usbInterface.endpointCount) {
                val endpoint = usbInterface.getEndpoint(endpointIndex)
                if (endpoint.direction != UsbConstants.USB_DIR_OUT) continue

                val isBulk = endpoint.type == UsbConstants.USB_ENDPOINT_XFER_BULK
                val priority = when {
                    isBulk && intfClass == UsbConstants.USB_CLASS_PRINTER -> 1
                    isBulk && (intfClass == UsbConstants.USB_CLASS_CDC_DATA || intfClass == UsbConstants.USB_CLASS_VENDOR_SPEC) -> 2
                    isBulk -> 3
                    endpoint.type != UsbConstants.USB_ENDPOINT_XFER_CONTROL -> 4
                    else -> continue
                }
                candidates.add(EndpointCandidate(usbInterface, endpoint, priority, interfaceIndex))
            }
        }
        return candidates.sortedBy { it.priority }
    }

    /**
     * Estabelece conexão robusta com impressora térmica USB.
     * Prioriza interfaces de impressora e endpoints BULK OUT, com até 3 tentativas.
     *
     * @param sendInit Quando `true` (padrão), envia apenas `ESC @` (reset seguro padrão ESC/POS).
     *                 Deve ser `false` para envio de dados RAW ou quando o chamador envia sua própria
     *                 sequência de inicialização (ex: DantSu / reset explícito).
     */
    fun establishPrinterConnection(
        context: Context,
        device: UsbDevice,
        sendInit: Boolean = true
    ): ConnectionData? {
        val usbManager = UsbDeviceHelper.getUsbManager(context)
        if (usbManager == null) {
            Logger.logError(context, TAG, "UsbManager indisponível ao abrir conexão")
            return null
        }

        val candidates = findEndpointCandidates(device)
        if (candidates.isEmpty()) {
            Logger.logError(
                context,
                TAG,
                "Nenhum endpoint OUT encontrado no dispositivo: ${UsbDeviceHelper.describeDevice(device)}"
            )
            return null
        }

        var connection: UsbDeviceConnection? = null
        val maxRetries = 3
        var lastFailureReason = "desconhecido"

        for (attempt in 1..maxRetries) {
            try {
                connection = usbManager.openDevice(device)
                if (connection == null) {
                    lastFailureReason = "usbManager.openDevice retornou null (hasPermission=${usbManager.hasPermission(device)})"
                    Log.w(TAG, "$lastFailureReason (attempt $attempt/$maxRetries)")
                    if (attempt < maxRetries) {
                        Thread.sleep(150)
                        continue
                    }
                    break
                }

                Log.d(TAG, "Conectando à impressora (${candidates.size} candidatos, attempt $attempt): ${UsbDeviceHelper.describeDevice(device)}")

                for (candidate in candidates) {
                    if (connection.claimInterface(candidate.usbInterface, true)) {
                        Log.i(
                            TAG,
                            "Interface ${candidate.interfaceIndex} (cls=${candidate.usbInterface.interfaceClass}, prio=${candidate.priority}, maxPkt=${candidate.endpoint.maxPacketSize}) reivindicada na tentativa $attempt"
                        )

                        if (sendInit) {
                            initializePrinter(connection, candidate.endpoint)
                        }

                        return ConnectionData(connection, candidate.endpoint, candidate.usbInterface)
                    } else {
                        lastFailureReason = "claimInterface falhou na interface ${candidate.interfaceIndex} (cls=${candidate.usbInterface.interfaceClass})"
                        Log.w(TAG, lastFailureReason)
                    }
                }

                Log.e(TAG, "Não foi possível reivindicar nenhuma interface (attempt $attempt/$maxRetries)")
                connection.close()
                connection = null
                if (attempt < maxRetries) {
                    Thread.sleep(150)
                }
            } catch (e: Exception) {
                lastFailureReason = "Exceção: ${e.javaClass.simpleName}: ${e.localizedMessage}"
                Log.e(TAG, "Error establishing connection to thermal printer (attempt $attempt/$maxRetries)", e)
                try {
                    connection?.close()
                } catch (_: Exception) {}
                connection = null
                if (attempt < maxRetries) {
                    Thread.sleep(150)
                }
            }
        }

        Logger.logError(
            context,
            TAG,
            "Falha após $maxRetries tentativas ao conectar em ${UsbDeviceHelper.describeDevice(device)}. Último motivo: $lastFailureReason"
        )
        return null
    }

    /**
     * Inicializa a impressora com o comando universal e seguro ESC @ (0x1B 0x40).
     * Não envia comandos proprietários em tempo real (DLE ENQ) no fluxo normal, pois vários
     * modelos (Elgin, Bematech, Gertec, Daruma e clones 58/80mm) imprimem lixo ou limpam o
     * buffer assincronamente ao recebê-los.
     */
    fun initializePrinter(connection: UsbDeviceConnection, endpoint: UsbEndpoint): Boolean {
        return try {
            val initCommand = byteArrayOf(0x1B, 0x40) // ESC @
            val bytesTransferred = connection.bulkTransfer(endpoint, initCommand, initCommand.size, 2000)
            if (bytesTransferred >= 0) {
                Thread.sleep(30)
                true
            } else {
                Log.w(TAG, "Falha ao enviar ESC @ (ret=$bytesTransferred)")
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error initializing thermal printer", e)
            false
        }
    }

    /**
     * Sequência agressiva de destravamento (DLE ENQ + CAN + ESC @), reservada exclusivamente
     * para o comando explícito `reset()`.
     */
    fun sendUnfreezeRecovery(connection: UsbDeviceConnection, endpoint: UsbEndpoint): Boolean {
        return try {
            val recoveryCommand = byteArrayOf(
                0x10, 0x05, 0x02, // DLE ENQ 2: limpa buffer e recupera de erro
                0x10, 0x05, 0x01, // DLE ENQ 1: recupera de erro
                0x18,             // CAN: cancela dados pendentes
                0x1B, 0x40        // ESC @: inicializa impressora
            )
            val bytesTransferred = connection.bulkTransfer(endpoint, recoveryCommand, recoveryCommand.size, 2000)
            if (bytesTransferred >= 0) {
                Thread.sleep(150)
                true
            } else {
                Log.w(TAG, "Falha ao enviar sequência de destravamento (ret=$bytesTransferred)")
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error sending unfreeze recovery", e)
            false
        }
    }

    /**
     * Envia dados em chunks alinhados ao `maxPacketSize` do endpoint, tratando corretamente
     * escritas parciais (`offset += bytesTransferred`), retries em buffer cheio (0 bytes)
     * e timeouts generosos para impressoras térmicas lentas.
     */
    fun sendDataInChunks(
        connection: UsbDeviceConnection,
        endpoint: UsbEndpoint,
        data: ByteArray,
        context: Context? = null
    ): Boolean {
        if (data.isEmpty()) return true
        return try {
            val maxPacket = if (endpoint.maxPacketSize > 0) endpoint.maxPacketSize else 64
            val chunkSize = maxOf(maxPacket, minOf(MAX_CHUNK_BYTES, (MAX_CHUNK_BYTES / maxPacket) * maxPacket))
            var offset = 0
            var zeroByteRetries = 0
            var errorRetries = 0

            Log.d(TAG, "Sending ${data.size} bytes in chunks of $chunkSize (maxPacketSize=$maxPacket)")

            while (offset < data.size) {
                val remainingBytes = data.size - offset
                val currentChunkSize = minOf(chunkSize, remainingBytes)

                val bytesTransferred = connection.bulkTransfer(
                    endpoint,
                    data,
                    offset,
                    currentChunkSize,
                    BULK_TRANSFER_TIMEOUT_MS
                )

                when {
                    bytesTransferred > 0 -> {
                        offset += bytesTransferred
                        zeroByteRetries = 0
                        errorRetries = 0
                        if (offset < data.size) {
                            Thread.sleep(4)
                        }
                    }
                    bytesTransferred == 0 -> {
                        zeroByteRetries++
                        if (zeroByteRetries > MAX_ZERO_BYTE_RETRIES) {
                            val msg = "Transferência USB retornou 0 bytes repetidamente em offset=$offset/${data.size}"
                            if (context != null) Logger.logError(context, TAG, msg) else Log.e(TAG, msg)
                            return false
                        }
                        Log.w(TAG, "bulkTransfer retornou 0 bytes em offset=$offset (retry $zeroByteRetries/$MAX_ZERO_BYTE_RETRIES)")
                        Thread.sleep(50)
                    }
                    else -> {
                        errorRetries++
                        if (errorRetries > MAX_ERROR_RETRIES) {
                            val msg = "Falha no bulkTransfer (ret=$bytesTransferred) em offset=$offset/${data.size}, chunk=$currentChunkSize, maxPacket=$maxPacket"
                            if (context != null) Logger.logError(context, TAG, msg) else Log.e(TAG, msg)
                            return false
                        }
                        Log.w(TAG, "bulkTransfer retornou $bytesTransferred em offset=$offset (retry $errorRetries/$MAX_ERROR_RETRIES)")
                        Thread.sleep(100)
                    }
                }
            }

            // Aguarda um instante para garantir drenagem do FIFO antes de eventual fechamento
            Thread.sleep(FLUSH_SETTLE_DELAY_MS)
            Log.d(TAG, "Successfully sent all ${data.size} bytes to thermal printer")
            true
        } catch (e: Exception) {
            if (context != null) {
                Logger.logError(context, TAG, "Erro ao enviar chunks USB (${data.size} bytes)", e)
            } else {
                Log.e(TAG, "Error sending data chunks to thermal printer", e)
            }
            false
        }
    }

    /**
     * Adiciona ao buffer de comandos a alimentação de papel necessária para o corte alcançar
     * a lâmina, seguida do comando de corte ESC/POS (GS V 1 - compatível com guilhotinas de
     * corte parcial e total na maioria dos fabricantes).
     */
    fun appendCutCommand(commands: MutableList<Byte>, extraFeed: Boolean = false) {
        val feedLines = if (extraFeed) EXTRA_CUT_FEED_LINES else MIN_CUT_FEED_LINES
        commands.add(0x1B.toByte())
        commands.add(0x64.toByte())
        commands.add(feedLines.toByte()) // ESC d n
        commands.add(0x1D.toByte())
        commands.add(0x56.toByte())
        commands.add(0x01.toByte())      // GS V 1 (corte parcial/universal Function A)
    }

    /**
     * Aguarda o mecanismo de corte concluir antes que a conexão USB seja fechada.
     * Chamar após enviar com sucesso um comando que inclua o corte.
     */
    fun awaitCutMechanism() {
        try {
            Thread.sleep(CUT_MECHANISM_DELAY_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * Fecha a conexão de forma segura.
     */
    fun closeConnection(connectionData: ConnectionData?) {
        connectionData?.let {
            try {
                Log.d(TAG, "Releasing interface for thermal printer")
                it.connection.releaseInterface(it.usbInterface)
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing interface for thermal printer", e)
            }

            try {
                Log.d(TAG, "Closing connection to thermal printer")
                it.connection.close()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing connection to thermal printer", e)
            }
        }
    }

    /**
     * Cria resposta de sucesso padronizada.
     */
    fun createSuccessResponse(message: String): WritableMap {
        val result = Arguments.createMap()
        result.putBoolean("success", true)
        result.putString("message", message)
        return result
    }

    /**
     * Cria resposta de erro padronizada.
     */
    fun createErrorResponse(message: String): WritableMap {
        val result = Arguments.createMap()
        result.putBoolean("success", false)
        result.putString("message", message)
        return result
    }
}
