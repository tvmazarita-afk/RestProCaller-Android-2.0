package com.restpro.caller.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class PairingCredentials(
    val deviceId: String,
    val deviceName: String,
    val deviceToken: String,
    val serverId: String,
    val serverName: String,
    val serverBaseUrl: String, // Must always start with https://
    val serverCertSha256Pin: String, // Colon-separated SHA-256 hex fingerprint of leaf certificate
    val pairedAtEpochMs: Long
)

/**
 * إعدادات الوظائف المرسلة حصريًا من برنامج RestPro Desktop.
 * لا يمكن للمستخدم تعديل هذه الإعدادات من داخل تطبيق الهاتف بعد الاقتران.
 */
@Serializable
data class DeviceRemoteConfig(
    val callsEnabled: Boolean = false,
    val transfersEnabled: Boolean = false,
    val extraTransferPackages: List<String> = emptyList(),
    val configVersion: Long = 0L,
    val updatedAtEpochMs: Long = 0L
)

/**
 * مدير تخزين الاعتمادات والإعدادات المحمي بواسطة Android Keystore (AES-256-GCM).
 * لا يحتوي الكود على أي كلمة مرور أو مفتاح ثابت أو رمز مشترك بين الأجهزة.
 */
class KeystoreManager(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val dataB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        return "$ivB64:$dataB64"
    }

    private fun decrypt(payload: String): String {
        val parts = payload.split(":", limit = 2)
        require(parts.size == 2) { "Invalid encrypted payload format" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "android-${UUID.randomUUID()}"
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    fun savePairing(credentials: PairingCredentials) {
        require(credentials.serverBaseUrl.startsWith("https://")) {
            "HTTPS فقط مسموح به لحفظ ارتباط الخادم"
        }
        val encrypted = encrypt(json.encodeToString(credentials))
        prefs.edit().putString(KEY_PAIRING_ENC, encrypted).apply()
    }

    fun loadPairing(): PairingCredentials? {
        val encrypted = prefs.getString(KEY_PAIRING_ENC, null) ?: return null
        return runCatching {
            val raw = decrypt(encrypted)
            json.decodeFromString<PairingCredentials>(raw)
        }.getOrNull()
    }

    /**
     * يُستدعى فقط بعد استلام أمر إلغاء اقتران موثوق من كمبيوتر RestPro المرتبط
     * (401 DEVICE_REVOKED أو status=REVOKED عبر قناة TLS المثبتة).
     */
    fun clearPairingFromAuthorizedServerRevocation() {
        // تعطيل الوظائف فورًا عند إلغاء الربط. نحتفظ بالطوابير المحلية ولا نرسلها
        // إلى أي خادم آخر تلقائيًا عند إنشاء اقتران جديد.
        saveDeviceConfig(DeviceRemoteConfig(callsEnabled = false, transfersEnabled = false))
        prefs.edit()
            .remove(KEY_PAIRING_ENC)
            .remove(KEY_LAST_SYNC_MS)
            .remove(KEY_LAST_SYNC_ERROR)
            .apply()
    }

    fun saveDeviceConfig(config: DeviceRemoteConfig) {
        val encoded = json.encodeToString(config)
        prefs.edit().putString(KEY_REMOTE_CONFIG, encoded).apply()
    }

    fun loadDeviceConfig(): DeviceRemoteConfig {
        val raw = prefs.getString(KEY_REMOTE_CONFIG, null) ?: return DeviceRemoteConfig()
        return runCatching { json.decodeFromString<DeviceRemoteConfig>(raw) }
            .getOrDefault(DeviceRemoteConfig(callsEnabled = false, transfersEnabled = false))
    }

    fun setLastSuccessfulSyncMs(epochMs: Long) {
        prefs.edit().putLong(KEY_LAST_SYNC_MS, epochMs).apply()
    }

    fun getLastSuccessfulSyncMs(): Long = prefs.getLong(KEY_LAST_SYNC_MS, 0L)

    fun setLastSyncError(error: String?) {
        if (error.isNullOrBlank()) {
            prefs.edit().remove(KEY_LAST_SYNC_ERROR).apply()
        } else {
            prefs.edit().putString(KEY_LAST_SYNC_ERROR, error.take(400)).apply()
        }
    }

    fun getLastSyncError(): String? = prefs.getString(KEY_LAST_SYNC_ERROR, null)

    fun getManualServerHost(): String = prefs.getString(KEY_MANUAL_HOST, "") ?: ""
    fun setManualServerHost(hostAndPort: String) {
        prefs.edit().putString(KEY_MANUAL_HOST, hostAndPort.trim()).apply()
    }

    fun getUseMdns(): Boolean = prefs.getBoolean(KEY_USE_MDNS, true)
    fun setUseMdns(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_USE_MDNS, enabled).apply()
    }

    fun getDeviceLabel(): String =
        prefs.getString(KEY_DEVICE_LABEL, android.os.Build.MODEL ?: "Android Phone") ?: "Android Phone"

    fun setDeviceLabel(label: String) {
        prefs.edit().putString(KEY_DEVICE_LABEL, label.trim()).apply()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "restpro_caller_master_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "restpro_caller_secure_prefs"
        private const val KEY_PAIRING_ENC = "pairing_credentials_enc"
        private const val KEY_REMOTE_CONFIG = "remote_device_config"
        private const val KEY_LAST_SYNC_MS = "last_successful_sync_ms"
        private const val KEY_LAST_SYNC_ERROR = "last_sync_error"
        private const val KEY_DEVICE_ID = "local_device_uuid"
        private const val KEY_MANUAL_HOST = "manual_server_host"
        private const val KEY_USE_MDNS = "use_mdns"
        private const val KEY_DEVICE_LABEL = "device_label"
    }
}
