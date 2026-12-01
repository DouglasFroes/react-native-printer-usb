package com.usbprinter

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager

object UsbDeviceHelper {
    fun getUsbManager(context: Context): UsbManager? {
        return try {
            context.getSystemService(Context.USB_SERVICE) as? UsbManager
        } catch (_: Exception) {
            null
        }
    }

    fun getConnectedUsbDevices(context: Context): List<UsbDevice> {
        val usbManager = getUsbManager(context) ?: return emptyList()
        return try {
            usbManager.deviceList?.values?.toList() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Gera uma descrição detalhada do dispositivo USB (VID/PID, interfaces e endpoints)
     * para diagnóstico em logs de produção.
     */
    fun describeDevice(device: UsbDevice): String {
        val sb = StringBuilder()
        sb.append("name=${device.deviceName}, ")
        sb.append("vid=0x%04X(${device.vendorId}), ".format(device.vendorId))
        sb.append("pid=0x%04X(${device.productId}), ".format(device.productId))
        sb.append("class=${device.deviceClass}, interfaces=${device.interfaceCount} [")
        for (i in 0 until device.interfaceCount) {
            if (i > 0) sb.append("; ")
            val intf = device.getInterface(i)
            sb.append("if$i(cls=${intf.interfaceClass},sub=${intf.interfaceSubclass},eps=${intf.endpointCount}:")
            for (e in 0 until intf.endpointCount) {
                if (e > 0) sb.append(",")
                val ep = intf.getEndpoint(e)
                val dir = if (ep.direction == UsbConstants.USB_DIR_OUT) "OUT" else "IN"
                val type = when (ep.type) {
                    UsbConstants.USB_ENDPOINT_XFER_BULK -> "BULK"
                    UsbConstants.USB_ENDPOINT_XFER_INT -> "INT"
                    UsbConstants.USB_ENDPOINT_XFER_ISOC -> "ISOC"
                    UsbConstants.USB_ENDPOINT_XFER_CONTROL -> "CTRL"
                    else -> "T${ep.type}"
                }
                sb.append("$type-$dir(${ep.maxPacketSize}B)")
            }
            sb.append(")")
        }
        sb.append("]")
        return sb.toString()
    }
}
