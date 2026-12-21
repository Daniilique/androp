package com.androp.phone

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var tvName: TextView
    private lateinit var tvAddress: TextView
    private lateinit var status: TextView
    private lateinit var send: Button
    private lateinit var check: Button
    private lateinit var forget: Button

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) UploadService.send(this, uris)
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        tvName = findViewById(R.id.tv_name)
        tvAddress = findViewById(R.id.tv_address)
        status = findViewById(R.id.status)
        send = findViewById(R.id.send)
        check = findViewById(R.id.check)
        forget = findViewById(R.id.forget)

        findViewById<Button>(R.id.scan).setOnClickListener { scan() }
        send.setOnClickListener { pickFiles.launch(arrayOf("*/*")) }
        check.setOnClickListener { checkConnection() }
        forget.setOnClickListener {
            Pairing.clear(this)
            refresh()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                UploadStatus.text.collect {
                    status.text = it
                    status.visibility = if (it.isEmpty()) View.GONE else View.VISIBLE
                }
            }
        }

        refresh()
        handleDeepLink(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDeepLink(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    /** Scanning the TV's code with the regular camera app opens this link. */
    private fun handleDeepLink(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) pairWith(intent.dataString)
    }

    private fun scan() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { pairWith(it.rawValue) }
            .addOnFailureListener { Toast.makeText(this, getString(R.string.scanner_failed, it.message), Toast.LENGTH_LONG).show() }
    }

    private fun pairWith(raw: String?) {
        val pairing = Pairing.parse(raw)
        if (pairing == null) {
            Toast.makeText(this, R.string.not_androp_code, Toast.LENGTH_LONG).show()
            return
        }
        Pairing.save(this, pairing)
        refresh()
        checkConnection()
    }

    private fun checkConnection() {
        val pairing = Pairing.load(this) ?: return
        check.isEnabled = false
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { TvClient.locate(this@MainActivity, pairing) }
            check.isEnabled = true
            refresh()
            val message = when (result) {
                is TvClient.Located.Ok -> getString(R.string.connected, result.pairing.name)
                TvClient.Located.Unauthorized -> getString(R.string.pairing_reset)
                TvClient.Located.Unreachable -> getString(R.string.unreachable, pairing.name)
            }
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun refresh() {
        val pairing = Pairing.load(this)
        tvName.text = pairing?.name ?: getString(R.string.no_tv)
        tvAddress.text = pairing?.address ?: getString(R.string.no_tv_hint)
        send.isEnabled = pairing != null
        check.isEnabled = pairing != null
        forget.visibility = if (pairing != null) View.VISIBLE else View.GONE
    }
}
