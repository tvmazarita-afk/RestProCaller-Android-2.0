package com.restpro.caller.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DiscoveredRestProServer(
    val serviceName: String,
    val host: String,
    val port: Int
) {
    val baseUrl: String get() = "https://$host:$port"
}

/**
 * اكتشاف تلقائي لكمبيوتر RestPro داخل الشبكة المحلية عبر mDNS (NsdManager).
 * يعمل مع Wi-Fi و LAN و نقاط الوصول المختلفة طالما تدعم الشبكة حركة mDNS.
 * في الشبكات المقسمة أو عدة راوترات بدون تمرير multicast، يوفر التطبيق إدخال IP يدويًا.
 */
class MdnsDiscoveryManager(context: Context) {

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val _servers = MutableStateFlow<List<DiscoveredRestProServer>>(emptyList())
    val servers: StateFlow<List<DiscoveredRestProServer>> = _servers.asStateFlow()

    fun startDiscovery() {
        stopDiscovery()
        multicastLock = wifiManager.createMulticastLock("restpro_mdns_lock").apply {
            setReferenceCounted(true)
            acquire()
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onDiscoveryStarted(serviceType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType?.contains("_restpro-caller._tcp") == true) {
                    nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val hostAddress = info.host?.hostAddress ?: return
                            val entry = DiscoveredRestProServer(
                                serviceName = info.serviceName,
                                host = hostAddress,
                                port = info.port
                            )
                            _servers.value = (_servers.value.filterNot { it.host == hostAddress && it.port == info.port } + entry)
                        }
                    })
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                _servers.value = _servers.value.filterNot { it.serviceName == serviceInfo.serviceName }
            }
        }

        discoveryListener = listener
        runCatching {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stopDiscovery() {
        discoveryListener?.let {
            runCatching { nsdManager.stopServiceDiscovery(it) }
            discoveryListener = null
        }
        multicastLock?.let {
            if (it.isHeld) runCatching { it.release() }
            multicastLock = null
        }
    }

    companion object {
        const val SERVICE_TYPE = "_restpro-caller._tcp."
    }
}
