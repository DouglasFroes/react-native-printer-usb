package com.usbprinter

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.WritableMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object UsbConnectionHelper {
    private const val TAG = "UsbConnectionHelper"

    // A maioria dos mecanismos de corte fica alguns milímetros à frente do cabeçote de
    // impressão. Cortar sem alimentar papel suficiente antes pode falhar silenciosamente
    // (a lâmina não encontra papel na posição certa) ou cortar em cima do próprio texto.
    private const val MIN_CUT_FEED_LINES = 3
    private const val EXTRA_CUT_FEED_LINES = 5

    // Tempo para o mecanismo de corte concluir o movimento antes de eventual fechamento USB.
    private const val CUT_MECHANISM_DELAY_MS = 350L

    // Pequeno tempo de acomodação após o último bulkTransfer.
    private const val FLUSH_SETTLE_DELAY_MS = 20L

    // Timeout generoso para transferências bulk: impressoras 58mm com buffer interno pequeno
    // (4-8KB) podem responder com NAK por vários segundos enquanto o cabeçote imprime imagens/HTML.
    private const val BULK_TRANSFER_TIMEOUT_MS = 8000
    private const val CONTROL_TRANSFER_TIMEOUT_MS = 2000
    private const val MAX_CHUNK_BYTES = 1024
    private const val MAX_ZERO_BYTE_RETRIES = 6
    private const val MAX_ERROR_RETRIES = 2

    // Tempo de inatividade para fechar automaticamente conexões reaproveitadas no pool
    private const val POOL_IDLE_TIMEOUT_MS = 5_000L

    // Constantes CDC-ACM (USB Communications Device Class - Virtual COM)
    private const val USB_RT_CDC_HOST_TO_INTERFACE = 0x21 // DIR_OUT | TYPE_CLASS | RECIP_INTERFACE
    private const val CDC_REQ_SET_LINE_CODING = 0x20
    private const val CDC_REQ_SET_CONTROL_LINE_STATE = 0x22
    private const val CDC_DEFAULT_BAUD_RATE = 115200

    // Constantes CP210x (Silicon Labs USB-to-UART, muito comum em térmicas com ponte serial)
    private const val VID_SILICON_LABS = 0x10C4
    private const val CP210X_REQTYPE_HOST_TO_INTERFACE = 0x41
    private const val CP210X_IFC_ENABLE = 0x00
    private const val CP210X_SET_MHS = 0x07

    data class ConnectionData(
        val connection: UsbDeviceConnection,
        val endpoint: UsbEndpoint,
        val usbInterface: UsbInterface,
        val controlInterface: UsbInterface? = null
    )

    class PooledHandle internal constructor(
        val deviceId: Int,
        val connectionData: ConnectionData,
        val wasReused: Boolean,
        internal val entry: PoolEntry
    )

    internal class PoolEntry(
        val deviceId: Int,
        val connectionData: ConnectionData,
        var inUse: Boolean = false,
        var invalidated: Boolean = false,
        var idleTask: ScheduledFuture<*>? = null
    )

    private data class EndpointCandidate(
        val usbInterface: UsbInterface,
        val endpoint: UsbEndpoint,
        val priority: Int,
        val interfaceIndex: Int
    )

    private val poolLock = Any()
    private val connectionPool = HashMap<Int, PoolEntry>()
    private val idleScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "UsbPrinterPoolIdle").apply { isDaemon = true }
    }

    private val detachReceiverRegistered = AtomicBoolean(false)
    private var detachReceiverAppContext: Context? = null
    private val detachReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
            val detachedDevice: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            if (detachedDevice != null) {
                Log.i(TAG, "USB device detached (deviceId=${detachedDevice.deviceId}, pid=${detachedDevice.productId}); invalidating pooled connection")
                invalidateDevice(detachedDevice.deviceId)
            } else {
                Log.i(TAG, "USB detach broadcast received without EXTRA_DEVICE; invalidating all pooled connections")
                closeAllConnections(unregisterReceiver = false)
            }
        }
    }

    private fun ensureDetachReceiverRegistered(context: Context) {
        if (detachReceiverRegistered.get()) return
        val appContext = context.applicationContext ?: context
        synchronized(poolLock) {
            if (detachReceiverRegistered.get()) return
            try {
                val filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext.registerReceiver(detachReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    appContext.registerReceiver(detachReceiver, filter)
                }
                detachReceiverAppContext = appContext
                detachReceiverRegistered.set(true)
                Log.d(TAG, "Registered ACTION_USB_DEVICE_DETACHED receiver")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to register ACTION_USB_DEVICE_DETACHED receiver", e)
            }
        }
    }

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
     * Inicializa pontes seriais virtuais (CDC-ACM e CP210x) via controlTransfer quando a
     * impressora usa esse modo de comunicação. Muitas impressoras CDC-ACM descartam os bytes
     * recebidos no endpoint BULK OUT até receberem SET_LINE_CODING e DTR/RTS = 1.
     */
    private fun configureSerialIfNeeded(
        device: UsbDevice,
        connection: UsbDeviceConnection,
        dataInterface: UsbInterface
    ): UsbInterface? {
        if (dataInterface.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA) {
            // Procura interface de controle CDC (USB_CLASS_COMM) pareada
            var controlInterface: UsbInterface? = null
            for (i in 0 until device.interfaceCount) {
                val intf = device.getInterface(i)
                if (intf.interfaceClass == UsbConstants.USB_CLASS_COMM) {
                    if (connection.claimInterface(intf, true)) {
                        controlInterface = intf
                    }
                    break
                }
            }
            val ctrlIndex = controlInterface?.id ?: dataInterface.id

            // SET_LINE_CODING: 115200 baud (little-endian), 1 stop bit, sem paridade, 8 data bits
            val lineCoding = byteArrayOf(
                (CDC_DEFAULT_BAUD_RATE and 0xFF).toByte(),
                ((CDC_DEFAULT_BAUD_RATE ushr 8) and 0xFF).toByte(),
                ((CDC_DEFAULT_BAUD_RATE ushr 16) and 0xFF).toByte(),
                ((CDC_DEFAULT_BAUD_RATE ushr 24) and 0xFF).toByte(),
                0x00, // 1 stop bit
                0x00, // no parity
                0x08  // 8 data bits
            )
            val codingRet = connection.controlTransfer(
                USB_RT_CDC_HOST_TO_INTERFACE,
                CDC_REQ_SET_LINE_CODING,
                0,
                ctrlIndex,
                lineCoding,
                lineCoding.size,
                CONTROL_TRANSFER_TIMEOUT_MS
            )
            // SET_CONTROL_LINE_STATE: DTR = 1 (bit 0), RTS = 1 (bit 1) -> 0x03
            val stateRet = connection.controlTransfer(
                USB_RT_CDC_HOST_TO_INTERFACE,
                CDC_REQ_SET_CONTROL_LINE_STATE,
                0x03,
                ctrlIndex,
                null,
                0,
                CONTROL_TRANSFER_TIMEOUT_MS
            )
            Log.d(TAG, "CDC-ACM init (ctrlIdx=$ctrlIndex): SET_LINE_CODING=$codingRet, SET_CONTROL_LINE_STATE=$stateRet")
            try {
                Thread.sleep(50)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            return controlInterface
        }

        // Silicon Labs CP210x (VID 0x10C4): habilita UART e ativa DTR/RTS sem alterar baud rate da EEPROM
        if (device.vendorId == VID_SILICON_LABS && dataInterface.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC) {
            val idx = dataInterface.id
            val enableRet = connection.controlTransfer(
                CP210X_REQTYPE_HOST_TO_INTERFACE,
                CP210X_IFC_ENABLE,
                0x0001,
                idx,
                null,
                0,
                CONTROL_TRANSFER_TIMEOUT_MS
            )
            val mhsRet = connection.controlTransfer(
                CP210X_REQTYPE_HOST_TO_INTERFACE,
                CP210X_SET_MHS,
                0x0303, // DTR=1, RTS=1 + máscaras 0x0100 | 0x0200
                idx,
                null,
                0,
                CONTROL_TRANSFER_TIMEOUT_MS
            )
            Log.d(TAG, "CP210x init (idx=$idx): IFC_ENABLE=$enableRet, SET_MHS=$mhsRet")
            try {
                Thread.sleep(30)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        return null
    }

    /**
     * Abre uma conexão nova (sem consultar o pool) com a impressora térmica USB.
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

                        val controlInterface = configureSerialIfNeeded(device, connection, candidate.usbInterface)

                        if (sendInit) {
                            initializePrinter(connection, candidate.endpoint)
                        }

                        return ConnectionData(connection, candidate.endpoint, candidate.usbInterface, controlInterface)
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
     * Adquire uma conexão do pool (reaproveitando se ativa e saudável) ou abre uma nova.
     * Evita ciclos repetidos de open/claim/close durante cupons compostos (várias chamadas
     * em sequência), reduzindo latência e evitando resets de controladores OTG sensíveis.
     */
    fun acquireConnection(
        context: Context,
        device: UsbDevice,
        sendInit: Boolean = true
    ): PooledHandle? {
        ensureDetachReceiverRegistered(context)
        val deviceId = device.deviceId

        val reusedEntry: PoolEntry? = synchronized(poolLock) {
            val existing = connectionPool[deviceId]
            if (existing != null && !existing.inUse && !existing.invalidated) {
                existing.idleTask?.cancel(false)
                existing.idleTask = null
                existing.inUse = true
                existing
            } else {
                null
            }
        }

        if (reusedEntry != null) {
            if (!sendInit) {
                Log.d(TAG, "Reaproveitando conexão USB do pool (deviceId=$deviceId, sem init)")
                return PooledHandle(deviceId, reusedEntry.connectionData, wasReused = true, entry = reusedEntry)
            }
            // Envia ESC @ como reset de formatação e teste instantâneo de saúde da conexão
            if (initializePrinter(reusedEntry.connectionData.connection, reusedEntry.connectionData.endpoint)) {
                Log.d(TAG, "Reaproveitando conexão USB do pool (deviceId=$deviceId)")
                return PooledHandle(deviceId, reusedEntry.connectionData, wasReused = true, entry = reusedEntry)
            }
            // Conexão do pool estava obsoleta (ex: impressora reiniciada); descarta e abre uma nova
            Log.w(TAG, "Conexão USB do pool falhou no ESC @ (deviceId=$deviceId); reabrindo conexão")
            releaseConnection(
                PooledHandle(deviceId, reusedEntry.connectionData, wasReused = true, entry = reusedEntry),
                invalidate = true
            )
        }

        val freshData = establishPrinterConnection(context, device, sendInit) ?: return null
        val newEntry = PoolEntry(deviceId = deviceId, connectionData = freshData, inUse = true)
        val displaced: PoolEntry? = synchronized(poolLock) {
            val prev = connectionPool.put(deviceId, newEntry)
            prev?.idleTask?.cancel(false)
            prev?.invalidated = true
            if (prev != null && !prev.inUse) prev else null
        }
        if (displaced != null) {
            closeConnection(displaced.connectionData)
        }
        return PooledHandle(deviceId, freshData, wasReused = false, entry = newEntry)
    }

    /**
     * Devolve a conexão ao pool (agendando fechamento automático após [POOL_IDLE_TIMEOUT_MS])
     * ou fecha imediatamente quando [invalidate] for `true` ou o dispositivo tiver sido desconectado.
     */
    fun releaseConnection(handle: PooledHandle?, invalidate: Boolean = false) {
        if (handle == null) return
        val entry = handle.entry
        var shouldClose = false

        synchronized(poolLock) {
            entry.inUse = false
            val isCurrentInPool = connectionPool[handle.deviceId] === entry
            if (invalidate || entry.invalidated || !isCurrentInPool) {
                entry.invalidated = true
                entry.idleTask?.cancel(false)
                entry.idleTask = null
                if (isCurrentInPool) {
                    connectionPool.remove(handle.deviceId)
                }
                shouldClose = true
            } else {
                entry.idleTask?.cancel(false)
                entry.idleTask = idleScheduler.schedule({
                    closeIdleEntry(handle.deviceId, entry)
                }, POOL_IDLE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            }
        }

        if (shouldClose) {
            closeConnection(entry.connectionData)
        }
    }

    private fun closeIdleEntry(deviceId: Int, entry: PoolEntry) {
        var shouldClose = false
        synchronized(poolLock) {
            if (connectionPool[deviceId] === entry && !entry.inUse) {
                connectionPool.remove(deviceId)
                entry.invalidated = true
                entry.idleTask = null
                shouldClose = true
            }
        }
        if (shouldClose) {
            Log.d(TAG, "Fechando conexão USB ociosa do pool após ${POOL_IDLE_TIMEOUT_MS}ms (deviceId=$deviceId)")
            closeConnection(entry.connectionData)
        }
    }

    /**
     * Invalida e fecha imediatamente a conexão em cache de um dispositivo específico
     * (chamado ao detectar desconexão física ou antes de um `reset()`).
     */
    fun invalidateDevice(deviceId: Int) {
        var toClose: ConnectionData? = null
        synchronized(poolLock) {
            val entry = connectionPool.remove(deviceId)
            if (entry != null) {
                entry.invalidated = true
                entry.idleTask?.cancel(false)
                entry.idleTask = null
                if (!entry.inUse) {
                    toClose = entry.connectionData
                }
            }
        }
        toClose?.let { closeConnection(it) }
    }

    /**
     * Fecha todas as conexões em cache e opcionalmente desregistra o BroadcastReceiver de hot-plug.
     * Deve ser chamado em `UsbPrinterModule.invalidate()`.
     */
    fun closeAllConnections(unregisterReceiver: Boolean = true) {
        val toClose = mutableListOf<ConnectionData>()
        synchronized(poolLock) {
            for (entry in connectionPool.values) {
                entry.invalidated = true
                entry.idleTask?.cancel(false)
                entry.idleTask = null
                if (!entry.inUse) {
                    toClose.add(entry.connectionData)
                }
            }
            connectionPool.clear()

            if (unregisterReceiver && detachReceiverRegistered.compareAndSet(true, false)) {
                try {
                    detachReceiverAppContext?.unregisterReceiver(detachReceiver)
                } catch (e: Exception) {
                    Log.w(TAG, "Erro ao desregistrar receiver de USB detached", e)
                } finally {
                    detachReceiverAppContext = null
                }
            }
        }
        for (data in toClose) {
            closeConnection(data)
        }
    }

    /**
     * Executa o envio de [payload] usando o pool de conexões com retry transparente:
     * se a conexão reaproveitada falhar no envio, descarta-a, reabre uma conexão limpa e tenta novamente.
     */
    fun sendWithPooledConnection(
        context: Context,
        device: UsbDevice,
        payload: ByteArray,
        sendInit: Boolean = true
    ): Boolean {
        var handle = acquireConnection(context, device, sendInit) ?: return false
        var sent = false
        try {
            sent = sendDataInChunks(
                handle.connectionData.connection,
                handle.connectionData.endpoint,
                payload,
                context
            )
            if (!sent && handle.wasReused) {
                Log.w(TAG, "Envio falhou em conexão reaproveitada (deviceId=${device.deviceId}); reconectando e tentando novamente")
                releaseConnection(handle, invalidate = true)
                handle = acquireConnection(context, device, sendInit) ?: return false
                sent = sendDataInChunks(
                    handle.connectionData.connection,
                    handle.connectionData.endpoint,
                    payload,
                    context
                )
            }
            return sent
        } finally {
            releaseConnection(handle, invalidate = !sent)
        }
    }

    /**
     * Inicializa a impressora com o comando universal e seguro ESC @ (0x1B 0x40).
     */
    fun initializePrinter(connection: UsbDeviceConnection, endpoint: UsbEndpoint): Boolean {
        return try {
            val initCommand = byteArrayOf(0x1B, 0x40) // ESC @
            val bytesTransferred = connection.bulkTransfer(endpoint, initCommand, initCommand.size, 2000)
            if (bytesTransferred >= 0) {
                Thread.sleep(20)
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
     * Aguarda o mecanismo de corte concluir antes de finalizar a chamada.
     */
    fun awaitCutMechanism() {
        try {
            Thread.sleep(CUT_MECHANISM_DELAY_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * Fecha a conexão física e libera todas as interfaces reivindicadas de forma segura.
     */
    fun closeConnection(connectionData: ConnectionData?) {
        connectionData?.let {
            it.controlInterface?.let { ctrlIntf ->
                try {
                    it.connection.releaseInterface(ctrlIntf)
                } catch (e: Exception) {
                    Log.w(TAG, "Error releasing control interface for thermal printer", e)
                }
            }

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
