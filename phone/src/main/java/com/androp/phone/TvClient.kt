package com.androp.phone

import android.content.Context
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Talks to the Androp TV app's HTTP server. All calls block: use them off the main thread. */
object TvClient {

    sealed class Located {
        data class Ok(val pairing: Pairing) : Located()
        /** The TV answered but rejected our token: its pairing code was reset. */
        data object Unauthorized : Located()
        data object Unreachable : Located()
    }

    /** One thing to send. [size] is -1 when unknown. */
    class Item(val name: String, val mime: String, val size: Long, val open: () -> InputStream)

    /** Checks the saved address; if the TV moved, finds it again on the network and saves the new address. */
    fun locate(context: Context, pairing: Pairing): Located {
        when (ping(pairing)) {
            200 -> return Located.Ok(pairing)
            401 -> return Located.Unauthorized
        }
        val (host, port) = TvFinder.find(context, pairing.id) ?: return Located.Unreachable
        val moved = pairing.copy(host = host, port = port)
        return when (ping(moved)) {
            200 -> Located.Ok(moved).also { Pairing.save(context, moved) }
            401 -> Located.Unauthorized
            else -> Located.Unreachable
        }
    }

    /** HTTP status of GET /info, or -1 if the TV could not be reached. */
    private fun ping(p: Pairing): Int = try {
        val conn = URL("http://${p.address}/info").openConnection() as HttpURLConnection
        conn.connectTimeout = 2500
        conn.readTimeout = 2500
        conn.setRequestProperty("X-Androp-Token", p.token)
        try { conn.responseCode } finally { conn.disconnect() }
    } catch (e: IOException) {
        -1
    }

    /** Uploads [item], reporting (bytes sent, total bytes or -1) as it goes. */
    fun upload(p: Pairing, item: Item, onProgress: (Long, Long) -> Unit) {
        val conn = URL("http://${p.address}/upload").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 5000
            conn.readTimeout = 60_000
            conn.setRequestProperty("X-Androp-Token", p.token)
            conn.setRequestProperty("X-File-Name", URLEncoder.encode(item.name, "UTF-8"))
            conn.setRequestProperty("Content-Type", item.mime)
            if (item.size >= 0) conn.setFixedLengthStreamingMode(item.size) else conn.setChunkedStreamingMode(64 * 1024)

            var sent = 0L
            var lastReport = 0L
            item.open().use { input ->
                conn.outputStream.use { out ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        sent += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport > 300) {
                            lastReport = now
                            onProgress(sent, item.size)
                        }
                    }
                }
            }
            onProgress(sent, item.size)
            val code = conn.responseCode
            if (code != 200) {
                val detail = conn.errorStream?.bufferedReader()?.readText().orEmpty()
                throw IOException("TV refused ${item.name} (HTTP $code) $detail".trim())
            }
        } finally {
            conn.disconnect()
        }
    }
}
