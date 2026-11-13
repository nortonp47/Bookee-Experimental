package com.claybird.driveshelf

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow

/** App-wide light/dark choice: follow the system, or force one. */
object AppTheme {
    private var sp: SharedPreferences? = null
    val mode = MutableStateFlow("system") // system, light, dark

    fun init(ctx: Context) {
        val p = ctx.applicationContext.getSharedPreferences("bookee_ui", Context.MODE_PRIVATE)
        sp = p
        mode.value = p.getString("mode", "system") ?: "system"
    }

    fun set(m: String) {
        mode.value = m
        sp?.edit()?.putString("mode", m)?.apply()
    }
}

@Composable
fun appDark(): Boolean {
    val m by AppTheme.mode.collectAsState()
    return when (m) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
}
