package com.usbprinter

import android.hardware.usb.UsbDevice
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableArray
import com.facebook.react.bridge.WritableMap
import com.facebook.react.module.annotations.ReactModule
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

@ReactModule(name = UsbPrinterModule.NAME)
class UsbPrinterModule(reactContext: ReactApplicationContext) :
  NativeUsbPrinterSpec(reactContext) {

  private val printerExecutor: ExecutorService = Executors.newSingleThreadExecutor()

  override fun getName(): String {
    return NAME
  }

  override fun invalidate() {
    super.invalidate()
    try {
      UsbConnectionHelper.closeAllConnections(unregisterReceiver = true)
    } catch (_: Exception) {
      // Ignorar erros ao fechar conexões do pool
    }
    try {
      printerExecutor.shutdown()
    } catch (_: Exception) {
      // Ignorar erros ao desligar o executor
    }
  }

  private fun executeOnPrinterThread(promise: Promise, errorPrefix: String, task: () -> Unit) {
    try {
      printerExecutor.execute {
        try {
          task()
        } catch (e: Exception) {
          Logger.logError(reactApplicationContext, NAME, errorPrefix, e)
          promise.resolve(UsbConnectionHelper.createErrorResponse("$errorPrefix: ${e.localizedMessage}"))
        }
      }
    } catch (e: RejectedExecutionException) {
      promise.resolve(UsbConnectionHelper.createErrorResponse("Módulo de impressão finalizado. Tente novamente."))
    }
  }

  override fun getList(): WritableArray {
    val devices = UsbDeviceHelper.getConnectedUsbDevices(reactApplicationContext)
    val array = Arguments.createArray()
    for (device: UsbDevice in devices) {
      val map = Arguments.createMap()

      map.putString("deviceName", device.deviceName)
      map.putInt("deviceId", device.deviceId)
      map.putInt("vendorId", device.vendorId)
      map.putInt("productId", device.productId)

      val manufacturerName = try {
        device.manufacturerName
      } catch (_: SecurityException) {
        null
      } catch (_: Exception) {
        null
      }
      val productName = try {
        device.productName
      } catch (_: SecurityException) {
        null
      } catch (_: Exception) {
        null
      }

      map.putString("manufacturerName", manufacturerName)
      map.putString("productName", productName)

      array.pushMap(map)
    }

    return array
  }

  private fun getCheckedDevice(productId: Double): UsbDevice? {
    return UsbDevicePermissionChecker.checkDeviceAndPermission(reactApplicationContext, productId.toInt())
  }

  private fun getDeviceErrorMessage(): WritableMap {
    return UsbConnectionHelper.createErrorResponse(
      "Dispositivo não encontrado ou permissão não concedida. Se solicitado, conceda permissão e tente novamente."
    )
  }

  private fun requireProductId(options: ReadableMap, promise: Promise): Double? {
    val productId = options.optDouble("productId")
    if (productId == null) {
      promise.resolve(UsbConnectionHelper.createErrorResponse("Parâmetro obrigatório 'productId' não informado."))
    }
    return productId
  }

  override fun printText(options: ReadableMap, promise: Promise) {
    executeOnPrinterThread(promise, "Erro ao processar texto") {
      val productId = requireProductId(options, promise) ?: return@executeOnPrinterThread
      val device = getCheckedDevice(productId)
      if (device == null) {
        promise.resolve(getDeviceErrorMessage())
        return@executeOnPrinterThread
      }
      val result = UsbPrinterTextHelper.printText(reactApplicationContext, options, device)
      promise.resolve(result)
    }
  }

  override fun printCut(tailingLine: Boolean, beep: Boolean, productId: Double, engine: String?, promise: Promise) {
    executeOnPrinterThread(promise, "Erro ao processar corte") {
      val device = getCheckedDevice(productId)
      if (device == null) {
        promise.resolve(getDeviceErrorMessage())
        return@executeOnPrinterThread
      }
      val result = UsbPrinterCutHelper.printCut(reactApplicationContext, tailingLine, beep, device, engine)
      promise.resolve(result)
    }
  }

  override fun barCode(options: ReadableMap, promise: Promise) {
    executeOnPrinterThread(promise, "Erro ao processar código de barras") {
      val productId = requireProductId(options, promise) ?: return@executeOnPrinterThread
      val device = getCheckedDevice(productId)
      if (device == null) {
        promise.resolve(getDeviceErrorMessage())
        return@executeOnPrinterThread
      }
      val result = UsbPrinterBarcodeHelper.printBarcode(reactApplicationContext, options, device)
      promise.resolve(result)
    }
  }

  override fun qrCode(options: ReadableMap, promise: Promise) {
    executeOnPrinterThread(promise, "Erro ao processar QR Code") {
      val productId = requireProductId(options, promise) ?: return@executeOnPrinterThread
      val device = getCheckedDevice(productId)
      if (device == null) {
        promise.resolve(getDeviceErrorMessage())
        return@executeOnPrinterThread
      }
      val result = UsbPrinterQrCodeHelper.printQrCode(reactApplicationContext, options, device)
      promise.resolve(result)
    }
  }

  override fun sendRawData(base64Data: String, productId: Double, promise: Promise) {
    executeOnPrinterThread(promise, "Erro ao processar dados RAW") {
      val device = getCheckedDevice(productId)
      if (device == null) {
        promise.resolve(getDeviceErrorMessage())
        return@executeOnPrinterThread
      }
      val result = UsbPrinterRawHelper.sendRawData(reactApplicationContext, base64Data, device)
      promise.resolve(result)
    }
  }

  override fun printImageBase64(options: ReadableMap, promise: Promise) {
    executeOnPrinterThread(promise, "Erro ao processar imagem base64") {
      val productId = requireProductId(options, promise) ?: return@executeOnPrinterThread
      val device = getCheckedDevice(productId)
      if (device == null) {
        promise.resolve(getDeviceErrorMessage())
        return@executeOnPrinterThread
      }
      val result = UsbPrinterImageHelper.printImageBase64(reactApplicationContext, options, device)
      promise.resolve(result)
    }
  }

  override fun printImageUri(options: ReadableMap, promise: Promise) {
    executeOnPrinterThread(promise, "Erro ao processar imagem por URI") {
      val productId = requireProductId(options, promise) ?: return@executeOnPrinterThread
      val device = getCheckedDevice(productId)
      if (device == null) {
        promise.resolve(getDeviceErrorMessage())
        return@executeOnPrinterThread
      }
      val result = UsbPrinterImageHelper.printImageUri(reactApplicationContext, options, device)
      promise.resolve(result)
    }
  }

  override fun printHtml(options: ReadableMap, promise: Promise) {
    executeOnPrinterThread(promise, "Erro ao processar HTML") {
      val productId = requireProductId(options, promise) ?: return@executeOnPrinterThread
      val device = getCheckedDevice(productId)
      if (device == null) {
        promise.resolve(getDeviceErrorMessage())
        return@executeOnPrinterThread
      }
      val result = UsbPrinterHtmlHelper.printHtml(reactApplicationContext, options, device)
      promise.resolve(result)
    }
  }

  override fun reset(productId: Double, promise: Promise) {
    executeOnPrinterThread(promise, "Erro ao processar reset") {
      val device = getCheckedDevice(productId)
      if (device == null) {
        promise.resolve(getDeviceErrorMessage())
        return@executeOnPrinterThread
      }
      val result = UsbPrinterResetHelper.reset(reactApplicationContext, device)
      promise.resolve(result)
    }
  }

  override fun getErrorLogs(promise: Promise) {
    try {
      printerExecutor.execute {
        try {
          val logs = Logger.getErrorLogs(reactApplicationContext)
          promise.resolve(logs)
        } catch (e: Exception) {
          promise.reject("LOGGER_ERROR", e.localizedMessage)
        }
      }
    } catch (e: RejectedExecutionException) {
      promise.reject("LOGGER_ERROR", "Módulo finalizado")
    }
  }

  override fun clearErrorLogs(promise: Promise) {
    try {
      printerExecutor.execute {
        try {
          val success = Logger.clearErrorLogs(reactApplicationContext)
          promise.resolve(success)
        } catch (e: Exception) {
          promise.reject("LOGGER_ERROR", e.localizedMessage)
        }
      }
    } catch (e: RejectedExecutionException) {
      promise.reject("LOGGER_ERROR", "Módulo finalizado")
    }
  }

  companion object {
    const val NAME = "UsbPrinter"
  }
}
