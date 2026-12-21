package com.androp.tv

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var qr: ImageView
    private lateinit var address: TextView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var empty: TextView
    private val adapter = FilesAdapter(::open, ::confirmDelete)
    private val store by lazy { ReceivedStore.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        qr = findViewById(R.id.qr)
        address = findViewById(R.id.address)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        empty = findViewById(R.id.empty)
        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }
        findViewById<Button>(R.id.reset).setOnClickListener { confirmReset() }

        ReceiverService.start(this)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { TvState.port.collect { showPairingCode() } }
                launch {
                    store.files.collect {
                        adapter.items = it
                        empty.visibility = if (it.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
                launch { TvState.transfer.collect { showTransfer(it) } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        showPairingCode() // the IP address may have changed while we were away
    }

    private fun showPairingCode() {
        val port = TvState.port.value
        val ip = NetUtil.localIpv4(this)
        if (port < 0 || ip == null) {
            qr.setImageDrawable(null)
            address.text = getString(if (ip == null) R.string.no_network else R.string.starting)
            return
        }
        val id = TvIdentity.get(this)
        val payload = Uri.Builder().scheme("androp").authority("pair")
            .appendQueryParameter("h", ip)
            .appendQueryParameter("p", port.toString())
            .appendQueryParameter("t", id.token)
            .appendQueryParameter("id", id.id)
            .appendQueryParameter("n", TvIdentity.deviceName(this))
            .build().toString()
        qr.setImageBitmap(QrCode.render(payload, 512))
        address.text = getString(R.string.address, TvIdentity.deviceName(this), "$ip:$port")
    }

    private fun showTransfer(t: TvState.Transfer?) {
        if (t == null) {
            status.text = getString(R.string.waiting)
            progress.visibility = View.INVISIBLE
            return
        }
        progress.visibility = View.VISIBLE
        if (t.total > 0) {
            progress.isIndeterminate = false
            progress.max = 1000
            progress.progress = (t.received * 1000 / t.total).toInt()
            status.text = getString(
                R.string.receiving_of, t.name,
                Formatter.formatShortFileSize(this, t.received), Formatter.formatShortFileSize(this, t.total)
            )
        } else {
            progress.isIndeterminate = true
            status.text = getString(R.string.receiving, t.name, Formatter.formatShortFileSize(this, t.received))
        }
    }

    private fun open(f: ReceivedFile) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse(f.uri), f.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.no_app, f.mime), Toast.LENGTH_LONG).show()
        } catch (e: SecurityException) {
            Toast.makeText(this, R.string.open_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmDelete(f: ReceivedFile) {
        AlertDialog.Builder(this)
            .setTitle(f.name)
            .setItems(arrayOf(getString(R.string.delete_file), getString(R.string.remove_from_list))) { _, which ->
                if (which == 0) runCatching { contentResolver.delete(Uri.parse(f.uri), null, null) }
                store.remove(f)
            }
            .show()
    }

    private fun confirmReset() {
        AlertDialog.Builder(this)
            .setTitle(R.string.reset_title)
            .setMessage(R.string.reset_message)
            .setPositiveButton(R.string.reset_confirm) { _, _ ->
                TvIdentity.resetToken(this)
                showPairingCode()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}

private class FilesAdapter(
    private val onOpen: (ReceivedFile) -> Unit,
    private val onLongPress: (ReceivedFile) -> Unit,
) : RecyclerView.Adapter<FilesAdapter.Holder>() {

    var items: List<ReceivedFile> = emptyList()
        set(value) {
            field = value
            @Suppress("NotifyDataSetChanged")
            notifyDataSetChanged()
        }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.name)
        val meta: TextView = view.findViewById(R.id.meta)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_file, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val f = items[position]
        val ctx = holder.itemView.context
        holder.name.text = f.name
        holder.meta.text = ctx.getString(
            R.string.file_meta,
            Formatter.formatShortFileSize(ctx, f.size),
            DateUtils.formatDateTime(
                ctx, f.time,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
            )
        )
        holder.itemView.setOnClickListener { onOpen(f) }
        holder.itemView.setOnLongClickListener { onLongPress(f); true }
    }

    override fun getItemCount() = items.size
}
