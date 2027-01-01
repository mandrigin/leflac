package app.nogarbo.leflac

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.Inet4Address
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

// All callbacks, including disposal by Compose, run on the main thread.
internal fun speakers(context: Context) = callbackFlow {
    val nsd = context.getSystemService(NsdManager::class.java)
    val callbacks = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
    val found = mutableMapOf<String, Speaker>()
    var stopped = false

    fun remove(name: String) {
        val cb = callbacks.remove(name) ?: return
        runCatching { nsd.unregisterServiceInfoCallback(cb) }
        if (found.remove(name) != null) trySend(found.values.toList())
    }

    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            val name = info.serviceName
            if (stopped || callbacks.containsKey(name)) return
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceUpdated(updated: NsdServiceInfo) {
                    if (callbacks[name] !== this) return
                    val ip = updated.hostAddresses.filterIsInstance<Inet4Address>()
                        .firstOrNull { !it.isLoopbackAddress && !it.isMulticastAddress && !it.isAnyLocalAddress }
                    if (ip == null || updated.port !in 1..65535) found.remove(name)
                    else found[name] = Speaker(name, ip.hostAddress!!, updated.port)
                    trySend(found.values.toList())
                }
                override fun onServiceLost() { if (callbacks[name] === this) remove(name) }
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    callbacks.remove(name, this)
                }
                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            callbacks[name] = cb
            runCatching { nsd.registerServiceInfoCallback(info, context.mainExecutor, cb) }
                .onFailure { callbacks.remove(name) }
        }

        override fun onServiceLost(info: NsdServiceInfo) = remove(info.serviceName)
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, code: Int) { close(IllegalStateException()) }
        override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
    }
    nsd.discoverServices("_airplay._tcp", NsdManager.PROTOCOL_DNS_SD, null as android.net.Network?,
        context.mainExecutor, listener)
    awaitClose {
        stopped = true
        runCatching { nsd.stopServiceDiscovery(listener) }
        callbacks.keys.toList().forEach(::remove)
    }
}
