package com.restpro.caller

import com.restpro.caller.network.CallIngestRequest
import com.restpro.caller.network.CallIngestResponse
import com.restpro.caller.network.RemoteDeviceConfigDto
import com.restpro.caller.network.RestProApiClient
import com.restpro.caller.network.ApiResult
import okhttp3.tls.HeldCertificate
import okhttp3.tls.HandshakeCertificates
import com.restpro.caller.network.TransferIngestResponse
import com.restpro.caller.network.TransferIngestRequest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.security.MessageDigest
import org.junit.Test

/**
 * اختبارات وحدة فعلية (JVM) لعقود الشبكة وسياسة HTTPS والردود المرنة وإعدادات الأوضاع الأربعة.
 * لا تغني عن الاختبارات الميدانية على هاتف Android حقيقي مع برنامج RestPro Desktop.
 */
class ProtocolAndQueueTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun rejectsCleartextHttpForCalls() = runTest {
        val client = RestProApiClient()
        val result = client.sendCall(
            baseUrl = "http://192.168.1.50:8080",
            pinnedCertSha256 = "0".repeat(64),
            bearerToken = "test-token",
            request = CallIngestRequest(
                callId = "11111111-1111-4111-8111-111111111111",
                phoneNumber = "+201000000001",
                receivedAt = "2026-12-23T00:00:00Z",
                deviceId = "android-test",
                attempt = 1
            )
        )
        assertTrue(result is com.restpro.caller.network.ApiResult.NetworkError)
    }

    @Test
    fun parsesMinimalFlexibleCallAndTransferAck() {
        val callAck = json.decodeFromString<CallIngestResponse>(
            """{"callId":"abc-123","status":"ACCEPTED"}"""
        )
        assertEquals("abc-123", callAck.callId)
        assertEquals("ACCEPTED", callAck.status)

        val transferAck = json.decodeFromString<TransferIngestResponse>(
            """{"transferId":"trf-1","status":"DUPLICATE","extraField":"ignored"}"""
        )
        assertEquals("trf-1", transferAck.transferId)
        assertEquals("DUPLICATE", transferAck.status)
    }

    @Test
    fun supportsAllFourIndependentOperatingModes() {
        val callsOnly = RemoteDeviceConfigDto(callsEnabled = true, transfersEnabled = false)
        assertTrue(callsOnly.callsEnabled)
        assertFalse(callsOnly.transfersEnabled)

        val transfersOnly = RemoteDeviceConfigDto(callsEnabled = false, transfersEnabled = true)
        assertFalse(transfersOnly.callsEnabled)
        assertTrue(transfersOnly.transfersEnabled)

        val both = RemoteDeviceConfigDto(callsEnabled = true, transfersEnabled = true)
        assertTrue(both.callsEnabled && both.transfersEnabled)

        val none = RemoteDeviceConfigDto(callsEnabled = false, transfersEnabled = false)
        assertFalse(none.callsEnabled || none.transfersEnabled)
    }

    @Test
    fun sendsCallOverPinnedHttpsAndValidatesAck() = runTest {
        val heldCertificate = HeldCertificate.Builder().commonName("localhost").build()
        val serverCertificates = HandshakeCertificates.Builder()
            .heldCertificate(heldCertificate)
            .build()
        val server = MockWebServer()
        server.useHttps(serverCertificates.sslSocketFactory(), false)
        server.enqueue(
            MockResponse()
                .setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"callId":"call-test-1","status":"ACCEPTED"}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"transferId":"trf-test-1","status":"ACCEPTED"}""")
        )
        server.start()
        try {
            val pin = MessageDigest.getInstance("SHA-256")
                .digest(heldCertificate.certificate.encoded)
                .joinToString(":") { "%02X".format(it) }
            val result = RestProApiClient().sendCall(
                baseUrl = server.url("/").toString().trimEnd('/'),
                pinnedCertSha256 = pin,
                bearerToken = "test-device-token",
                request = CallIngestRequest(
                    callId = "call-test-1",
                    phoneNumber = "+201000000001",
                    receivedAt = "2026-12-23T00:00:00Z",
                    deviceId = "android-test",
                    attempt = 1
                )
            )
            assertTrue(result is ApiResult.Success)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/v1/calls", request.path)
            assertEquals("Bearer test-device-token", request.getHeader("Authorization"))
            assertTrue(request.body.readUtf8().contains("call-test-1"))
            val ack = (result as ApiResult.Success).data
            assertEquals("call-test-1", ack.callId)
            assertEquals("ACCEPTED", ack.status)

            val transferResult = RestProApiClient().sendTransfer(
                baseUrl = server.url("/").toString().trimEnd('/'),
                pinnedCertSha256 = pin,
                bearerToken = "test-device-token",
                request = TransferIngestRequest(
                    transferId = "trf-test-1",
                    sourceApp = "INSTAPAY",
                    packageName = "com.egyptianbanks.instapay",
                    amount = 125.0,
                    currency = "EGP",
                    senderName = "Ali",
                    senderPhone = null,
                    referenceNumber = "IP12345",
                    occurredAt = "2026-12-23T00:00:00Z",
                    rawTitle = "InstaPay",
                    rawText = "You received EGP 125.00 from Ali. Ref: IP12345",
                    deviceId = "android-test",
                    attempt = 1
                )
            )
            assertTrue(transferResult is ApiResult.Success)
            val transferRequest = server.takeRequest()
            assertEquals("POST", transferRequest.method)
            assertEquals("/api/v1/transfers", transferRequest.path)
            assertEquals("Bearer test-device-token", transferRequest.getHeader("Authorization"))
            assertTrue(transferRequest.body.readUtf8().contains("trf-test-1"))
            val transferAck = (transferResult as ApiResult.Success).data
            assertEquals("trf-test-1", transferAck.transferId)
            assertEquals("ACCEPTED", transferAck.status)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rejectsServerWithDifferentPinnedCertificate() = runTest {
        val heldCertificate = HeldCertificate.Builder().commonName("localhost").build()
        val serverCertificates = HandshakeCertificates.Builder()
            .heldCertificate(heldCertificate)
            .build()
        val server = MockWebServer()
        server.useHttps(serverCertificates.sslSocketFactory(), false)
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.start()
        try {
            val result = RestProApiClient().sendCall(
                baseUrl = server.url("/").toString().trimEnd('/'),
                pinnedCertSha256 = "00".repeat(32),
                bearerToken = "test-device-token",
                request = CallIngestRequest(
                    callId = "call-test-2",
                    phoneNumber = "+201000000002",
                    receivedAt = "2026-12-23T00:00:00Z",
                    deviceId = "android-test",
                    attempt = 1
                )
            )
            assertTrue(result is ApiResult.NetworkError)
        } finally {
            server.shutdown()
        }
    }
}
