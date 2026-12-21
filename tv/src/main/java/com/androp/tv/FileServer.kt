package com.androp.tv

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.webkit.MimeTypeMap
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * A minimal HTTP server, the phone's only way in.
 *
 *   GET  /info    -> {"name": ..., "id": ...}            (checks the token)
 *   POST /upload  -> streams the body into a new file
 *
 * Every request must carry the header `X-Androp-Token` from the QR code.
 * Upload headers: `X-File-Name` (URL-encoded), `Content-Type`, and either
 * `Content-Length` or `Transfer-Encoding: chunked`.
 */
class FileServer(
    private val context: Context,
    private val onReceived: (String) -> Unit,
) {
    private var serverSocket: ServerSocket? = null
    private val saver = FileSaver(context)
    private val store = ReceivedStore.get(context)

    /** Starts listening, on [preferredPort] if it is free, and returns the actual port. */
    fun start(preferredPort: Int): Int {
        val ss = ServerSocket().apply { reuseAddress = true }
        try {
            ss.bind(InetSocketAddress(preferredPort))
        } catch (e: IOException) {
            ss.bind(InetSocketAddress(0))
        }
        serverSocket = ss
        thread(name = "androp-accept", isDaemon = true) {
            while (!ss.isClosed) {
                val client = try { ss.accept() } catch (e: IOException) { break }
                thread(name = "androp-client", isDaemon = true) { handle(client) }
            }
        }
        return ss.localPort
    }

    fun stop() {
        try { serverSocket?.close() } catch (_: IOException) {}
        serverSocket = null
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 30_000
            val input = BufferedInputStream(s.getInputStream(), 64 * 1024)
            val out = BufferedOutputStream(s.getOutputStream())
            try {
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return respond(out, 400, error("bad request"))
                val method = parts[0]
                val path = parts[1].substringBefore('?')

                val headers = HashMap<String, String>()
                while (true) {
                    val line = readLine(input) ?: return
                    if (line.isEmpty()) break
                    val i = line.indexOf(':')
                    if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
                    if (headers.size > 100) return respond(out, 431, error("too many headers"))
                }

                val expected = TvIdentity.get(context).token.toByteArray()
                val given = (headers["x-androp-token"] ?: "").toByteArray()
                if (!MessageDigest.isEqual(expected, given)) {
                    return respond(out, 401, error("not paired"))
                }

                when {
                    method == "GET" && path == "/info" -> respond(
                        out, 200,
                        JSONObject()
                            .put("name", TvIdentity.deviceName(context))
                            .put("id", TvIdentity.get(context).id)
                            .toString()
                    )
                    method == "POST" && path == "/upload" -> handleUpload(headers, input, out)
                    else -> respond(out, 404, error("not found"))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Request failed", e)
                runCatching { respond(out, 500, error(e.message ?: "error")) }
            }
        }
    }

    private fun handleUpload(headers: Map<String, String>, input: InputStream, out: OutputStream) {
        val name = sanitize(URLDecoder.decode(headers["x-file-name"] ?: "file", "UTF-8"))
        val mime = headers["content-type"]?.substringBefore(';')?.trim()
            ?.takeIf { it.contains('/') && it != "application/octet-stream" }
            ?: guessMime(name)
        val chunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
        val length = headers["content-length"]?.toLongOrNull()
        val body: InputStream = when {
            chunked -> ChunkedInputStream(input)
            length != null -> LimitedInputStream(input, length)
            else -> return respond(out, 411, error("length required"))
        }
        val total = if (chunked) -1L else length!!

        val target = saver.create(name, mime)
        var ok = false
        try {
            var copied = 0L
            var lastUpdate = 0L
            TvState.transfer.value = TvState.Transfer(name, 0, total)
            target.output.use { o ->
                val buf = ByteArray(128 * 1024)
                while (true) {
                    val n = body.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    copied += n
                    val now = SystemClock.uptimeMillis()
                    if (now - lastUpdate > 250) {
                        lastUpdate = now
                        TvState.transfer.value = TvState.Transfer(name, copied, total)
                    }
                }
            }
            if (!chunked && copied != total) throw EOFException("Upload of $name was cut off")
            val finalName = target.finish()
            ok = true
            store.add(ReceivedFile(finalName, target.uri.toString(), mime, copied, System.currentTimeMillis()))
            onReceived(finalName)
            respond(out, 200, JSONObject().put("saved", finalName).toString())
        } finally {
            if (!ok) target.abort()
            TvState.transfer.value = null
        }
    }

    private fun respond(out: OutputStream, code: Int, body: String) {
        val bytes = body.toByteArray()
        val reason = when (code) {
            200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"
            411 -> "Length Required"; 431 -> "Request Header Fields Too Large"; else -> "Error"
        }
        out.write(
            ("HTTP/1.1 $code $reason\r\nContent-Type: application/json\r\n" +
                "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray()
        )
        out.write(bytes)
        out.flush()
    }

    private fun error(message: String) = JSONObject().put("error", message).toString()

    companion object {
        private const val TAG = "AndropServer"

        /** Reads one CRLF-terminated line; null at end of stream. */
        fun readLine(input: InputStream): String? {
            val buf = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return if (buf.size() == 0) null else buf.toString("UTF-8")
                if (b == '\n'.code) break
                if (b != '\r'.code) buf.write(b)
                if (buf.size() > 8192) throw IOException("Line too long")
            }
            return buf.toString("UTF-8")
        }

        fun sanitize(name: String): String {
            val cleaned = name.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[\\u0000-\\u001f:*?\"<>|]"), "_")
                .trim().trimStart('.')
                .take(200)
            return cleaned.ifEmpty { "file" }
        }

        fun guessMime(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
    }
}

/** Exposes exactly [remaining] bytes of the underlying stream. */
private class LimitedInputStream(private val input: InputStream, private var remaining: Long) : InputStream() {
    override fun read(): Int {
        if (remaining <= 0) return -1
        val b = input.read()
        if (b >= 0) remaining--
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (remaining <= 0) return -1
        val n = input.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (n > 0) remaining -= n
        return n
    }
}

/** Decodes an HTTP/1.1 chunked request body. */
private class ChunkedInputStream(private val input: InputStream) : InputStream() {
    private var remaining = 0L
    private var eof = false

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (eof) return -1
        if (remaining == 0L) {
            val sizeLine = FileServer.readLine(input) ?: throw EOFException()
            remaining = sizeLine.substringBefore(';').trim().toLong(16)
            if (remaining == 0L) {
                // Skip trailers up to the blank line that ends the body.
                while (!FileServer.readLine(input).isNullOrEmpty()) { }
                eof = true
                return -1
            }
        }
        val n = input.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (n < 0) throw EOFException()
        remaining -= n
        if (remaining == 0L) FileServer.readLine(input) // CRLF after the chunk's data
        return n
    }
}
