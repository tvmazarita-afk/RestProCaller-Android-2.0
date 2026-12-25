package com.restpro.caller.network

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import okhttp3.ConnectionSpec
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * منشئ عميل HTTPS/TLS صارم.
 * - يمنع أي اتصال HTTP غير مشفر.
 * - يسمح فقط بـ TLS 1.2 و TLS 1.3.
 * - يتحقق من تطابق بصمة شهادة الخادم المثبتة (SHA-256) لمنع انتحال الخادم داخل الشبكة المحلية.
 */
object TlsPinnedClientFactory {

    fun sha256FingerprintHex(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    fun sha256SpkiBase64(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    private fun normalizeHex(value: String): String =
        value.replace(":", "").replace(" ", "").uppercase()

    /**
     * عميل مقترن: يقبل فقط الشهادة المطابقة للبصمة المخزنة داخل Android Keystore.
     */
    fun createPinnedClient(expectedCertSha256Hex: String): OkHttpClient {
        val normalizedExpected = normalizeHex(expectedCertSha256Hex)
        require(normalizedExpected.length == 64) {
            "بصمة شهادة الخادم غير صالحة"
        }

        val pinningTrustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) {
                    throw CertificateException("لم يرسل الخادم شهادة TLS")
                }
                val leaf = chain[0]
                val actualHex = normalizeHex(sha256FingerprintHex(leaf))
                if (actualHex != normalizedExpected) {
                    throw CertificateException("فشل التحقق من هوية الخادم: بصمة الشهادة لا تطابق البصمة المثبتة")
                }
                leaf.checkValidity()
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(pinningTrustManager), SecureRandom())
        }

        val tlsSpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
            .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
            .build()

        return OkHttpClient.Builder()
            .connectionSpecs(listOf(tlsSpec))
            .sslSocketFactory(sslContext.socketFactory, pinningTrustManager)
            // التحقق من اسم المضيف يُعوض بالتحقق الصارم من بصمة الشهادة الموقّعة محليًا للخادم داخل LAN
            .hostnameVerifier { _, session ->
                val certs = session.peerCertificates
                if (certs.isEmpty()) return@hostnameVerifier false
                val leaf = certs[0] as? X509Certificate ?: return@hostnameVerifier false
                normalizeHex(sha256FingerprintHex(leaf)) == normalizedExpected
            }
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false) // WorkManager هو المسؤول عن إعادة المحاولة بدقة
            .build()
    }

    /**
     * عميل مرحلة الاقتران الأولى فقط (TOFU مع إظهار بصمة الشهادة للمستخدم للمطابقة البصرية).
     * لا يُستخدم أبدًا لإرسال أرقام العملاء؛ يقتصر على قراءة هوية الخادم وإتمام التحقق الثنائي.
     */
    fun createPairingDiscoveryClient(onObservedFingerprint: (String) -> Unit): OkHttpClient {
        val tofuTrustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) {
                    throw CertificateException("لم يرسل الخادم شهادة TLS")
                }
                val leaf = chain[0]
                leaf.checkValidity()
                onObservedFingerprint(sha256FingerprintHex(leaf))
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(tofuTrustManager), SecureRandom())
        }

        val tlsSpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
            .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
            .build()

        return OkHttpClient.Builder()
            .connectionSpecs(listOf(tlsSpec))
            .sslSocketFactory(sslContext.socketFactory, tofuTrustManager)
            .hostnameVerifier { _, session -> session.peerCertificates.isNotEmpty() }
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
