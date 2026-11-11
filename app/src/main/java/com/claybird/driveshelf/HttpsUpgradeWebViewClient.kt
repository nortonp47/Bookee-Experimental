package com.claybird.driveshelf

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Android blocks cleartext http. Some sites redirect their https pages to http, which would
 * leave the in-app sign-in WebViews on an ERR_CLEARTEXT_NOT_PERMITTED error page; upgrade
 * those navigations back to https instead.
 */
open class HttpsUpgradeWebViewClient : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        if (url.startsWith("http://", ignoreCase = true)) {
            view.loadUrl("https://" + url.substring("http://".length))
            return true
        }
        return false
    }
}
