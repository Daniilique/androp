package com.androp.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sends files to the paired TV in the background, one batch after another, with a progress
 * notification. Running as a service keeps big videos going after the share sheet closes.
 */
class UploadService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val pending = AtomicInteger(0)
    @Volatile private var lastStartId = 0
    private val nm by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        createChannel()
        ServiceCompat.startForeground(
            this, PROGRESS_ID, progressNotification(getString(R.string.preparing), null, -1, 0),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        val uris = buildList {
            val clip = intent?.clipData
            if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(::add)
        }
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)

        pending.incrementAndGet()
        worker.execute {
            try {
                send(uris, text)
            } finally {
                if (pending.decrementAndGet() == 0) {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf(lastStartId)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun send(uris: List<Uri>, text: String?) {
        val saved = Pairing.load(this) ?: return finish(getString(R.string.not_paired), error = true)

        status(getString(R.string.looking_for, saved.name))
        nm.notify(PROGRESS_ID, progressNotification(getString(R.string.looking_for, saved.name), null, -1, 0))
        val pairing = when (val found = TvClient.locate(this, saved)) {
            is TvClient.Located.Ok -> found.pairing
            TvClient.Located.Unauthorized -> return finish(getString(R.string.pairing_reset), error = true)
            TvClient.Located.Unreachable -> return finish(getString(R.string.unreachable, saved.name), error = true)
        }

        val items = uris.mapNotNull { runCatching { itemFor(it) }.getOrNull() } +
            listOfNotNull(text?.let(::itemForText))
        if (items.isEmpty()) return finish(getString(R.string.nothing_to_send), error = true)

        var sent = 0
        var lastError: String? = null
        items.forEachIndexed { index, item ->
            val label = if (items.size > 1) getString(R.string.file_n_of_m, index + 1, items.size, item.name) else item.name
            try {
                TvClient.upload(pairing, item) { done, total ->
                    val percent = if (total > 0) (done * 100 / total).toInt() else -1
                    val sizes = if (total > 0) getString(
                        R.string.bytes_of, Formatter.formatShortFileSize(this, done), Formatter.formatShortFileSize(this, total)
                    ) else Formatter.formatShortFileSize(this, done)
                    status("$label · $sizes")
                    nm.notify(PROGRESS_ID, progressNotification(label, sizes, percent, 100))
                }
                sent++
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }

        if (lastError == null) {
            finish(resources.getQuantityString(R.plurals.sent, sent, sent, pairing.name), error = false)
        } else {
            finish(getString(R.string.sent_with_errors, sent, items.size, lastError), error = true)
        }
    }

    private fun itemFor(uri: Uri): TvClient.Item {
        var name: String? = null
        var size = -1L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0)
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
        var fileName = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        if (!fileName.contains('.')) {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { fileName += ".$it" }
        }
        return TvClient.Item(fileName, mime, if (size > 0) size else -1) {
            contentResolver.openInputStream(uri) ?: throw java.io.FileNotFoundException(uri.toString())
        }
    }

    private fun itemForText(text: String): TvClient.Item {
        val bytes = text.toByteArray()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return TvClient.Item("shared-text-$stamp.txt", "text/plain", bytes.size.toLong()) { bytes.inputStream() }
    }

    private fun status(text: String) {
        UploadStatus.text.value = text
    }

    private fun finish(message: String, error: Boolean) {
        status(message)
        val n = baseBuilder()
            .setContentTitle(getString(if (error) R.string.send_failed else R.string.send_done))
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        nm.notify(RESULT_ID, n)
    }

    private fun progressNotification(title: String, text: String?, percent: Int, max: Int): Notification =
        baseBuilder()
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(max, percent.coerceAtLeast(0), percent < 0)
            .build()

    @Suppress("DEPRECATION")
    private fun baseBuilder(): Notification.Builder {
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL)
        else Notification.Builder(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return b.setSmallIcon(R.drawable.ic_cast).setContentIntent(open)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    companion object {
        private const val CHANNEL = "transfers"
        private const val PROGRESS_ID = 1
        private const val RESULT_ID = 2

        /** Queues [uris] (and optionally a piece of [text]) to be sent to the paired TV. */
        fun send(context: Context, uris: List<Uri>, text: String? = null) {
            val intent = Intent(context, UploadService::class.java)
            if (uris.isNotEmpty()) {
                val clip = ClipData.newRawUri("files", uris[0])
                uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
                // Pass our read access to the shared files on to the service.
                intent.clipData = clip
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (text != null) intent.putExtra(Intent.EXTRA_TEXT, text)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
