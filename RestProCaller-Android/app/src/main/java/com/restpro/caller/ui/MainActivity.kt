package com.restpro.caller.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.restpro.caller.R
import com.restpro.caller.network.DiscoveredRestProServer
import com.restpro.caller.ui.theme.BrandConfig
import com.restpro.caller.ui.theme.RestProCallerTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        setContent {
            RestProCallerTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    val state by viewModel.uiState.collectAsState()
                    val pendingCalls by viewModel.pendingCallsCount.collectAsState()
                    val pendingTransfers by viewModel.pendingTransfersCount.collectAsState()
                    val deliveredCalls by viewModel.deliveredCallsCount.collectAsState()
                    val deliveredTransfers by viewModel.deliveredTransfersCount.collectAsState()
                    val recentCalls by viewModel.recentCalls.collectAsState()
                    val recentTransfers by viewModel.recentTransfers.collectAsState()
                    val discovered by viewModel.discoveredServers.collectAsState()

                    val lifecycleOwner = LocalLifecycleOwner.current
                    DisposableEffect(lifecycleOwner) {
                        val observer = LifecycleEventObserver { _, event ->
                            if (event == Lifecycle.Event.ON_RESUME) {
                                viewModel.refreshAllState(triggerSync = false)
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                    }

                    val roleLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.StartActivityForResult()
                    ) {
                        viewModel.refreshAllState(triggerSync = false)
                    }

                    val notifPermLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestPermission()
                    ) {
                        viewModel.refreshAllState(triggerSync = false)
                    }

                    val requestScreeningRole: () -> Unit = {
                        val rm = getSystemService(RoleManager::class.java)
                        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                            roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
                        } else {
                            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                        }
                    }

                    val openNotificationListenerSettings: () -> Unit = {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }

                    val openBatterySettings: () -> Unit = {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:$packageName")
                        }
                        runCatching { startActivity(intent) }
                            .onFailure { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }

                    val requestPostNotifications: () -> Unit = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }

                    Scaffold(containerColor = BrandConfig.Background) { padding ->
                        if (state.pairing == null) {
                            // مرحلة الإعداد الأول والاقتران (تختفي تمامًا بعد نجاح الاقتران)
                            FirstRunSetupScreen(
                                modifier = Modifier.padding(padding),
                                state = state,
                                discovered = discovered,
                                onRequestScreeningRole = requestScreeningRole,
                                onOpenNotificationAccess = openNotificationListenerSettings,
                                onOpenBatterySettings = openBatterySettings,
                                onRequestPostNotifications = requestPostNotifications,
                                onNextToPairing = viewModel::moveToPairingStep,
                                onBackToPermissions = viewModel::backToPermissionsStep,
                                onSelectServer = viewModel::selectDiscoveredServer,
                                onHostChange = viewModel::updateManualHost,
                                onLabelChange = viewModel::updateDeviceLabel,
                                onCodeChange = viewModel::updatePairingCode,
                                onInitiate = viewModel::initiatePairing,
                                onConfirm = viewModel::confirmVerificationCode
                            )
                        } else {
                            // الواجهة المقفلة البسيطة بعد الاقتران (لا أزرار لإلغاء الربط أو تغيير الوظائف أو اقتران بديل)
                            ConnectedLockedScreen(
                                modifier = Modifier.padding(padding),
                                state = state,
                                pendingCalls = pendingCalls,
                                pendingTransfers = pendingTransfers,
                                deliveredCalls = deliveredCalls,
                                deliveredTransfers = deliveredTransfers,
                                recentCalls = recentCalls,
                                recentTransfers = recentTransfers,
                                onRequestScreeningRole = requestScreeningRole,
                                onOpenNotificationAccess = openNotificationListenerSettings
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrandLogoBadge() {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(BrandConfig.Primary),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_restpro_logo),
            contentDescription = BrandConfig.APP_TITLE,
            modifier = Modifier.size(44.dp)
        )
    }
}

@Composable
private fun FirstRunSetupScreen(
    modifier: Modifier,
    state: MainUiState,
    discovered: List<DiscoveredRestProServer>,
    onRequestScreeningRole: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onRequestPostNotifications: () -> Unit,
    onNextToPairing: () -> Unit,
    onBackToPermissions: () -> Unit,
    onSelectServer: (DiscoveredRestProServer) -> Unit,
    onHostChange: (String) -> Unit,
    onLabelChange: (String) -> Unit,
    onCodeChange: (String) -> Unit,
    onInitiate: () -> Unit,
    onConfirm: (Boolean) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BrandLogoBadge()
            Column {
                Text(BrandConfig.APP_TITLE, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (state.setupStep == SetupStep.PERMISSIONS) "الخطوة 1 من 2: تجهيز الصلاحيات" else "الخطوة 2 من 2: الربط بكمبيوتر RestPro",
                    style = MaterialTheme.typography.bodySmall,
                    color = BrandConfig.OnSurfaceMuted
                )
            }
        }

        state.errorMessage?.let { Text(it, color = BrandConfig.Error, style = MaterialTheme.typography.bodySmall) }
        state.statusMessage?.let { Text(it, color = BrandConfig.Primary, style = MaterialTheme.typography.bodySmall) }

        if (state.setupStep == SetupStep.PERMISSIONS) {
            PermissionStepCard(
                title = "1. التقاط أرقام المكالمات الواردة",
                description = "يمنح التطبيق دور «تصفية المكالمات» فقط لقراءة الرقم الوارد دون أن يصبح تطبيق الهاتف الافتراضي ودون رد أو رفض المكالمات.",
                granted = state.permissionHealth.hasCallScreeningRole,
                actionLabel = "تفعيل دور تصفية المكالمات",
                onAction = onRequestScreeningRole
            )

            PermissionStepCard(
                title = "2. الوصول لإشعارات التحويلات (اختياري حسب إعداد الكمبيوتر)",
                description = "مطلوب إذا فعّل كمبيوتر المطعم استقبال إشعارات Vodafone Cash أو InstaPay. لا تُقرأ أي إشعارات أخرى.",
                granted = state.permissionHealth.hasNotificationAccess,
                actionLabel = "فتح إعدادات الوصول للإشعارات",
                onAction = onOpenNotificationAccess
            )

            PermissionStepCard(
                title = "3. العمل في الخلفية دون إيقاف",
                description = "يمنع توفير البطارية من إيقاف إعادة إرسال المكالمات أو التحويلات المعلقة.",
                granted = state.permissionHealth.isBatteryUnrestricted,
                actionLabel = "استثناء التطبيق من توفير البطارية",
                onAction = onOpenBatterySettings
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                OutlinedButton(onClick = onRequestPostNotifications, modifier = Modifier.fillMaxWidth()) {
                    Text("السماح بالتنبيهات عند تعذر الإرسال (اختياري)")
                }
            }

            Button(onClick = onNextToPairing, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Text("متابعة إلى خطوة الربط بالكمبيوتر")
            }
        } else {
            val session = state.activeSession
            if (session == null) {
                if (discovered.isNotEmpty()) {
                    Text("أجهزة RestPro المكتشفة تلقائيًا:", fontWeight = FontWeight.SemiBold)
                    discovered.forEach { server ->
                        OutlinedButton(onClick = { onSelectServer(server) }, modifier = Modifier.fillMaxWidth()) {
                            Text("${server.serviceName} (${server.host}:${server.port})")
                        }
                    }
                }
                OutlinedTextField(
                    value = state.deviceLabelInput,
                    onValueChange = onLabelChange,
                    label = { Text("اسم هذا الهاتف داخل المطعم") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = state.manualHostInput,
                    onValueChange = onHostChange,
                    label = { Text("عنوان IP ومنفذ كمبيوتر RestPro") },
                    placeholder = { Text("192.168.1.50:8443") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = state.pairingCodeInput,
                    onValueChange = onCodeChange,
                    label = { Text("كود الاقتران (8 أرقام)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(onClick = onInitiate, enabled = !state.isBusy, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text("بدء طلب الاقتران")
                }
                TextButton(onClick = onBackToPermissions, modifier = Modifier.fillMaxWidth()) {
                    Text("العودة لمراجعة الصلاحيات")
                }
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color.White)
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("تحقق من تطابق الرمز مع الكمبيوتر", fontWeight = FontWeight.Bold)
                        Text(session.serverName, color = BrandConfig.OnSurfaceMuted)
                        Text(
                            session.verificationCode,
                            style = MaterialTheme.typography.headlineLarge,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = BrandConfig.Primary
                        )
                        Text(
                            "بصمة شهادة TLS كاملة (SHA-256):\n${session.certFingerprintSha256}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = BrandConfig.OnSurfaceMuted
                        )
                        if (!session.phoneConfirmed) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onConfirm(true) }, modifier = Modifier.weight(1f)) {
                                    Text("مطابق وموافق")
                                }
                                OutlinedButton(onClick = { onConfirm(false) }, modifier = Modifier.weight(1f)) {
                                    Text("رفض")
                                }
                            }
                        } else {
                            Text("تم التأكيد على الهاتف. بانتظار موافقة RestPro Desktop...", textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionStepCard(
    title: String,
    description: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(
                    if (granted) "مفعّلة" else "ناقصة",
                    color = if (granted) BrandConfig.Success else BrandConfig.Warning,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(description, style = MaterialTheme.typography.bodySmall, color = BrandConfig.OnSurfaceMuted)
            if (!granted) {
                OutlinedButton(onClick = onAction, modifier = Modifier.fillMaxWidth()) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
private fun ConnectedLockedScreen(
    modifier: Modifier,
    state: MainUiState,
    pendingCalls: Int,
    pendingTransfers: Int,
    deliveredCalls: Int,
    deliveredTransfers: Int,
    recentCalls: List<com.restpro.caller.data.local.DeliverySummaryEntity>,
    recentTransfers: List<com.restpro.caller.data.local.TransferSummaryEntity>,
    onRequestScreeningRole: () -> Unit,
    onOpenNotificationAccess: () -> Unit
) {
    val missingPerms = state.permissionHealth.missingForConfig(
        callsEnabled = state.remoteConfig.callsEnabled,
        transfersEnabled = state.remoteConfig.transfersEnabled
    )
    val formatter = SimpleDateFormat("dd/MM/yyyy  hh:mm a", Locale.getDefault())
    val lastSyncLabel = if (state.lastSuccessfulSyncMs > 0L) formatter.format(Date(state.lastSuccessfulSyncMs)) else "لم يتم الاتصال بعد"
    val operations = buildList {
        recentTransfers.forEach { add(DashboardOperation("تحويل ${it.sourceApp}", it.amount?.let { a -> String.format(Locale.getDefault(), "%.2f ج.م", a) } ?: "المبلغ غير متاح", it.occurredAtEpochMs, it.status, false)) }
        recentCalls.forEach { add(DashboardOperation("مكالمة واردة", it.maskedOrDisplayNumber, it.receivedAtEpochMs, it.status, true)) }
    }.sortedByDescending { it.timeMs }.take(8)

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BrandLogoBadge()
            Column(Modifier.weight(1f)) {
                Text("RestPro", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = BrandConfig.OnSurface)
                Text("لوحة متابعة الهاتف", style = MaterialTheme.typography.bodySmall, color = BrandConfig.OnSurfaceMuted)
            }
            Card(colors = CardDefaults.cardColors(containerColor = if (state.connectionStatus == ConnectionStatus.CONNECTED) Color(0xFFE8F7EF) else Color(0xFFFFF4E5))) {
                Text(if (state.connectionStatus == ConnectionStatus.CONNECTED) "متصل" else if (state.connectionStatus == ConnectionStatus.CHECKING) "يفحص..." else "غير متصل", modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = if (state.connectionStatus == ConnectionStatus.CONNECTED) BrandConfig.Success else BrandConfig.Warning, fontWeight = FontWeight.Bold)
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = BrandConfig.Primary)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("متصل بنظام RestPro", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                StatusLine("الكمبيوتر المرتبط", state.pairing?.serverName ?: "—", Color.White)
                StatusLine("آخر مزامنة ناجحة", lastSyncLabel, Color.White)
            }
        }

        Text("ملخص العمليات", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = BrandConfig.OnSurface)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DashboardMetric("تحويلات مستلمة", deliveredTransfers.toString(), "ناجحة", Color(0xFFEAF2FF), Modifier.weight(1f))
            DashboardMetric("مكالمات مرسلة", deliveredCalls.toString(), "تم تسليمها", Color(0xFFEAF7F0), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DashboardMetric("تحويلات معلقة", pendingTransfers.toString(), "بانتظار الإرسال", Color(0xFFFFF5E8), Modifier.weight(1f))
            DashboardMetric("مكالمات معلقة", pendingCalls.toString(), "بانتظار الإرسال", Color(0xFFF1EDFF), Modifier.weight(1f))
        }

        Text("آخر العمليات", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = BrandConfig.OnSurface)
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            if (operations.isEmpty()) {
                Text("لا توجد عمليات مسجلة حتى الآن", modifier = Modifier.padding(18.dp), color = BrandConfig.OnSurfaceMuted)
            } else {
                Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    operations.forEachIndexed { index, item ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(if (item.isCall) Color(0xFFEAF7F0) else Color(0xFFEAF2FF)), contentAlignment = Alignment.Center) {
                                Text(if (item.isCall) "☎" else "ج", color = BrandConfig.Primary, fontWeight = FontWeight.Bold)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(item.title, fontWeight = FontWeight.SemiBold, color = BrandConfig.OnSurface)
                                Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = BrandConfig.OnSurfaceMuted)
                                Text(formatter.format(Date(item.timeMs)), style = MaterialTheme.typography.labelSmall, color = BrandConfig.OnSurfaceMuted)
                            }
                            Text(if (item.status == "DELIVERED" || item.status == "DUPLICATE_CONFIRMED") "تم الإرسال ✓" else if (item.status == "PENDING") "معلق" else "تعذر", color = if (item.status == "DELIVERED" || item.status == "DUPLICATE_CONFIRMED") BrandConfig.Success else BrandConfig.Warning, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        if (index != operations.lastIndex) androidx.compose.material3.HorizontalDivider(color = BrandConfig.Border)
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("حالة خدمات RestPro", fontWeight = FontWeight.Bold, color = BrandConfig.OnSurface)
                StatusLine("استقبال المكالمات", if (state.remoteConfig.callsEnabled && state.permissionHealth.hasCallScreeningRole) "مفعّل" else "متوقف أو يحتاج صلاحية", if (state.remoteConfig.callsEnabled && state.permissionHealth.hasCallScreeningRole) BrandConfig.Success else BrandConfig.Warning)
                StatusLine("استقبال التحويلات", if (state.remoteConfig.transfersEnabled && state.permissionHealth.hasNotificationAccess) "مفعّل" else "متوقف أو يحتاج صلاحية", if (state.remoteConfig.transfersEnabled && state.permissionHealth.hasNotificationAccess) BrandConfig.Success else BrandConfig.Warning)
            }
        }

        if (missingPerms.isNotEmpty()) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFFBEB))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("تنبيه: توجد صلاحية مطلوبة غير مفعّلة", fontWeight = FontWeight.SemiBold, color = BrandConfig.Warning)
                    missingPerms.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = BrandConfig.OnSurface) }
                    if (state.remoteConfig.callsEnabled && !state.permissionHealth.hasCallScreeningRole) OutlinedButton(onClick = onRequestScreeningRole, modifier = Modifier.fillMaxWidth()) { Text("تفعيل دور تصفية المكالمات") }
                    if (state.remoteConfig.transfersEnabled && !state.permissionHealth.hasNotificationAccess) OutlinedButton(onClick = onOpenNotificationAccess, modifier = Modifier.fillMaxWidth()) { Text("تفعيل الوصول للإشعارات") }
                }
            }
        }
        state.lastSyncError?.let { err ->
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF2F2))) {
                Column(Modifier.padding(14.dp)) { Text("تنبيه اتصال", fontWeight = FontWeight.SemiBold, color = BrandConfig.Error); Text(err, style = MaterialTheme.typography.bodySmall, color = BrandConfig.OnSurface) }
            }
        }
    }
}

private data class DashboardOperation(val title: String, val subtitle: String, val timeMs: Long, val status: String, val isCall: Boolean)

@Composable
private fun DashboardMetric(title: String, value: String, caption: String, tint: Color, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = tint)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.bodySmall, color = BrandConfig.OnSurfaceMuted)
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = BrandConfig.OnSurface)
            Text(caption, style = MaterialTheme.typography.labelSmall, color = BrandConfig.OnSurfaceMuted)
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String, valueColor: Color = BrandConfig.OnSurface) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = BrandConfig.OnSurfaceMuted)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = valueColor)
    }
}
