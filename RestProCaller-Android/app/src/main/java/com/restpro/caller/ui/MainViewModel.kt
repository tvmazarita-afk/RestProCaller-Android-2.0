package com.restpro.caller.ui

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.restpro.caller.BuildConfig
import com.restpro.caller.RestProCallerApp
import com.restpro.caller.data.local.DiagnosticEventEntity
import com.restpro.caller.network.ApiResult
import com.restpro.caller.network.DiscoveredRestProServer
import com.restpro.caller.network.PairingConfirmRequest
import com.restpro.caller.network.PairingInitiateRequest
import com.restpro.caller.security.DeviceRemoteConfig
import com.restpro.caller.security.PairingCredentials
import com.restpro.caller.sync.CallSyncWorker
import com.restpro.caller.sync.PermissionHealth
import com.restpro.caller.sync.PermissionStatusHelper
import com.restpro.caller.sync.SyncEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ConnectionStatus {
    UNPAIRED, CONNECTED, DISCONNECTED, CHECKING
}

enum class SetupStep {
    PERMISSIONS, PAIRING
}

data class ActivePairingSession(
    val baseUrl: String,
    val serverId: String,
    val serverName: String,
    val certFingerprintSha256: String,
    val pairingSessionId: String,
    val verificationCode: String,
    val phoneConfirmed: Boolean = false
)

data class MainUiState(
    val pairing: PairingCredentials? = null,
    val remoteConfig: DeviceRemoteConfig = DeviceRemoteConfig(),
    val permissionHealth: PermissionHealth = PermissionHealth(false, false, false),
    val connectionStatus: ConnectionStatus = ConnectionStatus.UNPAIRED,
    val lastSuccessfulSyncMs: Long = 0L,
    val lastSyncError: String? = null,
    val setupStep: SetupStep = SetupStep.PERMISSIONS,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val isBusy: Boolean = false,
    val showDiagnostics: Boolean = false,
    val manualHostInput: String = "",
    val pairingCodeInput: String = "",
    val deviceLabelInput: String = "",
    val activeSession: ActivePairingSession? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as RestProCallerApp
    private val keystore = app.keystoreManager
    private val api = app.apiClient
    private val dao = app.database.callDao()

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val pendingCallsCount: StateFlow<Int> = dao.observePendingCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val pendingTransfersCount: StateFlow<Int> = dao.observePendingTransfersCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val deliveredCallsCount: StateFlow<Int> = dao.observeDeliveredCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val deliveredTransfersCount: StateFlow<Int> = dao.observeDeliveredTransfersCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val recentCalls: StateFlow<List<com.restpro.caller.data.local.DeliverySummaryEntity>> = dao.observeRecentSummaries()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentTransfers: StateFlow<List<com.restpro.caller.data.local.TransferSummaryEntity>> = dao.observeRecentTransferSummaries()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentDiagnostics: StateFlow<List<DiagnosticEventEntity>> = dao.observeRecentDiagnostics()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val discoveredServers: StateFlow<List<DiscoveredRestProServer>> = app.mdnsDiscovery.servers

    init {
        refreshAllState(triggerSync = true)
        if (keystore.loadPairing() == null && keystore.getUseMdns()) {
            app.mdnsDiscovery.startDiscovery()
        }
    }

    override fun onCleared() {
        app.mdnsDiscovery.stopDiscovery()
        super.onCleared()
    }

    fun refreshAllState(triggerSync: Boolean = false) {
        val currentPairing = keystore.loadPairing()
        val permHealth = PermissionStatusHelper.check(app)
        val config = keystore.loadDeviceConfig()
        val lastOk = keystore.getLastSuccessfulSyncMs()
        val lastErr = keystore.getLastSyncError()

        _uiState.value = _uiState.value.copy(
            pairing = currentPairing,
            remoteConfig = config,
            permissionHealth = permHealth,
            lastSuccessfulSyncMs = lastOk,
            lastSyncError = lastErr,
            manualHostInput = _uiState.value.manualHostInput.ifBlank { keystore.getManualServerHost() },
            deviceLabelInput = _uiState.value.deviceLabelInput.ifBlank { keystore.getDeviceLabel() },
            connectionStatus = if (currentPairing == null) ConnectionStatus.UNPAIRED else _uiState.value.connectionStatus
        )

        if (currentPairing != null && triggerSync) {
            runForegroundSyncNow()
        }
    }

    fun toggleDiagnostics() {
        _uiState.value = _uiState.value.copy(showDiagnostics = !_uiState.value.showDiagnostics)
    }

    fun moveToPairingStep() {
        _uiState.value = _uiState.value.copy(
            setupStep = SetupStep.PAIRING,
            errorMessage = null,
            statusMessage = null
        )
        if (keystore.getUseMdns()) {
            app.mdnsDiscovery.startDiscovery()
        }
    }

    fun backToPermissionsStep() {
        _uiState.value = _uiState.value.copy(
            setupStep = SetupStep.PERMISSIONS,
            errorMessage = null
        )
    }

    fun updateManualHost(value: String) {
        _uiState.value = _uiState.value.copy(manualHostInput = value)
    }

    fun updatePairingCode(value: String) {
        _uiState.value = _uiState.value.copy(pairingCodeInput = value.filter { it.isDigit() }.take(8))
    }

    fun updateDeviceLabel(value: String) {
        _uiState.value = _uiState.value.copy(deviceLabelInput = value)
    }

    fun selectDiscoveredServer(server: DiscoveredRestProServer) {
        val hostPort = "${server.host}:${server.port}"
        keystore.setManualServerHost(hostPort)
        _uiState.value = _uiState.value.copy(
            manualHostInput = hostPort,
            statusMessage = "تم اختيار الكمبيوتر: ${server.serviceName}"
        )
    }

    private fun resolveTargetBaseUrl(): String? {
        val host = _uiState.value.manualHostInput.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .trimEnd('/')
        if (host.isBlank()) return null
        return "https://$host"
    }

    fun runForegroundSyncNow() {
        val currentPairing = keystore.loadPairing() ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(connectionStatus = ConnectionStatus.CHECKING, errorMessage = null)
            val outcome = SyncEngine.runFullSync(app)
            val updatedPairing = keystore.loadPairing()
            _uiState.value = _uiState.value.copy(
                pairing = updatedPairing,
                remoteConfig = keystore.loadDeviceConfig(),
                permissionHealth = PermissionStatusHelper.check(app),
                lastSuccessfulSyncMs = keystore.getLastSuccessfulSyncMs(),
                lastSyncError = outcome.lastError ?: keystore.getLastSyncError(),
                connectionStatus = when {
                    outcome.revoked || updatedPairing == null -> ConnectionStatus.UNPAIRED
                    outcome.connected -> ConnectionStatus.CONNECTED
                    else -> ConnectionStatus.DISCONNECTED
                },
                statusMessage = when {
                    outcome.revoked -> "تم إلغاء الربط بأمر من كمبيوتر RestPro"
                    outcome.connected && (outcome.callsDelivered > 0 || outcome.transfersDelivered > 0) ->
                        "تم إرسال ${outcome.callsDelivered} مكالمة و${outcome.transfersDelivered} تحويل"
                    outcome.connected -> "متصل ومحدّث مع ${currentPairing.serverName}"
                    else -> null
                },
                errorMessage = if (!outcome.connected && !outcome.revoked) outcome.lastError else null
            )
            if (outcome.needsRetry) {
                CallSyncWorker.enqueueImmediate(app)
            }
        }
    }

    fun initiatePairing() {
        // منع إنشاء اقتران بديل طالما يوجد اقتران قائم
        if (keystore.loadPairing() != null) {
            _uiState.value = _uiState.value.copy(errorMessage = "الهاتف مقترن بالفعل بنظام RestPro.")
            return
        }

        val baseUrl = resolveTargetBaseUrl() ?: run {
            _uiState.value = _uiState.value.copy(errorMessage = "أدخل عنوان IP ومنفذ كمبيوتر RestPro أو اختره من البحث التلقائي.")
            return
        }
        val code = _uiState.value.pairingCodeInput.trim()
        if (code.length != 8) {
            _uiState.value = _uiState.value.copy(errorMessage = "يجب إدخال كود اقتران مكوّن من 8 أرقام.")
            return
        }

        keystore.setManualServerHost(_uiState.value.manualHostInput)
        if (_uiState.value.deviceLabelInput.isNotBlank()) {
            keystore.setDeviceLabel(_uiState.value.deviceLabelInput)
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBusy = true, errorMessage = null, statusMessage = null)
            val healthRes = api.checkHealthForPairing(baseUrl) {}
            val (health, observedFp) = when (healthRes) {
                is ApiResult.Success -> healthRes.data
                is ApiResult.HttpError -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, errorMessage = healthRes.message)
                    return@launch
                }
                is ApiResult.NetworkError -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, errorMessage = healthRes.message)
                    return@launch
                }
            }
            if (!health.status.equals("OK", ignoreCase = true) ||
                health.serverId.isBlank() || health.protocolVersion != "2.0"
            ) {
                _uiState.value = _uiState.value.copy(
                    isBusy = false,
                    errorMessage = "إصدار بروتوكول RestPro غير متوافق؛ المطلوب API v2.0 مع حالة خادم وserverId صحيحين."
                )
                return@launch
            }

            val req = PairingInitiateRequest(
                pairingCode = code,
                deviceId = keystore.getOrCreateDeviceId(),
                deviceName = keystore.getDeviceLabel(),
                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                appVersion = BuildConfig.VERSION_NAME
            )

            when (val initRes = api.initiatePairing(baseUrl, observedFp, req)) {
                is ApiResult.Success -> {
                    val data = initRes.data
                    if (data.serverId != health.serverId || data.serverId.isBlank()) {
                        _uiState.value = _uiState.value.copy(
                            isBusy = false,
                            errorMessage = "هوية الخادم في استجابة الاقتران لا تطابق خادم RestPro الذي تم فحصه."
                        )
                        return@launch
                    }
                    _uiState.value = _uiState.value.copy(
                        isBusy = false,
                        activeSession = ActivePairingSession(
                            baseUrl = baseUrl,
                            serverId = data.serverId,
                            serverName = data.serverName.ifBlank { health.serverName },
                            certFingerprintSha256 = observedFp,
                            pairingSessionId = data.pairingSessionId,
                            verificationCode = data.verificationCode
                        )
                    )
                }
                is ApiResult.HttpError -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, errorMessage = initRes.message)
                }
                is ApiResult.NetworkError -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, errorMessage = initRes.message)
                }
            }
        }
    }

    fun confirmVerificationCode(approved: Boolean) {
        val session = _uiState.value.activeSession ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBusy = true, errorMessage = null)
            val res = api.confirmPairing(
                baseUrl = session.baseUrl,
                pinnedCertSha256 = session.certFingerprintSha256,
                request = PairingConfirmRequest(
                    pairingSessionId = session.pairingSessionId,
                    deviceId = keystore.getOrCreateDeviceId(),
                    verificationCode = session.verificationCode,
                    approved = approved
                )
            )
            when (res) {
                is ApiResult.Success -> {
                    if (!approved) {
                        _uiState.value = _uiState.value.copy(
                            isBusy = false,
                            activeSession = null,
                            statusMessage = "تم إلغاء طلب الاقتران"
                        )
                        return@launch
                    }
                    val status = res.data
                    if (status.status == "APPROVED" && !status.deviceToken.isNullOrBlank()) {
                        completePairing(
                            session = session,
                            deviceId = status.deviceId ?: keystore.getOrCreateDeviceId(),
                            deviceToken = status.deviceToken,
                            initialConfig = status.config
                        )
                    } else {
                        _uiState.value = _uiState.value.copy(
                            isBusy = false,
                            activeSession = session.copy(phoneConfirmed = true),
                            statusMessage = "تم التأكيد على الهاتف. بانتظار موافقة كمبيوتر RestPro..."
                        )
                        pollUntilPcApproves(session)
                    }
                }
                is ApiResult.HttpError -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, errorMessage = res.message)
                }
                is ApiResult.NetworkError -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, errorMessage = res.message)
                }
            }
        }
    }

    private fun pollUntilPcApproves(session: ActivePairingSession) {
        viewModelScope.launch {
            repeat(60) {
                delay(2000)
                if (_uiState.value.activeSession?.pairingSessionId != session.pairingSessionId) return@launch
                when (val poll = api.pollPairingStatus(session.baseUrl, session.certFingerprintSha256, session.pairingSessionId)) {
                    is ApiResult.Success -> {
                        val s = poll.data
                        if (s.status == "APPROVED" && !s.deviceToken.isNullOrBlank()) {
                            if (s.serverId != session.serverId || s.deviceId != keystore.getOrCreateDeviceId()) {
                                _uiState.value = _uiState.value.copy(
                                    isBusy = false,
                                    activeSession = null,
                                    errorMessage = "بيانات جلسة الاقتران لا تطابق هوية الهاتف أو الكمبيوتر. أعد المحاولة."
                                )
                                return@launch
                            }
                            completePairing(
                                session = session,
                                deviceId = s.deviceId ?: keystore.getOrCreateDeviceId(),
                                deviceToken = s.deviceToken,
                                initialConfig = s.config
                            )
                            return@launch
                        } else if (s.status == "REJECTED" || s.status == "EXPIRED") {
                            _uiState.value = _uiState.value.copy(
                                activeSession = null,
                                errorMessage = if (s.status == "EXPIRED") "انتهت صلاحية جلسة الاقتران" else "تم رفض الاقتران من الكمبيوتر"
                            )
                            return@launch
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun completePairing(
        session: ActivePairingSession,
        deviceId: String,
        deviceToken: String,
        initialConfig: com.restpro.caller.network.RemoteDeviceConfigDto?
    ) {
        val creds = PairingCredentials(
            deviceId = deviceId,
            deviceName = keystore.getDeviceLabel(),
            deviceToken = deviceToken,
            serverId = session.serverId,
            serverName = session.serverName,
            serverBaseUrl = session.baseUrl,
            serverCertSha256Pin = session.certFingerprintSha256,
            pairedAtEpochMs = System.currentTimeMillis()
        )
        keystore.savePairing(creds)
        if (initialConfig != null) {
            keystore.saveDeviceConfig(
                DeviceRemoteConfig(
                    callsEnabled = initialConfig.callsEnabled,
                    transfersEnabled = initialConfig.transfersEnabled,
                    extraTransferPackages = initialConfig.extraTransferPackages,
                    configVersion = initialConfig.configVersion,
                    updatedAtEpochMs = System.currentTimeMillis()
                )
            )
        }
        keystore.setLastSuccessfulSyncMs(System.currentTimeMillis())
        keystore.setLastSyncError(null)
        app.mdnsDiscovery.stopDiscovery()

        _uiState.value = _uiState.value.copy(
            isBusy = false,
            pairing = creds,
            remoteConfig = keystore.loadDeviceConfig(),
            permissionHealth = PermissionStatusHelper.check(app),
            activeSession = null,
            pairingCodeInput = "",
            connectionStatus = ConnectionStatus.CONNECTED,
            lastSuccessfulSyncMs = keystore.getLastSuccessfulSyncMs(),
            lastSyncError = null,
            statusMessage = null,
            errorMessage = null
        )
        CallSyncWorker.enqueueImmediate(app)
    }
}
