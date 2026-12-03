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
import java.util.concurrent.atomic.AtomicReference

object UsbPrinterHtmlHelper {
    private const val TAG = "UsbPrinterHtmlHelper"
    private const val DEFAULT_INITIAL_HEIGHT_PX = 200
    private const val MAX_AUTO_HEIGHT_PX = 4096
    private const val RENDER_TIMEOUT_SECONDS = 12L
    private const val RESIZE_REPAINT_DELAY_MS = 100L

    private val wholeDocumentDrawEnabled = AtomicBoolean(false)

    private fun destroyWebViewSafely(webView: WebView?) {
        if (webView == null) return
        try {
            webView.stopLoading()
            webView.webViewClient = WebViewClient()
            webView.destroy()
        } catch (e: Exception) {
            Log.w(TAG, "Erro ao destruir WebView", e)
        }
    }

    /**
     * Renderiza HTML em um bitmap offscreen (via camada de software + whole-document draw
     * para evitar bitmaps brancos ou cortados em aparelhos com aceleração de hardware) e
     * imprime na impressora USB.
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
        val webViewRef = AtomicReference<WebView?>(null)
        val bitmapRef = AtomicReference<Bitmap?>(null)
        val errorRef = AtomicReference<String?>(null)
        val mainHandler = Handler(Looper.getMainLooper())

        fun completeOnce() {
            if (finished.compareAndSet(false, true)) {
                destroyWebViewSafely(webViewRef.getAndSet(null))
                latch.countDown()
            }
        }

        fun drawAndComplete(webView: WebView, safeHeight: Int) {
            if (finished.get()) return
            try {
                val bitmap = Bitmap.createBitmap(pageWidthPx, safeHeight, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(0xFFFFFFFF.toInt())
                webView.draw(canvas)
                if (!finished.get()) {
                    bitmapRef.set(bitmap)
                } else {
                    bitmap.recycle()
                }
            } catch (t: Throwable) {
                errorRef.set(t.localizedMessage ?: t.javaClass.simpleName)
                Logger.logError(context, TAG, "Erro ao capturar bitmap da WebView HTML", t)
            } finally {
                completeOnce()
            }
        }

        fun captureWebView(webView: WebView, targetHeightPx: Int, currentHeightPx: Int) {
            if (finished.get()) return
            try {
                val safeHeight = targetHeightPx.coerceIn(1, MAX_AUTO_HEIGHT_PX)
                if (safeHeight != currentHeightPx) {
                    val wSpec = View.MeasureSpec.makeMeasureSpec(pageWidthPx, View.MeasureSpec.EXACTLY)
                    val hSpec = View.MeasureSpec.makeMeasureSpec(safeHeight, View.MeasureSpec.EXACTLY)
                    webView.measure(wSpec, hSpec)
                    webView.layout(0, 0, pageWidthPx, safeHeight)
                    // Aguarda um frame para o Chromium repintar a área expandida antes do draw()
                    mainHandler.postDelayed({
                        drawAndComplete(webView, safeHeight)
                    }, RESIZE_REPAINT_DELAY_MS)
                } else {
                    drawAndComplete(webView, safeHeight)
                }
            } catch (t: Throwable) {
                errorRef.set(t.localizedMessage ?: t.javaClass.simpleName)
                Logger.logError(context, TAG, "Erro ao redimensionar WebView HTML", t)
                completeOnce()
            }
        }

        mainHandler.post {
            if (finished.get()) return@post
            try {
                if (wholeDocumentDrawEnabled.compareAndSet(false, true)) {
                    try {
                        WebView.enableSlowWholeDocumentDraw()
                    } catch (e: Exception) {
                        Log.w(TAG, "Não foi possível habilitar enableSlowWholeDocumentDraw", e)
                    }
                }

                val currentWebView = WebView(context).apply {
                    // Renderização em software é essencial para WebViews offscreen não saírem em branco
                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = false
                    @Suppress("DEPRECATION")
                    settings.databaseEnabled = false
                    settings.useWideViewPort = false
                    settings.loadWithOverviewMode = false
                    setBackgroundColor(0xFFFFFFFF.toInt())

                    val wSpec = View.MeasureSpec.makeMeasureSpec(pageWidthPx, View.MeasureSpec.EXACTLY)
                    val hSpec = View.MeasureSpec.makeMeasureSpec(initialHeightPx, View.MeasureSpec.EXACTLY)
                    measure(wSpec, hSpec)
                    layout(0, 0, pageWidthPx, initialHeightPx)
                }

                webViewRef.set(currentWebView)
                if (finished.get()) {
                    destroyWebViewSafely(webViewRef.getAndSet(null))
                    return@post
                }

                currentWebView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (finished.get()) return
                        mainHandler.postDelayed({
                            if (finished.get()) return@postDelayed
                            if (explicitHeightPx != null) {
                                captureWebView(currentWebView, explicitHeightPx, initialHeightPx)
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
                                        @Suppress("DEPRECATION")
                                        currentWebView.contentHeight > 0 -> (currentWebView.contentHeight * density).toInt()
                                        else -> initialHeightPx
                                    }
                                    captureWebView(currentWebView, measuredHeight, initialHeightPx)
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
                            errorRef.set(description ?: "WebView error $errorCode")
                            completeOnce()
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        // Só aborta se o erro for no frame principal; ignora falhas de subrecursos (ex: favicon)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request?.isForMainFrame == true) {
                            errorRef.set(error?.description?.toString() ?: "WebView main frame error")
                            completeOnce()
                        }
                    }
                }

                currentWebView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            } catch (t: Throwable) {
                errorRef.set(t.localizedMessage ?: t.javaClass.simpleName)
                Logger.logError(context, TAG, "Erro ao inicializar WebView para printHtml", t)
                completeOnce()
            }
        }

        val completed = try {
            latch.await(RENDER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            errorRef.compareAndSet(null, "Renderização HTML interrompida")
            false
        }

        if (!completed) {
            finished.set(true)
            // Garante destruição da WebView na main thread para nunca vazar memória no timeout
            mainHandler.post {
                destroyWebViewSafely(webViewRef.getAndSet(null))
                bitmapRef.getAndSet(null)?.let { leaked ->
                    if (!leaked.isRecycled) leaked.recycle()
                }
            }
            Logger.logError(context, TAG, "HTML rendering timed out after ${RENDER_TIMEOUT_SECONDS}s")
        }

        val bitmap = bitmapRef.getAndSet(null)
        if (completed && bitmap != null) {
            return try {
                Log.d(TAG, "HTML rendered successfully (${bitmap.width}x${bitmap.height}), printing")
                UsbPrinterImageHelper.printBitmap(context, options, bitmap, device, align)
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
        } else if (bitmap != null && !bitmap.isRecycled) {
            bitmap.recycle()
        }

        val detail = errorRef.get() ?: if (!completed) "Timeout de renderização" else "Falha de renderização"
        Logger.logError(context, TAG, "Failed to render HTML to bitmap: $detail")
        return UsbConnectionHelper.createErrorResponse("Erro ao renderizar HTML para bitmap ($detail).")
    }
}
