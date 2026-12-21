package com.androp.phone

import android.content.Context
import android.net.Uri

/** The TV this phone sends to, as read from its QR code. */
data class Pairing(
    val host: String,
    val port: Int,
    val token: String,
    val id: String,
    val name: String,
) {
    val address get() = "$host:$port"

    companion object {
        private const val PREFS = "pairing"

        /** Parses `androp://pair?h=…&p=…&t=…&id=…&n=…`; null if it is not an Androp code. */
        fun parse(raw: String?): Pairing? {
            val uri = runCatching { Uri.parse(raw ?: return null) }.getOrNull() ?: return null
            if (uri.scheme != "androp" || uri.authority != "pair") return null
            val host = uri.getQueryParameter("h") ?: return null
            val port = uri.getQueryParameter("p")?.toIntOrNull() ?: return null
            val token = uri.getQueryParameter("t") ?: return null
            val id = uri.getQueryParameter("id") ?: return null
            val name = uri.getQueryParameter("n") ?: "TV"
            return Pairing(host, port, token, id, name)
        }

        fun load(context: Context): Pairing? {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return Pairing(
                host = p.getString("host", null) ?: return null,
                port = p.getInt("port", -1).takeIf { it > 0 } ?: return null,
                token = p.getString("token", null) ?: return null,
                id = p.getString("id", null) ?: return null,
                name = p.getString("name", null) ?: "TV",
            )
        }

        fun save(context: Context, pairing: Pairing) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("host", pairing.host)
                .putInt("port", pairing.port)
                .putString("token", pairing.token)
                .putString("id", pairing.id)
                .putString("name", pairing.name)
                .apply()
        }

        fun clear(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }
}
