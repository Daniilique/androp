package com.androp.phone

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.IntentCompat

/** The "Send to TV" entry in the share sheet. Hands the files to [UploadService] and closes at once. */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pairing = Pairing.load(this)
        if (pairing == null) {
            Toast.makeText(this, R.string.pair_first, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }

        val uris = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(uris::add)
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(uris::addAll)
        }
        if (uris.isEmpty()) {
            intent.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(uris::add) }
        }
        val text = if (uris.isEmpty()) intent.getStringExtra(Intent.EXTRA_TEXT) else null

        if (uris.isEmpty() && text.isNullOrEmpty()) {
            Toast.makeText(this, R.string.nothing_to_send, Toast.LENGTH_SHORT).show()
        } else {
            try {
                UploadService.send(this, uris.toList(), text)
                Toast.makeText(this, getString(R.string.sending_to, pairing.name), Toast.LENGTH_SHORT).show()
            } catch (e: SecurityException) {
                // The sending app did not give us read access to what it shared.
                Toast.makeText(this, R.string.no_access, Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }
}
