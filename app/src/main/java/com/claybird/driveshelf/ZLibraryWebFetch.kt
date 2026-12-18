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

    const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    suspend fun fetch(
        context: Context,
        host: String,
        pathAndQuery: String,
        form: Map<String, String>?,
        cookies: Map<String, String>,
    ): Reply {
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
            val uid = cookies["remix_userid"]
            val ukey = cookies["remix_userkey"]
            if (!uid.isNullOrBlank() && !ukey.isNullOrBlank()) {
                append("o.headers['remix-userid']=").append(JSONObject.quote(uid)).append(";")
                append("o.headers['remix-userkey']=").append(JSONObject.quote(ukey)).append(";")
            }
            append("fetch(").append(JSONObject.quote(url)).append(",o)")
            append(".then(function(r){return r.text().then(function(t){ZB.done(r.status,t);});})")
            append(".catch(function(e){ZB.done(0,String(e));});})();")
        }
        return runOnPage(context, host, host.trimEnd('/') + "/", script, cookies) { it.trimStart().startsWith("{") }
    }

    /**
     * Loads the site's own search page (what you see in the browser) in the hidden WebView, signed in with your
     * session, and reads the result cards out of it. Returns a JSON array of {id, hash, title, author, ext, ...}.
     */
    suspend fun searchPage(context: Context, host: String, searchUrl: String, cookies: Map<String, String>): Reply {
        val script = """
            (function(){try{var out=[],seen={};
            function txt(e,s){var x=e.querySelector(s);return x?x.textContent.trim():'';}
            function bookLink(c){
              var h=c.getAttribute('href');
              if(!h||h.indexOf('/book/')<0){var a=c.querySelector('a[href*="/book/"]');h=a?a.getAttribute('href'):'';}
              return (h||'').match(/\/book\/([A-Za-z0-9]+)\/([^\/?#]+)/);}
            var cards=document.querySelectorAll('z-bookcard');
            if(!cards.length){cards=document.querySelectorAll('.book-item, .resItemBox, article, [class*=bookcard]');}
            cards.forEach(function(c){
              var m=bookLink(c);
              if(!m||seen[m[1]])return;
              var all=(c.innerText||c.textContent||'');
              var ext=c.getAttribute('extension')||'';
              var year=c.getAttribute('year')||'';
              var lang=c.getAttribute('language')||'';
              if(!ext){var f=all.match(/\b([A-Za-z0-9]{2,5}),\s*[\d.]+\s*(?:KB|MB|GB)/i);if(f)ext=f[1];}
              if(!lang||!year){var l=all.match(/\b([A-Z][a-z]+(?: [A-Za-z]+)?),\s*((?:19|20)\d\d)\b/);if(l){if(!lang)lang=l[1];if(!year)year=l[2];}}
              var title=txt(c,'[slot=title]')||txt(c,'h3')||txt(c,'a[href*="/book/"]');
              if(!title)return;
              seen[m[1]]=1;
              var img=c.querySelector('img');
              out.push({id:m[1],hash:m[2],title:title,author:txt(c,'[slot=author]')||txt(c,'a[href*="/author/"]'),
                ext:ext,year:year,lang:lang,
                cover:img?(img.getAttribute('data-src')||img.getAttribute('src')||''):''});});
            if(!out.length){document.querySelectorAll('a[href*="/book/"]').forEach(function(a){
              var m=(a.getAttribute('href')||'').match(/\/book\/([A-Za-z0-9]+)\/([^\/?#]+)/);
              var t=a.textContent.trim(); if(!m||seen[m[1]]||!t)return; seen[m[1]]=1;
              out.push({id:m[1],hash:m[2],title:t,author:'',ext:'',year:'',lang:'',cover:''});});}
            ZB.done(200,JSON.stringify(out));}catch(e){ZB.done(0,String(e));}})();
        """.trimIndent()
        return runOnPage(context, host, searchUrl, script, cookies) { it.trimStart().startsWith("[") && it.trim() != "[]" }
    }

    /** Opens a book page in the WebView and returns the page's own /dl/ download link, if it shows one. */
    suspend fun findDownloadLink(context: Context, host: String, bookPageUrl: String, cookies: Map<String, String>): String? {
        val script = "(function(){var a=document.querySelector('a.addDownloadedBook[href*=\"/dl/\"]')||" +
            "document.querySelector('a[href*=\"/dl/\"]');ZB.done(200,a?a.href:'');})();"
        val reply = runOnPage(context, host, bookPageUrl, script, cookies) { it.isNotBlank() }
        return reply.body.trim().takeIf { it.startsWith("http") }
    }

    data class FileTarget(val url: String, val userAgent: String, val contentDisposition: String?, val cookie: String?)

    /** Follows a /dl/ link in the WebView until the browser starts a download, and returns the final file URL. */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun resolveDownload(context: Context, host: String, dlUrl: String, cookies: Map<String, String>): FileTarget =
        withContext(Dispatchers.Main) {
            withTimeout(60_000) {
                suspendCancellableCoroutine { cont ->
                    val webView = WebView(context.applicationContext)
                    var finished = false
                    fun finish(result: Result<FileTarget>) {
                        if (finished) return
                        finished = true
                        runCatching { webView.stopLoading(); webView.destroy() }
                        if (cont.isActive) cont.resumeWith(result)
                    }
                    webView.settings.javaScriptEnabled = true
                    webView.settings.domStorageEnabled = true
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cookies.forEach { (name, value) -> cm.setCookie(host, "$name=$value; Path=/; Secure") }
                    cm.flush()
                    webView.webViewClient = HttpsUpgradeWebViewClient()
                    webView.setDownloadListener { url, userAgent, contentDisposition, _, _ ->
                        finish(Result.success(FileTarget(url, userAgent, contentDisposition, cm.getCookie(url))))
                    }
                    cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { finish(Result.failure(IOException("cancelled"))) } }
                    webView.loadUrl(dlUrl)
                }
            }
        }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    internal suspend fun runOnPage(
        context: Context,
        host: String,
        loadUrl: String,
        script: String,
        cookies: Map<String, String>,
        desktop: Boolean = false,
        accept: (String) -> Boolean,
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
                            if (accept(body) || status == 429) {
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
                if (desktop) {
                    webView.settings.userAgentString = DESKTOP_UA
                    webView.settings.useWideViewPort = true
                    webView.settings.loadWithOverviewMode = true
                }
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
                webView.loadUrl(loadUrl)
            }
        }
    }
}
