package com.netdoctor

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.time.Instant

class NetworkSampler(context: Context) {
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    suspend fun run(durationMillis: Long, onSample: (String) -> Unit) {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < durationMillis) {
            val timestamp = Instant.now().toString()
            val vpn = isVpnActive()
            val probe = withContext(Dispatchers.IO) { tcpProbe("1.1.1.1", 443, 2500) }
            val line = "$timestamp vpn=$vpn tcp_connect_ms=${probe ?: "timeout"}"
            onSample(line)
            delay(1000)
        }
    }

    private fun isVpnActive(): Boolean {
        val network = connectivity.activeNetwork ?: return false
        val caps = connectivity.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun tcpProbe(host: String, port: Int, timeoutMs: Int): Long? {
        val start = System.nanoTime()
        return try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            (System.nanoTime() - start) / 1_000_000
        } catch (_: Exception) {
            null
        }
    }
}
