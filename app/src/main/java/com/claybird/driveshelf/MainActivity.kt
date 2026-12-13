package com.claybird.driveshelf

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.Identity

class MainActivity : ComponentActivity() {

    private val authLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        try {
            val r = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(res.data)
            Auth.accept(r)
            AppModel.onSignedIn()
        } catch (e: Exception) {
            AppModel.setMessage("Sign-in failed: ${e.message}")
        }
    }

    private var writeCallback: ((Boolean) -> Unit)? = null

    private val writeLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val ok = try {
            Auth.acceptWrite(Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(res.data))
            true
        } catch (e: Exception) {
            false
        }
        writeCallback?.invoke(ok)
        writeCallback = null
    }

    private fun requestWrite(cb: (Boolean) -> Unit) {
        Identity.getAuthorizationClient(this).authorize(Auth.writeRequest())
            .addOnSuccessListener { r ->
                if (r.hasResolution()) {
                    writeCallback = cb
                    writeLauncher.launch(IntentSenderRequest.Builder(r.pendingIntent!!.intentSender).build())
                } else {
                    Auth.acceptWrite(r)
                    cb(true)
                }
            }
            .addOnFailureListener { cb(false) }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val code = event.keyCode
        if (code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN || code == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
            val h = VolumeKeys.handler
            if (h != null) {
                // Act on the press (and on holding the button down to keep turning); swallow the release too.
                if (event.action == android.view.KeyEvent.ACTION_UP) return true
                if (h(code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onStart() {
        super.onStart()
        AppModel.onAppVisible(true)
        ensureTorrentServiceRunning(this)
    }

    override fun onStop() {
        AppModel.onAppVisible(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppTheme.init(this)
        AppModel.init(this)
        AppModel.requestWriteAccess = ::requestWrite
        AppModel.trySilentSignIn()
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            val dark = appDark()
            val ctx = LocalContext.current
            val view = androidx.compose.ui.platform.LocalView.current
            androidx.compose.runtime.SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            val scheme = when {
                Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = scheme) { App(onSignIn = ::signIn) }
        }
    }

    private fun signIn() {
        Identity.getAuthorizationClient(this).authorize(Auth.request())
            .addOnSuccessListener { r ->
                if (r.hasResolution()) {
                    authLauncher.launch(IntentSenderRequest.Builder(r.pendingIntent!!.intentSender).build())
                } else {
                    Auth.accept(r)
                    AppModel.onSignedIn()
                }
            }
            .addOnFailureListener { AppModel.setMessage("Sign-in failed: ${it.message}") }
    }
}
