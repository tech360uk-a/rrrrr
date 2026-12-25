package com.example

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.data.local.WebhookEndpointEntity
import com.example.gateway.security.KeystoreCryptoManager
import com.example.gateway.webhook.WebhookDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.X509TrustManager

/**
 * Regression tests for the webhook double-record defect: one attempt must create
 * exactly one delivery row, HTTP failures keep their status code, transport
 * failures are distinguished, and 5xx/transport failures retry (4xx does not).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WebhookDispatcherRobolectricTest {
    private lateinit var db: AloGatewayDatabase
    private lateinit var server: MockWebServer
    private lateinit var crypto: KeystoreCryptoManager
    private lateinit var endpoint: WebhookEndpointEntity

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Application>(),
            AloGatewayDatabase::class.java
        ).allowMainThreadQueries().build()
        crypto = KeystoreCryptoManager { SecretKeySpec(ByteArray(32) { 7 }, "AES") }

        val held = HeldCertificate.Builder()
            .addSubjectAlternativeName("127.0.0.1")
            .addSubjectAlternativeName("localhost")
            .build()
        server = MockWebServer()
        val serverCertificates = HandshakeCertificates.Builder()
            .heldCertificate(held)
            .build()
        server.useHttps(serverCertificates.sslSocketFactory(), false)
        server.start()

        val trust = HandshakeCertificates.Builder()
            .heldCertificate(held)
            .addTrustedCertificate(held.certificate)
            .build()
        testClient = OkHttpClient.Builder()
            .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.MILLISECONDS)
            .writeTimeout(2, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        endpoint = WebhookEndpointEntity(
            id = "wh-test",
            label = "Test hook",
            url = server.url("/hook").toString(),
            encryptedSigningSecret = crypto.encrypt("test-signing-secret"),
            isEnabled = true
        )
        runBlocking { db.webhookDao().upsertEndpoint(endpoint) }
    }

    @After fun tearDown() {
        server.shutdown()
        db.close()
    }

    private fun dispatcher(maxAttempts: Int = 3) = WebhookDispatcher(
        webhookDao = db.webhookDao(),
        crypto = crypto,
        maxAttempts = maxAttempts,
        retryBaseDelayMs = 1L,
        httpClient = testClient
    )

    private fun deliveries() = runBlocking { db.webhookDao().observeRecentDeliveries().first() }

    @Test fun `http 2xx records exactly one successful delivery with signature`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        val result = dispatcher().sendTestPing(endpoint, "device-1")
        assertTrue(result.isSuccess)
        assertEquals(204, result.getOrNull())

        val rows = deliveries()
        assertEquals(1, rows.size)
        assertEquals(204, rows[0].httpStatus)
        assertTrue(rows[0].success)
        assertEquals(1, server.requestCount)

        val request = server.takeRequest()
        assertNotNull(request.getHeader("X-ALO-Signature")?.startsWith("sha256="))
        assertTrue(request.getHeader("X-ALO-Signature")!!.startsWith("sha256="))
        assertTrue(request.body.readUtf8().contains("\"specversion\":\"1.0\""))
    }

    @Test fun `http 4xx records one row with code and does not retry`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("bad request"))
        val result = dispatcher().sendTestPing(endpoint, "device-1")
        assertTrue(result.isFailure)
        val rows = deliveries()
        assertEquals(1, rows.size)
        assertEquals(400, rows[0].httpStatus)
        assertFalse(rows[0].success)
        assertEquals(1, server.requestCount)

        val stored = db.webhookDao().observeEndpoints().first().first { it.id == "wh-test" }
        assertEquals(400, stored.lastStatusCode)
        assertTrue(stored.lastError?.contains("HTTP 400") == true)
    }

    @Test fun `http 5xx retries then succeeds with one row per attempt`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val result = dispatcher().sendTestPing(endpoint, "device-1")
        assertTrue(result.isSuccess)
        assertEquals(200, result.getOrNull())
        val codes = deliveries().map { it.httpStatus ?: -1 }.sorted()
        assertEquals(listOf(200, 503), codes)
        assertEquals(2, server.requestCount)
    }

    @Test fun `http 5xx exhausts retries with one row per attempt`() = runBlocking {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(500)) }
        val result = dispatcher().sendTestPing(endpoint, "device-1")
        assertTrue(result.isFailure)
        val rows = deliveries()
        assertEquals(3, rows.size)
        assertTrue(rows.all { it.httpStatus == 500 && !it.success })
        assertEquals(500, db.webhookDao().observeEndpoints().first().first().lastStatusCode)
    }

    @Test fun `read timeout is a transport failure with null code and retries`() = runBlocking {
        // 2s header delay vs 300ms client read timeout (headers are what execute() waits for).
        repeat(2) { server.enqueue(MockResponse().setResponseCode(200).setHeadersDelay(2, TimeUnit.SECONDS)) }
        val result = dispatcher(maxAttempts = 2).sendTestPing(endpoint, "device-1")
        assertTrue(result.isFailure)
        val rows = deliveries()
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.httpStatus == null && !it.success })
        assertTrue(rows.all { it.responseNote?.startsWith("Transport failure:") == true })
    }

    @Test fun `connection failure is a transport failure`() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)) }
        val result = dispatcher(maxAttempts = 2).sendTestPing(endpoint, "device-1")
        assertTrue(result.isFailure)
        val rows = deliveries()
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.httpStatus == null && it.responseNote?.startsWith("Transport failure:") == true })
    }

    companion object {
        private lateinit var testClient: OkHttpClient
    }
}
