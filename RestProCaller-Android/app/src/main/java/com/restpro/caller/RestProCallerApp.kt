package com.restpro.caller

import android.app.Application
import com.restpro.caller.data.local.RestProDatabase
import com.restpro.caller.network.MdnsDiscoveryManager
import com.restpro.caller.network.RestProApiClient
import com.restpro.caller.security.KeystoreManager
import com.restpro.caller.sync.CallSyncWorker
import com.restpro.caller.sync.NetworkMonitor

class RestProCallerApp : Application() {

    lateinit var database: RestProDatabase
        private set

    lateinit var keystoreManager: KeystoreManager
        private set

    lateinit var apiClient: RestProApiClient
        private set

    lateinit var mdnsDiscovery: MdnsDiscoveryManager
        private set

    private lateinit var networkMonitor: NetworkMonitor

    override fun onCreate() {
        super.onCreate()
        database = RestProDatabase.getInstance(this)
        keystoreManager = KeystoreManager(this)
        apiClient = RestProApiClient()
        mdnsDiscovery = MdnsDiscoveryManager(this)
        networkMonitor = NetworkMonitor(this)

        networkMonitor.start()
        CallSyncWorker.ensurePeriodicScheduled(this)
        CallSyncWorker.enqueueImmediate(this)
    }
}
