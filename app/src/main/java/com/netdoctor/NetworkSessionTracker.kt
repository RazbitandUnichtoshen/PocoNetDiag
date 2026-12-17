package com.netdoctor

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import org.json.JSONObject
import java.util.UUID

/** Tracks transport sessions and VPN state without exporting network identifiers. */
class NetworkSessionTracker(context: Context, private val onEvent: (JSONObject) -> Unit) {
    data class Snapshot(val sessionId: String, val transport: String, val vpnActive: Boolean, val sinceEpochMs: Long)

    private val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val lock = Any()
    private val observed = LinkedHashMap<Network, NetworkCapabilities>()
    private var defaultNetwork: Network? = null
    private var current: Snapshot? = null
    private var lastVpn: Boolean? = null
    private var started = false

    private val allCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = synchronized(lock) {
            refresh(network); reconcile("network_available")
        }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = synchronized(lock) {
            observed[network] = caps; reconcile("capabilities_changed")
        }
        override fun onLost(network: Network) = synchronized(lock) {
            observed.remove(network); reconcile("network_lost")
        }
    }

    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = synchronized(lock) {
            defaultNetwork = network; refresh(network); reconcile("default_network_changed")
        }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = synchronized(lock) {
            defaultNetwork = network; observed[network] = caps; reconcile("default_capabilities_changed")
        }
        override fun onLost(network: Network) = synchronized(lock) {
            if (defaultNetwork == network) defaultNetwork = null
            // A default-network callback can lose a network that is still available
            // to the all-networks callback. Keep it when Android still reports it.
            if (manager.getNetworkCapabilities(network) == null) observed.remove(network)
            reconcile("default_network_lost")
        }
    }

    fun start() = synchronized(lock) {
        if (started) return
        started = true
        try {
            manager.registerNetworkCallback(NetworkRequest.Builder().clearCapabilities().build(), allCallback)
            manager.registerDefaultNetworkCallback(defaultCallback)
            manager.allNetworks.forEach { refresh(it) }
            defaultNetwork = manager.activeNetwork
            reconcile("monitor_started")
        } catch (e: Exception) {
            emit("monitor_error", null, "unknown", false, e.javaClass.simpleName)
        }
    }

    fun stop() = synchronized(lock) {
        if (!started) return
        try { manager.unregisterNetworkCallback(allCallback) } catch (_: Exception) {}
        try { manager.unregisterNetworkCallback(defaultCallback) } catch (_: Exception) {}
        current?.let { emit("session_ended", it, it.transport, it.vpnActive, "monitor_stopped") }
        current = null
        started = false
    }

    fun snapshot(): Snapshot? = synchronized(lock) { current }

    private fun refresh(network: Network) {
        manager.getNetworkCapabilities(network)?.let { observed[network] = it }
    }

    private fun reconcile(reason: String) {
        val defaultCaps = defaultNetwork?.let { observed[it] ?: manager.getNetworkCapabilities(it) }
        val vpn = defaultCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val defaultIsPhysical = defaultCaps != null &&
            !defaultCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)

        val physicalCandidates = observed.values.filter { caps ->
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                 caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                 caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }
        // When VPN is the default route, Android does not reliably expose which
        // physical network carries it. Infer only if exactly one physical network
        // is visible; never pick Wi-Fi over cellular just because of a score.
        // Android can report the VPN and its physical bearer transport(s) together
        // on the default NetworkCapabilities. Prefer that explicit information.
        val transportsOnVpn = if (vpn && defaultCaps != null) {
            listOf(
                "wifi" to NetworkCapabilities.TRANSPORT_WIFI,
                "cellular" to NetworkCapabilities.TRANSPORT_CELLULAR,
                "ethernet" to NetworkCapabilities.TRANSPORT_ETHERNET
            ).filter { defaultCaps.hasTransport(it.second) }.map { it.first }
        } else emptyList()

        val physical = when {
            defaultIsPhysical -> defaultCaps
            vpn && transportsOnVpn.size == 1 -> defaultCaps
            vpn && transportsOnVpn.size > 1 -> null
            vpn -> physicalCandidates.singleOrNull()
            else -> null
        }

        val transport = when {
            vpn && transportsOnVpn.size > 1 -> "vpn_underlying_multiple"
            vpn && physical == null -> "vpn_underlying_unknown"
            physical?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            physical?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            physical?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
            else -> "unknown"
        }

        val previous = current
        if (previous == null || previous.transport != transport) {
            previous?.let { emit("session_ended", it, it.transport, it.vpnActive, reason) }
            val next = Snapshot(UUID.randomUUID().toString(), transport, vpn, System.currentTimeMillis())
            current = next
            emit("session_started", next, transport, vpn, reason)
        } else if (lastVpn == null || lastVpn != vpn) {
            val updated = previous.copy(vpnActive = vpn)
            current = updated
            emit(if (vpn) "vpn_connected" else "vpn_disconnected", updated, transport, vpn, reason)
        }
        lastVpn = vpn
    }

    private fun emit(type: String, session: Snapshot?, transport: String, vpn: Boolean, reason: String) {
        val item = JSONObject()
            .put("record_type", "network_event")
            .put("event", type)
            .put("timestamp_epoch_ms", System.currentTimeMillis())
            .put("reason", reason)
            .put("transport", transport)
            .put("vpn_active", vpn)
        if (session != null) item.put("session_id", session.sessionId)
        onEvent(item)
    }
}
