package com.claybird.driveshelf

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Google Drive access via Play Services authorization. No server, no client secret in the app. */
object Auth {
    private const val READONLY = "https://www.googleapis.com/auth/drive.readonly"
    private const val APPDATA = "https://www.googleapis.com/auth/drive.appdata"
    private const val WRITE = "https://www.googleapis.com/auth/drive"
    private var writeCached: String? = null
    private var writeCachedAt = 0L

    /** Asked for only when you choose to save artwork to a Drive folder. Normal reading never needs it. */
    fun writeRequest(): AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(WRITE)))
        .build()

    @Synchronized
    fun acceptWrite(r: AuthorizationResult) {
        writeCached = r.accessToken
        writeCachedAt = System.currentTimeMillis()
    }

    @Synchronized
    fun writeToken(ctx: Context): String {
        val now = System.currentTimeMillis()
        writeCached?.let { if (now - writeCachedAt < 45 * 60_000L) return it }
        val r = try {
            Tasks.await(Identity.getAuthorizationClient(ctx).authorize(writeRequest()), 30, TimeUnit.SECONDS)
        } catch (e: Exception) {
            throw IOException("Google authorization failed: ${e.message}", e)
        }
        if (r.hasResolution()) throw IOException("Saving to Drive hasn't been approved yet.")
        val t = r.accessToken ?: throw IOException("No access token returned")
        writeCached = t
        writeCachedAt = now
        return t
    }

    private var cached: String? = null
    private var cachedAt = 0L

    fun request(): AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(READONLY), Scope(APPDATA)))
        .build()

    @Synchronized
    fun accept(r: AuthorizationResult) {
        cached = r.accessToken
        cachedAt = System.currentTimeMillis()
    }

    @Synchronized
    fun invalidate() {
        cached = null
    }

    /** Blocking. Call from a background thread only (OkHttp interceptors already are). */
    @Synchronized
    fun token(ctx: Context, force: Boolean = false): String {
        val now = System.currentTimeMillis()
        val c = cached
        if (!force && c != null && now - cachedAt < 45 * 60_000L) return c
        val r = try {
            Tasks.await(Identity.getAuthorizationClient(ctx).authorize(request()), 30, TimeUnit.SECONDS)
        } catch (e: Exception) {
            throw IOException("Google authorization failed: ${e.message}", e)
        }
        if (r.hasResolution()) throw IOException("Sign-in required. Open the app and connect Google Drive.")
        val t = r.accessToken ?: throw IOException("No access token returned")
        cached = t
        cachedAt = now
        return t
    }
}
