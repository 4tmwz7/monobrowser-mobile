package com.voluene.monobrowser.handoff

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * [Discovery] on Android's [NsdManager] (DNS-SD `_monobrowser._tcp.`, see [NsdRecords]). One DNS-SD browse serves every
 * [browse] caller; resolving is serial before Android 14 (one `resolveService` at a time) and per-service
 * `registerServiceInfoCallback` from Android 14 (it also reports address changes). A [WifiManager.MulticastLock] is held
 * from the first [publish] / [browse] until [stop], so it exists only while the feature is on.
 *
 * Callbacks of [NsdManager] arrive on its own thread; the subscribers are called from there, outside of [lock].
 */
class NsdDiscovery(context: Context) : Discovery {
    private val app = context.applicationContext
    private val nsd = app.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val handler = Handler(Looper.getMainLooper())
    private val executor: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "handoff-nsd").apply { isDaemon = true } }
    private val lock = Any()
    private var multicast: WifiManager.MulticastLock? = null
    private var wifiCallback: ConnectivityManager.NetworkCallback? = null
    private var publishFailures = 0
    private var browseFailures = 0
    private var publishRetryToken = 0
    private var browseRetryToken = 0

    private fun hasWifi(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun ensureWifiWatchLocked() {
        if (wifiCallback != null) return
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val shouldBrowse: Boolean
                synchronized(lock) {
                    publishFailures = 0
                    browseFailures = 0
                    shouldBrowse = subscribers.isNotEmpty() && browseListener == null
                }
                pumpPublish()
                if (shouldBrowse) startBrowse()
            }
        }
        if (runCatching { cm.registerNetworkCallback(request, cb) }.isSuccess) wifiCallback = cb
    }

    private fun stopWifiWatchLocked() {
        val cb = wifiCallback ?: return
        wifiCallback = null
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    private fun retryDelayMs(failures: Int): Long {
        val shift = (failures - 1).coerceIn(0, 4)
        return (RETRY_MS shl shift).coerceAtMost(MAX_RETRY_MS)
    }

    // ---- publishing ----

    private data class Spec(val id: String, val port: Int, val pairing: Boolean, val callback: String?)

    private var desired: Spec? = null
    private var registered: Pair<Spec, NsdManager.RegistrationListener>? = null
    private var publishBusy = false

    override fun publish(id: String, port: Int, pairing: Boolean, callback: String?) {
        synchronized(lock) {
            acquireMulticast()
            ensureWifiWatchLocked()
            desired = Spec(id, port, pairing, callback)
            publishFailures = 0
        }
        pumpPublish()
    }

    /** One registration change at a time: unregister a stale one, then register the wanted one (the pairing flag or callback tag changed -> re-announce; NSD cannot update TXT in place). */
    private fun pumpPublish() {
        var unregister: NsdManager.RegistrationListener? = null
        var register: Spec? = null
        synchronized(lock) {
            if (publishBusy) return
            val want = desired
            val have = registered
            if (have != null && have.first != want) {
                publishBusy = true
                unregister = have.second
            } else if (have == null && want != null) {
                if (!hasWifi()) return
                publishBusy = true
                register = want
            }
        }
        unregister?.let { listener ->
            try { nsd.unregisterService(listener) } catch (e: Exception) { log("unregister failed", e); registrationDone(null) }
        }
        register?.let { spec ->
            val info = NsdServiceInfo().apply {
                serviceName = NsdRecords.serviceName(spec.id)
                serviceType = Pairing.SERVICE_TYPE
                port = spec.port
                NsdRecords.txt(spec.id, spec.pairing, spec.callback).forEach { (k, v) -> setAttribute(k, v) }
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = registrationDone(spec to this)
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    log("registration failed: $errorCode")
                    registrationDone(null, retry = true)
                }
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = registrationDone(null)
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    log("unregistration failed: $errorCode")
                    registrationDone(null)
                }
            }
            try { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) } catch (e: Exception) { log("register failed", e); registrationDone(null, retry = true) }
        }
    }

    private fun registrationDone(now: Pair<Spec, NsdManager.RegistrationListener>?, retry: Boolean = false) {
        val delayMs: Long?
        val token: Int
        synchronized(lock) {
            registered = now
            publishBusy = false
            if (retry && desired != null && hasWifi()) {
                publishFailures++
                delayMs = retryDelayMs(publishFailures)
                token = ++publishRetryToken
            } else {
                if (now != null) publishFailures = 0
                delayMs = null
                token = publishRetryToken
            }
        }
        if (delayMs != null) {
            handler.postDelayed({ if (synchronized(lock) { publishRetryToken == token && desired != null }) pumpPublish() }, delayMs)
        } else if (!retry) {
            pumpPublish()
        }
    }

    // ---- browsing ----

    private class Subscriber(val onUp: (DiscoveredService) -> Unit, val onDown: (String) -> Unit)

    private val subscribers = ArrayList<Subscriber>()
    private var browseListener: NsdManager.DiscoveryListener? = null
    /** Resolved services by DNS-SD instance name (kept for onServiceLost, which only knows the name). */
    private val known = HashMap<String, DiscoveredService>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private val infoCallbacks = HashMap<String, Any>()

    override fun browse(onUp: (DiscoveredService) -> Unit, onDown: (String) -> Unit): () -> Unit {
        val subscriber = Subscriber(onUp, onDown)
        val replay: List<DiscoveredService>
        val start: Boolean
        synchronized(lock) {
            acquireMulticast()
            ensureWifiWatchLocked()
            subscribers += subscriber
            replay = known.values.toList()
            start = browseListener == null
        }
        replay.forEach(onUp)
        if (start) startBrowse()
        return {
            val stopNow = synchronized(lock) { subscribers -= subscriber; subscribers.isEmpty() && browseListener != null }
            if (stopNow) stopBrowse()
        }
    }

    private fun startBrowse() {
        if (!hasWifi()) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                synchronized(lock) { browseFailures = 0 }
            }
            override fun onServiceFound(serviceInfo: NsdServiceInfo) = onFound(serviceInfo)
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = onLost(serviceInfo.serviceName)
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                log("discovery failed: $errorCode")
                val delayMs: Long?
                val token: Int
                synchronized(lock) {
                    if (browseListener === this) browseListener = null
                    if (subscribers.isNotEmpty() && hasWifi()) {
                        browseFailures++
                        delayMs = retryDelayMs(browseFailures)
                        token = ++browseRetryToken
                    } else {
                        delayMs = null
                        token = browseRetryToken
                    }
                }
                if (delayMs != null) {
                    handler.postDelayed({ if (synchronized(lock) { browseRetryToken == token && browseListener == null && subscribers.isNotEmpty() }) startBrowse() }, delayMs)
                }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) { log("stop discovery failed: $errorCode") }
        }
        synchronized(lock) { if (browseListener != null) return; browseListener = listener }
        try { nsd.discoverServices(Pairing.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) } catch (e: Exception) {
            log("discoverServices failed", e)
            synchronized(lock) { if (browseListener === listener) browseListener = null }
        }
    }

    private fun stopBrowse() {
        val listener: NsdManager.DiscoveryListener?
        val callbacks: List<Any>
        synchronized(lock) {
            listener = browseListener
            browseListener = null
            known.clear()
            resolveQueue.clear()
            callbacks = infoCallbacks.values.toList()
            infoCallbacks.clear()
        }
        if (Build.VERSION.SDK_INT >= 34) callbacks.forEach { unregisterInfoCallback(it) }
        if (listener != null) try { nsd.stopServiceDiscovery(listener) } catch (e: Exception) { log("stopServiceDiscovery failed", e) }
    }

    private fun onFound(info: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= 34) { watch(info); return }
        synchronized(lock) { if (resolveQueue.none { it.serviceName == info.serviceName }) resolveQueue.add(info) }
        resolveNext()
    }

    private fun onLost(name: String) {
        val gone: DiscoveredService?
        val callback: Any?
        val targets: List<Subscriber>
        synchronized(lock) {
            resolveQueue.removeAll { it.serviceName == name }
            gone = known.remove(name)
            callback = infoCallbacks.remove(name)
            targets = subscribers.toList()
        }
        if (Build.VERSION.SDK_INT >= 34 && callback != null) unregisterInfoCallback(callback)
        if (gone != null) targets.forEach { it.onDown(gone.id) }
    }

    /** Publishes a resolved service to the subscribers (every update; the manager replaces what it knew). */
    private fun resolved(name: String, service: DiscoveredService) {
        val targets: List<Subscriber>
        synchronized(lock) {
            if (browseListener == null) return
            known[name] = service
            targets = subscribers.toList()
        }
        targets.forEach { it.onUp(service) }
    }

    // Before Android 14: one resolveService at a time.

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        val next: NsdServiceInfo
        synchronized(lock) {
            if (resolving) return
            next = resolveQueue.poll() ?: return
            resolving = true
        }
        val done = {
            synchronized(lock) { resolving = false }
            resolveNext()
        }
        try {
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    log("resolve failed: $errorCode")
                    done()
                }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.hostAddress
                    NsdRecords.parse(serviceInfo.attributes, listOfNotNull(host), serviceInfo.port)?.let { resolved(next.serviceName, it) }
                    done()
                }
            })
        } catch (e: Exception) {
            log("resolveService failed", e)
            done()
        }
    }

    // From Android 14: a callback per service keeps its addresses and TXT records current.

    @RequiresApi(34)
    private fun watch(info: NsdServiceInfo) {
        val name = info.serviceName
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) { log("service info callback failed: $errorCode") }
            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                val hosts = serviceInfo.hostAddresses.mapNotNull { it.hostAddress }
                NsdRecords.parse(serviceInfo.attributes, hosts, serviceInfo.port)?.let { resolved(name, it) }
            }
            override fun onServiceLost() = onLost(name)
            override fun onServiceInfoCallbackUnregistered() {}
        }
        val previous = synchronized(lock) { infoCallbacks.put(name, callback) }
        if (previous != null) unregisterInfoCallback(previous)
        try { nsd.registerServiceInfoCallback(info, executor, callback) } catch (e: Exception) {
            log("registerServiceInfoCallback failed", e)
            synchronized(lock) { infoCallbacks.remove(name, callback) }
        }
    }

    @RequiresApi(34)
    private fun unregisterInfoCallback(callback: Any) {
        try { nsd.unregisterServiceInfoCallback(callback as NsdManager.ServiceInfoCallback) } catch (_: Exception) {}
    }

    // ---- lifecycle ----

    override fun stop() {
        val listener: NsdManager.RegistrationListener?
        synchronized(lock) {
            desired = null
            publishRetryToken++
            browseRetryToken++
            publishFailures = 0
            browseFailures = 0
            stopWifiWatchLocked()
            listener = if (publishBusy) null else registered?.second
            if (listener != null) publishBusy = true
            subscribers.clear()
        }
        handler.removeCallbacksAndMessages(null)
        // A registration still being made unregisters itself once it is done (pumpPublish sees desired == null).
        if (listener != null) try { nsd.unregisterService(listener) } catch (e: Exception) { log("unregister failed", e); registrationDone(null) }
        stopBrowse()
        synchronized(lock) {
            multicast?.let { runCatching { if (it.isHeld) it.release() } }
            multicast = null
        }
    }

    private fun acquireMulticast() {
        if (multicast != null) return
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        multicast = runCatching {
            wifi.createMulticastLock("monobrowser-handoff").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
    }

    private fun log(text: String, error: Throwable? = null) {
        Log.w(TAG, text, error)
    }

    private companion object {
        const val TAG = "MonoHandoffNsd"
        const val RETRY_MS = 3_000L
        const val MAX_RETRY_MS = 60_000L
    }
}
