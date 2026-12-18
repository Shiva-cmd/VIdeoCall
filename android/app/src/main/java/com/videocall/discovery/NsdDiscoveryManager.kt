package com.videocall.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import java.net.Inet4Address
import java.util.LinkedList
import java.util.concurrent.atomic.AtomicBoolean

data class DiscoveredHost(
    val serviceName: String,
    val hostIp: String,
    val port: Int,
    val roomId: String,
    val deviceName: String,
)

/**
 * Manages Android Network Service Discovery (NSD / mDNS) for zero-config LAN host discovery.
 */
class NsdDiscoveryManager(
    context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onServiceRegistered(serviceName: String)
        fun onRegistrationFailed(errorCode: Int)
        fun onHostDiscovered(host: DiscoveredHost)
        fun onHostLost(serviceName: String)
        fun onDiscoveryError(error: String)
    }

    companion object {
        const val SERVICE_TYPE = "_videocall._tcp."
        private const val SERVICE_PREFIX = "VideoCall-"
    }

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registeredServiceName: String? = null

    private val isDiscovering = AtomicBoolean(false)
    private val resolveQueue = LinkedList<NsdServiceInfo>()
    private val isResolving = AtomicBoolean(false)

    fun registerHostService(port: Int, roomId: String) {
        unregisterHostService()
        acquireMulticastLock()

        val desiredName = "$SERVICE_PREFIX$roomId"
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = desiredName
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("roomId", roomId)
            setAttribute("device", Build.MODEL ?: "Android Host")
        }

        val regListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                registeredServiceName = info.serviceName
                listener.onServiceRegistered(info.serviceName)
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                registeredServiceName = null
                listener.onRegistrationFailed(errorCode)
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) {
                registeredServiceName = null
            }

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                registeredServiceName = null
            }
        }
        registrationListener = regListener

        try {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)
        } catch (e: Exception) {
            registrationListener = null
            listener.onDiscoveryError("NSD registration failed: ${e.message}")
        }
    }

    fun unregisterHostService() {
        registrationListener?.let { reg ->
            try {
                nsdManager.unregisterService(reg)
            } catch (_: Exception) {
            }
        }
        registrationListener = null
        registeredServiceName = null
        releaseMulticastLockIfIdle()
    }

    fun startDiscovery() {
        if (isDiscovering.get()) return
        acquireMulticastLock()

        val discListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                isDiscovering.set(true)
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("_videocall")) return
                if (registeredServiceName != null && serviceInfo.serviceName == registeredServiceName) {
                    return
                }
                enqueueResolve(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                listener.onHostLost(serviceInfo.serviceName)
            }

            override fun onDiscoveryStopped(serviceType: String) {
                isDiscovering.set(false)
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                isDiscovering.set(false)
                listener.onDiscoveryError("NSD start discovery failed (code $errorCode)")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                isDiscovering.set(false)
            }
        }
        discoveryListener = discListener

        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
        } catch (e: Exception) {
            discoveryListener = null
            isDiscovering.set(false)
            listener.onDiscoveryError("Unable to start NSD discovery: ${e.message}")
        }
    }

    fun stopDiscovery() {
        synchronized(resolveQueue) {
            resolveQueue.clear()
        }
        discoveryListener?.let { disc ->
            try {
                nsdManager.stopServiceDiscovery(disc)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null
        isDiscovering.set(false)
        releaseMulticastLockIfIdle()
    }

    fun release() {
        stopDiscovery()
        unregisterHostService()
        forceReleaseMulticastLock()
    }

    private fun enqueueResolve(serviceInfo: NsdServiceInfo) {
        synchronized(resolveQueue) {
            if (resolveQueue.none { it.serviceName == serviceInfo.serviceName }) {
                resolveQueue.add(serviceInfo)
            }
        }
        processNextResolve()
    }

    @Suppress("DEPRECATION")
    private fun processNextResolve() {
        if (!isResolving.compareAndSet(false, true)) return
        val next = synchronized(resolveQueue) {
            if (resolveQueue.isEmpty()) null else resolveQueue.removeFirst()
        }
        if (next == null) {
            isResolving.set(false)
            return
        }

        try {
            nsdManager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    isResolving.set(false)
                    processNextResolve()
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val hostIp = extractIpv4(info)
                    if (hostIp != null && info.port > 0) {
                        val attrs = info.attributes
                        val roomId = attrs["roomId"]?.toString(Charsets.UTF_8)
                            ?: info.serviceName.removePrefix(SERVICE_PREFIX)
                        val deviceName = attrs["device"]?.toString(Charsets.UTF_8) ?: "Android Host"
                        listener.onHostDiscovered(
                            DiscoveredHost(
                                serviceName = info.serviceName,
                                hostIp = hostIp,
                                port = info.port,
                                roomId = roomId,
                                deviceName = deviceName,
                            ),
                        )
                    }
                    isResolving.set(false)
                    processNextResolve()
                }
            })
        } catch (_: Exception) {
            isResolving.set(false)
            processNextResolve()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractIpv4(info: NsdServiceInfo): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val v4 = info.hostAddresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            if (v4?.hostAddress != null) return v4.hostAddress
        }
        val host = info.host
        return if (host is Inet4Address && !host.isLoopbackAddress) host.hostAddress else host?.hostAddress
    }

    private fun acquireMulticastLock() {
        try {
            if (multicastLock == null) {
                multicastLock = wifiManager?.createMulticastLock("VideoCallNsdLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseMulticastLockIfIdle() {
        if (registrationListener == null && !isDiscovering.get()) {
            forceReleaseMulticastLock()
        }
    }

    private fun forceReleaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        } catch (_: Exception) {
        }
    }
}
