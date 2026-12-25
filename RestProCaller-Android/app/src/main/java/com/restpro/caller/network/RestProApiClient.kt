package com.restpro.caller.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class HttpError(val code: Int, val errorCode: String, val message: String) : ApiResult<Nothing>()
    data class NetworkError(val message: String, val cause: Throwable? = null) : ApiResult<Nothing>()
}

class RestProApiClient {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun normalizeFingerprint(value: String): String =
        value.replace(":", "").replace(" ", "").uppercase()

    private fun enforceHttps(baseUrl: String): String {
        val cleaned = baseUrl.trim().trimEnd('/')
        require(cleaned.startsWith("https://")) {
            "تم رفض الاتصال: يجب استخدام HTTPS المشفر فقط"
        }
        return cleaned
    }

    suspend fun checkHealthForPairing(
        baseUrl: String,
        onCertObserved: (String) -> Unit
    ): ApiResult<Pair<HealthResponse, String>> = withContext(Dispatchers.IO) {
        val url = try { enforceHttps(baseUrl) } catch (e: Exception) {
            return@withContext ApiResult.NetworkError(e.message ?: "رابط غير صالح", e)
        }
        var observedFp = ""
        val client = TlsPinnedClientFactory.createPairingDiscoveryClient { fp ->
            observedFp = fp
            onCertObserved(fp)
        }
        val result = executeGet(client, "$url/api/v1/health", null) { body ->
            json.decodeFromString<HealthResponse>(body)
        }
        when (result) {
            is ApiResult.Success -> {
                val observed = normalizeFingerprint(observedFp)
                val advertised = normalizeFingerprint(result.data.certFingerprintSha256)
                if (observed.length != 64 || advertised.length != 64 || observed != advertised) {
                    ApiResult.NetworkError(
                        "بصمة شهادة TLS الفعلية لا تطابق البصمة التي أعلنها RestPro Desktop. تم إيقاف الاقتران لحماية الاتصال."
                    )
                } else {
                    ApiResult.Success(result.data to observedFp)
                }
            }
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
    }

    suspend fun initiatePairing(
        baseUrl: String,
        pinnedCertSha256: String,
        request: PairingInitiateRequest
    ): ApiResult<PairingInitiateResponse> = withContext(Dispatchers.IO) {
        val url = try { enforceHttps(baseUrl) } catch (e: Exception) {
            return@withContext ApiResult.NetworkError(e.message ?: "رابط غير صالح", e)
        }
        val client = TlsPinnedClientFactory.createPinnedClient(pinnedCertSha256)
        val result = executePost(client, "$url/api/v1/pairing/initiate", null, json.encodeToString(request)) {
            json.decodeFromString<PairingInitiateResponse>(it)
        }
        if (result is ApiResult.Success) {
            val expected = normalizeFingerprint(pinnedCertSha256)
            val advertised = normalizeFingerprint(result.data.certFingerprintSha256)
            if (expected.length != 64 || advertised.length != 64 || expected != advertised) {
                return@withContext ApiResult.NetworkError(
                    "استجابة الاقتران أعلنت بصمة شهادة مختلفة عن الشهادة التي تم التحقق منها."
                )
            }
        }
        result
    }

    suspend fun confirmPairing(
        baseUrl: String,
        pinnedCertSha256: String,
        request: PairingConfirmRequest
    ): ApiResult<PairingStatusResponse> = withContext(Dispatchers.IO) {
        val url = try { enforceHttps(baseUrl) } catch (e: Exception) {
            return@withContext ApiResult.NetworkError(e.message ?: "رابط غير صالح", e)
        }
        val client = TlsPinnedClientFactory.createPinnedClient(pinnedCertSha256)
        executePost(client, "$url/api/v1/pairing/confirm", null, json.encodeToString(request)) {
            json.decodeFromString(it)
        }
    }

    suspend fun pollPairingStatus(
        baseUrl: String,
        pinnedCertSha256: String,
        sessionId: String
    ): ApiResult<PairingStatusResponse> = withContext(Dispatchers.IO) {
        val url = try { enforceHttps(baseUrl) } catch (e: Exception) {
            return@withContext ApiResult.NetworkError(e.message ?: "رابط غير صالح", e)
        }
        val client = TlsPinnedClientFactory.createPinnedClient(pinnedCertSha256)
        executeGet(client, "$url/api/v1/pairing/status/$sessionId", null) {
            json.decodeFromString(it)
        }
    }

    suspend fun sendCall(
        baseUrl: String,
        pinnedCertSha256: String,
        bearerToken: String,
        request: CallIngestRequest
    ): ApiResult<CallIngestResponse> = withContext(Dispatchers.IO) {
        val url = try { enforceHttps(baseUrl) } catch (e: Exception) {
            return@withContext ApiResult.NetworkError(e.message ?: "رابط غير صالح", e)
        }
        val client = TlsPinnedClientFactory.createPinnedClient(pinnedCertSha256)
        executePost(client, "$url/api/v1/calls", bearerToken, json.encodeToString(request)) {
            json.decodeFromString(it)
        }
    }

    suspend fun sendTransfer(
        baseUrl: String,
        pinnedCertSha256: String,
        bearerToken: String,
        request: TransferIngestRequest
    ): ApiResult<TransferIngestResponse> = withContext(Dispatchers.IO) {
        val url = try { enforceHttps(baseUrl) } catch (e: Exception) {
            return@withContext ApiResult.NetworkError(e.message ?: "رابط غير صالح", e)
        }
        val client = TlsPinnedClientFactory.createPinnedClient(pinnedCertSha256)
        executePost(client, "$url/api/v1/transfers", bearerToken, json.encodeToString(request)) {
            json.decodeFromString(it)
        }
    }

    suspend fun fetchDeviceStatus(
        baseUrl: String,
        pinnedCertSha256: String,
        bearerToken: String
    ): ApiResult<DeviceMeResponse> = withContext(Dispatchers.IO) {
        val url = try { enforceHttps(baseUrl) } catch (e: Exception) {
            return@withContext ApiResult.NetworkError(e.message ?: "رابط غير صالح", e)
        }
        val client = TlsPinnedClientFactory.createPinnedClient(pinnedCertSha256)
        executeGet(client, "$url/api/v1/devices/me", bearerToken) {
            json.decodeFromString(it)
        }
    }

    suspend fun fetchDeviceConfig(
        baseUrl: String,
        pinnedCertSha256: String,
        bearerToken: String
    ): ApiResult<DeviceConfigResponse> = withContext(Dispatchers.IO) {
        val url = try { enforceHttps(baseUrl) } catch (e: Exception) {
            return@withContext ApiResult.NetworkError(e.message ?: "رابط غير صالح", e)
        }
        val client = TlsPinnedClientFactory.createPinnedClient(pinnedCertSha256)
        executeGet(client, "$url/api/v1/devices/config", bearerToken) {
            json.decodeFromString(it)
        }
    }

    private fun <T> executeGet(
        client: OkHttpClient,
        url: String,
        bearerToken: String?,
        parser: (String) -> T
    ): ApiResult<T> {
        val reqBuilder = Request.Builder().url(url).get()
        if (!bearerToken.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer $bearerToken")
        }
        return execute(client, reqBuilder.build(), parser)
    }

    private fun <T> executePost(
        client: OkHttpClient,
        url: String,
        bearerToken: String?,
        bodyJson: String,
        parser: (String) -> T
    ): ApiResult<T> {
        val reqBuilder = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody(jsonMedia))
        if (!bearerToken.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer $bearerToken")
        }
        return execute(client, reqBuilder.build(), parser)
    }

    private fun <T> execute(
        client: OkHttpClient,
        request: Request,
        parser: (String) -> T
    ): ApiResult<T> {
        return try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    try {
                        ApiResult.Success(parser(rawBody))
                    } catch (parseErr: Throwable) {
                        ApiResult.HttpError(
                            code = response.code,
                            errorCode = "INVALID_RESPONSE_JSON",
                            message = "صيغة استجابة الخادم غير متوافقة: ${parseErr.message ?: rawBody.take(120)}"
                        )
                    }
                } else {
                    val err = runCatching {
                        json.decodeFromString<ApiErrorResponse>(rawBody)
                    }.getOrNull()
                    ApiResult.HttpError(
                        code = response.code,
                        errorCode = err?.error ?: "HTTP_${response.code}",
                        message = err?.message?.ifBlank { null } ?: "رفض الخادم الطلب (${response.code})"
                    )
                }
            }
        } catch (io: IOException) {
            ApiResult.NetworkError(io.message ?: "تعذر الوصول إلى كمبيوتر RestPro", io)
        } catch (t: Throwable) {
            ApiResult.NetworkError(t.message ?: "خطأ غير متوقع في الاتصال", t)
        }
    }
}
