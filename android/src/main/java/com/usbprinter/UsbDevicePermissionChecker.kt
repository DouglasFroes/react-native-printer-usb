package com.usbprinter

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object UsbDevicePermissionChecker {
    private const val TAG = "UsbDevicePermissionChecker"
    private const val PERMISSION_TIMEOUT_MS = 30_000L
    private const val POLL_INTERVAL_MS = 500L
    private val requestCodeCounter = AtomicInteger(1000)

    fun checkDeviceAndPermission(
        context: Context,
        productId: Int,
        deviceId: Int? = null
    ): UsbDevice? {
        val usbManager = UsbDeviceHelper.getUsbManager(context)
        if (usbManager == null) {
            Logger.logError(context, TAG, "UsbManager indisponível neste aparelho (USB Host não suportado ou restrito)")
            return null
        }

        val devices = UsbDeviceHelper.getConnectedUsbDevices(context)
        val device = if (deviceId != null) {
            devices.firstOrNull { it.deviceId == deviceId && it.productId == productId }
                ?: devices.firstOrNull { it.deviceId == deviceId }
        } else {
            devices.firstOrNull { it.productId == productId }
        }
        if (device == null) {
            val available = devices.joinToString(", ") { "deviceId=${it.deviceId}/pid=${it.productId}/vid=${it.vendorId}" }
            Logger.logError(
                context,
                TAG,
                "Dispositivo (productId=$productId${if (deviceId != null) ", deviceId=$deviceId" else ""}) não encontrado. Conectados: [$available]"
            )
            return null
        }

        Log.d(TAG, "Found device: ${UsbDeviceHelper.describeDevice(device)}")

        if (usbManager.hasPermission(device)) {
            return device
        }

        Log.d(TAG, "Solicitando permissão USB para productId=$productId")
        return requestPermissionAndWait(context, usbManager, device)
    }

    /**
     * Solicita permissão USB seguindo estritamente as regras do Android 12/13/14/15+:
     * - Action com escopo do packageName do app (evita colisão entre apps)
     * - Intent explícito (`setPackage`) obrigatório no Android 14+ para PendingIntent mutável
     * - `FLAG_MUTABLE` (API 31+) para o UsbManager conseguir anexar EXTRA_PERMISSION_GRANTED
     * - `RECEIVER_NOT_EXPORTED` (API 33+)
     * - Aguarda a resposta do usuário (com fallback de checagem `hasPermission` caso alguma ROM
     *   OEM não entregue o broadcast) e sempre desregistra o BroadcastReceiver no `finally`.
     */
    private fun requestPermissionAndWait(
        context: Context,
        usbManager: UsbManager,
        device: UsbDevice
    ): UsbDevice? {
        val appContext = context.applicationContext ?: context
        val action = "${appContext.packageName}.USB_PERMISSION"
        val latch = CountDownLatch(1)
        val permissionGranted = AtomicBoolean(false)
        val responseReceived = AtomicBoolean(false)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != action) return
                val extraDevice: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                if (extraDevice != null && extraDevice.deviceId != device.deviceId) {
                    return
                }
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                permissionGranted.set(granted)
                responseReceived.set(true)
                Log.d(TAG, "Resposta de permissão USB recebida: granted=$granted para pid=${device.productId}")
                latch.countDown()
            }
        }

        var registered = false
        try {
            val filter = IntentFilter(action)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(receiver, filter)
            }
            registered = true

            val intent = Intent(action).apply {
                setPackage(appContext.packageName)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

            val permissionIntent = PendingIntent.getBroadcast(
                appContext,
                requestCodeCounter.incrementAndGet(),
                intent,
                flags
            )

            usbManager.requestPermission(device, permissionIntent)

            // Aguarda a resposta do broadcast; em paralelo verifica hasPermission a cada 500ms
            // para contornar ROMs OEM que concedem permissão mas não disparam o broadcast de volta.
            val deadline = System.currentTimeMillis() + PERMISSION_TIMEOUT_MS
            while (!responseReceived.get() && System.currentTimeMillis() < deadline) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) break
                val waitMs = minOf(POLL_INTERVAL_MS, remaining)
                if (latch.await(waitMs, TimeUnit.MILLISECONDS)) {
                    break
                }
                if (usbManager.hasPermission(device)) {
                    permissionGranted.set(true)
                    break
                }
            }

            if (permissionGranted.get() || usbManager.hasPermission(device)) {
                Log.i(TAG, "Permissão USB concedida para ${UsbDeviceHelper.describeDevice(device)}")
                return device
            }

            val reason = if (responseReceived.get()) "negada pelo usuário" else "tempo esgotado aguardando resposta"
            Logger.logError(context, TAG, "Permissão USB $reason para ${UsbDeviceHelper.describeDevice(device)}")
            return null
        } catch (e: Exception) {
            Logger.logError(context, TAG, "Erro ao solicitar permissão USB para pid=${device.productId}", e)
            return null
        } finally {
            if (registered) {
                try {
                    appContext.unregisterReceiver(receiver)
                } catch (e: Exception) {
                    Log.w(TAG, "Erro ao desregistrar receiver de permissão USB", e)
                }
            }
        }
    }
}
