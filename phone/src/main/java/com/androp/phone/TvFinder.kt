package com.androp.phone

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Finds a paired TV on the local network by its mDNS announcement, after its address changed. */
object TvFinder {
    private const val SERVICE_TYPE = "_androp._tcp"

    /** Blocks for up to [timeoutMs]; returns (host, port) or null. Call off the main thread. */
    @Suppress("DEPRECATION")
    fun find(context: Context, tvId: String, timeoutMs: Long = 6000): Pair<String, Int>? {
        val nsd = context.getSystemService(NsdManager::class.java)
        val done = CountDownLatch(1)
        val resolving = AtomicBoolean(false)
        var result: Pair<String, Int>? = null

        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) { resolving.set(false) }
            override fun onServiceResolved(info: NsdServiceInfo) {
                val host = pickHost(info)
                if (host != null) {
                    result = host to info.port
                    done.countDown()
                } else {
                    resolving.set(false)
                }
            }
        }
        val discovery = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                // The TV registers as "Androp-<id>"; the system may append " (2)" on a name clash.
                if (info.serviceName.startsWith("Androp-$tvId") && resolving.compareAndSet(false, true)) {
                    nsd.resolveService(info, resolveListener)
                }
            }
            override fun onStartDiscoveryFailed(type: String, code: Int) { done.countDown() }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onServiceLost(info: NsdServiceInfo) {}
        }

        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
            done.await(timeoutMs, TimeUnit.MILLISECONDS)
        } finally {
            runCatching { nsd.stopServiceDiscovery(discovery) }
        }
        return result
    }

    @Suppress("DEPRECATION")
    private fun pickHost(info: NsdServiceInfo): String? {
        val addresses: List<InetAddress> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) info.hostAddresses
            else listOfNotNull(info.host)
        val addr = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull() ?: return null
        val text = addr.hostAddress ?: return null
        return if (addr is Inet6Address) "[${text.substringBefore('%')}]" else text
    }
}
