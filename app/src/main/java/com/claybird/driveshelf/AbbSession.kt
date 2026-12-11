package com.claybird.driveshelf

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume

/**
 * Keeps the AudiobookBay login alive.
 *
 * Two layers:
 *  1. The site's session cookies are backed up (encrypted) after every login and refresh, and put back
 *     with a long expiry whenever the web view has lost them.
 *  2. If the person chose "remember", the username and password are kept encrypted with a key that never
 *     leaves the phone's Keystore, and a hidden web view signs in again when the session has lapsed.
 */
object AbbSession {
    private const val ALIAS = "bookee_abb_session"
    private const val PREFS = "abb_session"
    private val lock = Mutex()

    private fun prefs() = AppModel.appContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun enc(text: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun dec(text: String): String? = runCatching {
        val b = Base64.decode(text, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b.copyOfRange(0, 12)))
        String(c.doFinal(b, 12, b.size - 12))
    }.getOrNull()

    // ---- saved login ----

    fun saveLogin(user: String, pass: String) {
        prefs().edit().putString("user", enc(user)).putString("pass", enc(pass)).apply()
    }

    fun savedUser(): String? = prefs().getString("user", null)?.let { dec(it) }

    fun hasLogin(): Boolean = savedUser() != null && prefs().getString("pass", null)?.let { dec(it) } != null

    fun forgetLogin() {
        prefs().edit().remove("user").remove("pass").remove("cookies").remove("cookies_host").apply()
    }

    // ---- cookies ----

    private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/').lowercase()

    /** Remembers the site's cookies so a lost web-view session can be put back. */
    fun snapshot(url: String) {
        val cookies = CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() } ?: return
        prefs().edit().putString("cookies", enc(cookies)).putString("cookies_host", hostOf(url)).apply()
    }

    /** Puts back any saved cookie the web view no longer has, with a long expiry so it survives restarts. */
    fun restore(url: String) {
        val p = prefs()
        if (p.getString("cookies_host", null) != hostOf(url)) return
        val saved = p.getString("cookies", null)?.let { dec(it) } ?: return
        val cm = CookieManager.getInstance()
        val have = cm.getCookie(url).orEmpty().split(';').map { it.trim().substringBefore('=') }.toSet()
        var changed = false
        saved.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { pair ->
            if (pair.substringBefore('=') !in have) {
                cm.setCookie(url, "$pair; Max-Age=31536000; Path=/; Secure")
                changed = true
            }
        }
        if (changed) cm.flush()
    }

    /** Stores cookies the site sent with an ordinary request, so a sliding session keeps sliding. */
    fun absorb(url: String, setCookieHeaders: List<String>) {
        if (setCookieHeaders.isEmpty()) return
        val cm = CookieManager.getInstance()
        setCookieHeaders.forEach { cm.setCookie(url, it) }
        cm.flush()
        snapshot(url)
    }

    // ---- silent sign-in ----

    private fun fillScript(user: String, pass: String) = """
        (function(u,p){
          var pw=document.querySelector('input[type=password]'); if(!pw) return 'nofield';
          var form=pw.form; var inputs=Array.prototype.slice.call((form||document).querySelectorAll('input'));
          var user=null; for(var i=0;i<inputs.length;i++){var t=(inputs[i].type||'text').toLowerCase(); if(t==='text'||t==='email'){user=inputs[i];break;}}
          if(!user) return 'nouser';
          function set(el,v){var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value'); d.set.call(el,v); el.dispatchEvent(new Event('input',{bubbles:true})); el.dispatchEvent(new Event('change',{bubbles:true}));}
          set(user,u); set(pw,p);
          inputs.forEach(function(c){ if(c.type==='checkbox' && /remember|stay|keep/i.test((c.name||'')+(c.id||'')) && !c.checked) c.checked=true; });
          if(form){ var b=form.querySelector('[type=submit],button'); if(b) b.click(); else form.submit(); }
          return 'ok';
        })(${JSONObject.quote(user)},${JSONObject.quote(pass)})
    """.trimIndent()

    /** Signs in again with the saved login in a hidden web view. True when the site let us in. */
    suspend fun relogin(hostUrl: String): Boolean = lock.withLock {
        val user = savedUser() ?: return false
        val pass = prefs().getString("pass", null)?.let { dec(it) } ?: return false
        withContext(Dispatchers.Main) {
            var wv: WebView? = null
            try {
                withTimeoutOrNull(35_000L) {
                    suspendCancellableCoroutine<Boolean> { cont ->
                        val view = WebView(AppModel.appContext())
                        wv = view
                        view.settings.javaScriptEnabled = true
                        view.settings.domStorageEnabled = true
                        CookieManager.getInstance().setAcceptCookie(true)
                        var submitted = false
                        var finished = false
                        fun done(ok: Boolean) {
                            if (finished) return
                            finished = true
                            CookieManager.getInstance().flush()
                            if (ok) snapshot(hostUrl)
                            if (cont.isActive) cont.resume(ok)
                        }
                        view.webViewClient = object : HttpsUpgradeWebViewClient() {
                            override fun onPageFinished(v: WebView, url: String) {
                                if (finished) return
                                if (!submitted) {
                                    submitted = true
                                    v.evaluateJavascript(fillScript(user, pass)) { r -> if (r?.contains("ok") != true) done(false) }
                                } else {
                                    // After the form is sent we either leave the login page (signed in) or come back to it (refused).
                                    done(!url.contains("login", ignoreCase = true))
                                }
                            }
                        }
                        view.loadUrl(hostUrl.trimEnd('/') + "/member/login.php?r=%2F")
                    }
                } ?: false
            } finally {
                wv?.let { runCatching { it.stopLoading(); it.destroy() } }
            }
        }
    }
}
