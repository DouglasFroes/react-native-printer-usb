package com.usbprinter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.usb.UsbDevice
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object UsbPrinterHtmlHelper {
    private const val TAG = "UsbPrinterHtmlHelper"
    private const val DEFAULT_INITIAL_HEIGHT_PX = 200
    private const val MAX_AUTO_HEIGHT_PX = 4096
    private const val RENDER_TIMEOUT_SECONDS = 12L

    /**
     * Renderiza HTML em um bitmap offscreen (via camada de software para evitar bitmaps
     * brancos em aparelhos com aceleração de hardware) e imprime na impressora USB.
     */
    fun printHtml(context: Context, options: ReadableMap, device: UsbDevice): WritableMap {
        val html = options.optString("html") ?: ""
        if (html.isBlank()) {
            return UsbConnectionHelper.createErrorResponse("Conteúdo HTML vazio.")
        }

        val align = options.optString("align")
        val pageWidthMm = options.optInt("pageWidth") ?: 80
        val pageWidthPx = UtilsImage.pageWidthMmToDots(pageWidthMm)
        val explicitHeightPx = options.optInt("htmlHeight")?.takeIf { it > 0 }
        val initialHeightPx = explicitHeightPx ?: DEFAULT_INITIAL_HEIGHT_PX

        val latch = CountDownLatch(1)
        val finished = AtomicBoolean(false)
        val bitmapHolder = arrayOfNulls<Bitmap>(1)
        val errorHolder = arrayOfNulls<String>(1)
        val mainHandler = Handler(Looper.getMainLooper())

        fun completeOnce(webView: WebView?) {
            if (finished.compareAndSet(false, true)) {
                if (webView != null) {
                    try {
                        webView.stopLoading()
                        webView.destroy()
                    } catch (e: Exception) {
                        Log.w(TAG, "Erro ao destruir WebView", e)
                    }
                }
                latch.countDown()
            }
        }

        fun captureWebView(webView: WebView, targetHeightPx: Int) {
            try {
                val safeHeight = targetHeightPx.coerceIn(1, MAX_AUTO_HEIGHT_PX)
                val wSpec = View.MeasureSpec.makeMeasureSpec(pageWidthPx, View.MeasureSpec.EXACTLY)
                val hSpec = View.MeasureSpec.makeMeasureSpec(safeHeight, View.MeasureSpec.EXACTLY)
                webView.measure(wSpec, hSpec)
                webView.layout(0, 0, pageWidthPx, safeHeight)

                val bitmap = Bitmap.createBitmap(pageWidthPx, safeHeight, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(0xFFFFFFFF.toInt())
                webView.draw(canvas)
                bitmapHolder[0] = bitmap
            } catch (e: Exception) {
                errorHolder[0] = e.localizedMessage
                Logger.logError(context, TAG, "Erro ao capturar bitmap da WebView HTML", e)
            } finally {
                completeOnce(webView)
            }
        }

        mainHandler.post {
            var webView: WebView? = null
            try {
                webView = WebView(context).apply {
                    // Renderização em software é essencial para WebViews offscreen não saírem em branco
                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                    settings.javaScriptEnabled = true
                    settings.useWideViewPort = false
                    settings.loadWithOverviewMode = false
                    setBackgroundColor(0xFFFFFFFF.toInt())

                    val wSpec = View.MeasureSpec.makeMeasureSpec(pageWidthPx, View.MeasureSpec.EXACTLY)
                    val hSpec = View.MeasureSpec.makeMeasureSpec(initialHeightPx, View.MeasureSpec.EXACTLY)
                    measure(wSpec, hSpec)
                    layout(0, 0, pageWidthPx, initialHeightPx)
                }

                val currentWebView = webView
                currentWebView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (finished.get()) return
                        mainHandler.postDelayed({
                            if (finished.get()) return@postDelayed
                            if (explicitHeightPx != null) {
                                captureWebView(currentWebView, explicitHeightPx)
                            } else {
                                // Mede altura real do documento HTML automaticamente
                                currentWebView.evaluateJavascript(
                                    "(function(){return Math.max(document.body?document.body.scrollHeight:0, document.documentElement?document.documentElement.scrollHeight:0);})()"
                                ) { rawValue ->
                                    if (finished.get()) return@evaluateJavascript
                                    val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
                                    val jsHeightCss = rawValue?.trim()?.replace("\"", "")?.toFloatOrNull()
                                    val measuredHeight = when {
                                        jsHeightCss != null && jsHeightCss > 0f -> (jsHeightCss * density).toInt()
                                        currentWebView.contentHeight > 0 -> (currentWebView.contentHeight * density).toInt()
                                        else -> initialHeightPx
                                    }
                                    captureWebView(currentWebView, measuredHeight)
                                }
                            }
                        }, 400)
                    }

                    @Suppress("DEPRECATION")
                    override fun onReceivedError(
                        view: WebView?,
                        errorCode: Int,
                        description: String?,
                        failingUrl: String?
                    ) {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                            errorHolder[0] = description ?: "WebView error $errorCode"
                            completeOnce(currentWebView)
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        // Só aborta se o erro for no frame principal; ignora falhas de subrecursos (ex: favicon)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request?.isForMainFrame == true) {
                            errorHolder[0] = error?.description?.toString() ?: "WebView main frame error"
                            completeOnce(currentWebView)
                        }
                    }
                }

                currentWebView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            } catch (e: Exception) {
                errorHolder[0] = e.localizedMessage
                Logger.logError(context, TAG, "Erro ao inicializar WebView para printHtml", e)
                completeOnce(webView)
            }
        }

        val completed = latch.await(RENDER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (!completed) {
            Logger.logError(context, TAG, "HTML rendering timed out after ${RENDER_TIMEOUT_SECONDS}s")
        }

        val bitmap = bitmapHolder[0]
        if (bitmap != null) {
            return try {
                Log.d(TAG, "HTML rendered successfully (${bitmap.width}x${bitmap.height}), printing")
                UsbPrinterImageHelper.printBitmap(context, options, bitmap, device, align)
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
        }

        val detail = errorHolder[0] ?: if (!completed) "Timeout de renderização" else "Falha de renderização"
        Logger.logError(context, TAG, "Failed to render HTML to bitmap: $detail")
        return UsbConnectionHelper.createErrorResponse("Erro ao renderizar HTML para bitmap ($detail).")
    }
}
