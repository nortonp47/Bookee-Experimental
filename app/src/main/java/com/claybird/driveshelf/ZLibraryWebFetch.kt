package com.claybird.driveshelf

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException

/**
 * Runs a Z-Library API call from inside a hidden WebView.
 *
 * Z-Library's bot guard (DiamWall) answers plain HTTP clients with 513/307 or an HTML challenge, but lets a
 * real browser engine through (the in-app sign-in already works for the same reason). A same-origin
 * fetch() from a WebView that has loaded the site's page carries the browser's TLS fingerprint,
 * cookies and any challenge result, so the API answers normally.
 */
object ZLibraryWebFetch {
    data class Reply(val status: Int, val body: String)

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    suspend fun fetch(
        context: Context,
        host: String,
        pathAndQuery: String,
        form: Map<String, String>?,
        cookies: Map<String, String>,
    ): Reply = withContext(Dispatchers.Main) {
        withTimeout(60_000) {
            suspendCancellableCoroutine { cont ->
                val handler = Handler(Looper.getMainLooper())
                val webView = WebView(context.applicationContext)
                var done = false
                var inFlight = false
                var attempts = 0
                var last = Reply(0, "")

                fun finish(result: Result<Reply>) {
                    if (done) return
                    done = true
                    handler.removeCallbacksAndMessages(null)
                    runCatching { webView.stopLoading(); webView.destroy() }
                    if (cont.isActive) cont.resumeWith(result)
                }

                val url = host.trimEnd('/') + pathAndQuery
                val script = buildString {
                    append("(function(){var o={credentials:'include',headers:{'Accept':'application/json'}};")
                    if (form != null) {
                        val encoded = form.entries.joinToString("&") {
                            java.net.URLEncoder.encode(it.key, "UTF-8") + "=" + java.net.URLEncoder.encode(it.value, "UTF-8")
                        }
                        append("o.method='POST';o.headers['Content-Type']='application/x-www-form-urlencoded';")
                        append("o.body=").append(JSONObject.quote(encoded)).append(";")
                    }
                    append("fetch(").append(JSONObject.quote(url)).append(",o)")
                    append(".then(function(r){return r.text().then(function(t){ZB.done(r.status,t);});})")
                    append(".catch(function(e){ZB.done(0,String(e));});})();")
                }

                fun runFetch() {
                    if (done || inFlight) return
                    inFlight = true
                    webView.evaluateJavascript(script, null)
                }

                val bridge = object {
                    @JavascriptInterface
                    fun done(status: Int, body: String) {
                        handler.post {
                            inFlight = false
                            last = Reply(status, body)
                            if (body.trimStart().startsWith("{")) {
                                finish(Result.success(last))
                            } else if (++attempts < 4) {
                                // A challenge page may still be resolving and reloading; try again shortly.
                                handler.postDelayed({ runFetch() }, 2_500)
                            } else {
                                finish(Result.success(last))
                            }
                        }
                    }
                }

                webView.settings.javaScriptEnabled = true
                webView.settings.domStorageEnabled = true
                webView.addJavascriptInterface(bridge, "ZB")
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cookies.forEach { (name, value) -> cm.setCookie(host, "$name=$value; Path=/; Secure") }
                cm.flush()
                webView.webViewClient = object : HttpsUpgradeWebViewClient() {
                    override fun onPageFinished(view: WebView, pageUrl: String?) {
                        if (pageUrl != null && pageUrl.startsWith(host.trimEnd('/'))) runFetch()
                    }

                    override fun onPageStarted(view: WebView, pageUrl: String?, favicon: Bitmap?) {
                        inFlight = false
                    }
                }
                cont.invokeOnCancellation { handler.post { finish(Result.failure(IOException("cancelled"))) } }
                // Fallback in case no page-finished event arrives (blocked load).
                handler.postDelayed({ runFetch() }, 12_000)
                webView.loadUrl(host.trimEnd('/') + "/")
            }
        }
    }
}
