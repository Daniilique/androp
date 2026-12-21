package com.androp.tv

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.security.SecureRandom

/** Stable device id (for network discovery) and the secret token phones must present. */
object TvIdentity {
    private const val PREFS = "identity"

    data class Identity(val id: String, val token: String)

    fun get(context: Context): Identity {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = prefs.getString("id", null) ?: randomHex(4).also { prefs.edit().putString("id", it).apply() }
        val token = prefs.getString("token", null) ?: randomHex(16).also { prefs.edit().putString("token", it).apply() }
        return Identity(id, token)
    }

    /** Issues a new token: every phone paired so far has to scan the code again. */
    fun resetToken(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("token", randomHex(16)).apply()
    }

    fun deviceName(context: Context): String =
        Settings.Global.getString(context.contentResolver, "device_name")?.takeIf { it.isNotBlank() }
            ?: Build.MODEL

    private fun randomHex(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }
}
