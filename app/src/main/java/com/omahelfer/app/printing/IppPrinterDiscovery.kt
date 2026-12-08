package com.omahelfer.app.printing

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.omahelfer.app.core.AppLogger
import kotlinx.coroutines.delay
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class DiscoveredPrinter(
    val displayName: String,
    val uri: String,
    val isSecure: Boolean,
    val isIpv4: Boolean = true
)

/**
 * Sucht per mDNS (Android NsdManager) nach IPP- und IPPS-WLAN-Druckern im lokalen Netzwerk.
 */
object IppPrinterDiscovery {

    suspend fun discoverPrinters(context: Context, scanDurationMs: Long = 5000L): List<DiscoveredPrinter> {
        val appCtx = context.applicationContext
        val nsdManager = appCtx.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: return emptyList()

        val wifiManager = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = runCatching {
            wifiManager?.createMulticastLock("OmaHelfer_IPP_Scan")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val found = ConcurrentHashMap<String, DiscoveredPrinter>()
        val resolveExecutor = Executors.newSingleThreadExecutor()
        val activeDiscoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
        val activeInfoCallbacks = mutableListOf<Any>()

        /**
         * Gibt true zurück, wenn bereits eine vollwertige IPv4-Adresse aufgelöst wurde.
         */
        fun recordResolved(info: NsdServiceInfo, isTls: Boolean): Boolean {
            val hostAddr: InetAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val addrs = info.hostAddresses
                addrs.firstOrNull { it is Inet4Address && !it.isLinkLocalAddress }
                    ?: addrs.firstOrNull { it is Inet4Address }
                    ?: addrs.firstOrNull { !it.isLinkLocalAddress }
                    ?: addrs.firstOrNull()
                    ?: return false
            } else {
                @Suppress("DEPRECATION")
                info.host ?: return false
            }

            val rawHost = hostAddr.hostAddress?.substringBefore('%') ?: return false
            val isIpv4 = hostAddr is Inet4Address
            val port = if (info.port > 0) info.port else 631
            val txt = info.attributes

            val rpRaw = txt["rp"]?.let { String(it, StandardCharsets.UTF_8) }?.trim().orEmpty()
            val cleanPath = when {
                rpRaw.isBlank() -> "/ipp/print"
                rpRaw.startsWith("/") -> rpRaw
                else -> "/$rpRaw"
            }

            val model = txt["ty"]?.let { String(it, StandardCharsets.UTF_8) }?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: info.serviceName

            val scheme = if (isTls) "https" else "http"
            val hostFormatted = if (rawHost.contains(':') && !rawHost.startsWith("[")) "[$rawHost]" else rawHost
            val uri = "$scheme://$hostFormatted:$port$cleanPath"

            // Pro Dienstname+Pfad deduplizieren: IPv4 vor IPv6, HTTP vor HTTPS bevorzugen
            val dedupKey = "${info.serviceName.lowercase()}:$cleanPath"
            val candidate = DiscoveredPrinter(
                displayName = model,
                uri = uri,
                isSecure = isTls,
                isIpv4 = isIpv4
            )
            found.compute(dedupKey) { _, existing ->
                when {
                    existing == null -> candidate
                    !existing.isIpv4 && candidate.isIpv4 -> candidate
                    existing.isIpv4 == candidate.isIpv4 && existing.isSecure && !candidate.isSecure -> candidate
                    else -> existing
                }
            }
            AppLogger.info("Drucker/Suche", "Gefunden: $model -> $uri")
            return isIpv4 && !hostAddr.isLinkLocalAddress
        }

        fun resolveFoundService(serviceInfo: NsdServiceInfo, isTls: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val cb = object : NsdManager.ServiceInfoCallback {
                    override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                    override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                        val gotCleanIpv4 = recordResolved(updatedInfo, isTls)
                        if (gotCleanIpv4) {
                            runCatching { nsdManager.unregisterServiceInfoCallback(this) }
                        }
                    }
                    override fun onServiceLost() {}
                    override fun onServiceInfoCallbackUnregistered() {}
                }
                synchronized(activeInfoCallbacks) { activeInfoCallbacks.add(cb) }
                runCatching {
                    nsdManager.registerServiceInfoCallback(serviceInfo, resolveExecutor, cb)
                }
            } else {
                resolveExecutor.execute {
                    val latch = java.util.concurrent.CountDownLatch(1)
                    try {
                        @Suppress("DEPRECATION")
                        nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(si: NsdServiceInfo?, errorCode: Int) {
                                latch.countDown()
                            }
                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                recordResolved(resolved, isTls)
                                latch.countDown()
                            }
                        })
                        latch.await(2500L, java.util.concurrent.TimeUnit.MILLISECONDS)
                    } catch (_: Exception) {
                        latch.countDown()
                    }
                }
            }
        }

        fun startDiscoveryFor(serviceType: String, isTls: Boolean) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String?) {}
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    resolveFoundService(serviceInfo, isTls)
                }
                override fun onServiceLost(serviceInfo: NsdServiceInfo?) {}
                override fun onDiscoveryStopped(serviceType: String?) {}
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                    AppLogger.warn("Drucker/Suche", "Start fehlgeschlagen für $serviceType (Code $errorCode)")
                }
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            }
            activeDiscoveryListeners.add(listener)
            runCatching {
                nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            }
        }

        return try {
            AppLogger.info("Drucker/Suche", "Starte WLAN-Druckersuche (mDNS)...")
            startDiscoveryFor("_ipp._tcp.", isTls = false)
            startDiscoveryFor("_ipps._tcp.", isTls = true)

            delay(scanDurationMs)
            found.values
                .distinctBy { it.uri }
                .sortedBy { it.displayName.lowercase() }
        } finally {
            activeDiscoveryListeners.forEach { listener ->
                runCatching { nsdManager.stopServiceDiscovery(listener) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                synchronized(activeInfoCallbacks) {
                    activeInfoCallbacks.forEach { cb ->
                        runCatching {
                            nsdManager.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback)
                        }
                    }
                }
            }
            resolveExecutor.shutdownNow()
            runCatching {
                if (multicastLock?.isHeld == true) multicastLock.release()
            }
        }
    }
}
