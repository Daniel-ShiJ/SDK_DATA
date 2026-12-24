package com.kingnet.sdk.collectdata

import com.kingnet.sdk.common.SDKConfig
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.ConnectException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DanaUploadTest {
    private var wasDebug = false

    @Before
    fun disableAndroidDebugLog() {
        wasDebug = SDKConfig.isDebug
        SDKConfig.isDebug = false
    }

    @After
    fun restoreAndroidDebugLog() {
        SDKConfig.isDebug = wasDebug
    }

    @Test
    fun readsBusinessCodeAndPreservesWireProtocol() = withServer { server ->
        server.enqueue(response(201, """{"code":0,"message":"accepted"}"""))
        assertEquals(EventResponse(201, 0, "accepted"), upload(server))
        val request = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/dana", request.path)
        assertEquals("2", request.getHeader("Version"))
        assertEquals("topic", request.getHeader("Topic"))
        assertEquals("signed", request.getHeader("Authorization"))
        assertEquals("encryption/x-gzip", request.getHeader("Content-Type"))
        assertEquals("payload", request.body.readUtf8())
    }

    @Test
    fun readsFailureMessageFromHttp200AndHttpErrors() = withServer { server ->
        listOf(200, 400, 500).forEach { status ->
            server.enqueue(response(status, """{"code":19,"msg":"rejected"}"""))
            assertEquals(EventResponse(status, 19, "rejected"), upload(server))
        }
    }

    @Test
    fun emptyMalformedAndMissingCodeNeverProduceSuccessCode() = withServer { server ->
        listOf("", "{", """{code:0}""", """{"message":"missing"}""", """{"code":null}""",
            """{"code":"not a code"}""", """{"code":0.5}""", """{"code":0} {}""").forEach { payload ->
            server.enqueue(response(200, payload))
            val result = upload(server)
            assertEquals(200, result.httpCode)
            assertNull(payload, result.code)
        }
    }

    @Test
    fun parsesTheLiveScalarReceiptAndStringBusinessCodes() = withServer { server ->
        val fixtures = mapOf(
            "0" to 0,
            "7" to 7,
            """"0"""" to 0,
            """"-3"""" to -3,
            """{"code":"0"}""" to 0,
            """{"code":"19","msg":"not accepted"}""" to 19
        )
        for ((body, expected) in fixtures) {
            server.enqueue(response(200, body))
            assertEquals(body, expected, upload(server).code)
        }
        server.enqueue(response(500, "0"))
        assertEquals(0, upload(server).code)
    }

    @Test
    fun debugBodyKeepsCodeAndRedactsCredentialsAndFreeFormData() {
        val raw = """{"code":"0","message":"private","token":"secret","user_id":"123"}"""
        val json = com.google.gson.JsonParser.parseString(raw).asJsonObject
        val safe = safeResponseBody(raw, json, json, json.get("code"), 0)
        assertEquals("""{"code":"0","message":"[redacted]","_other":"[redacted]"}""", safe)
        assertEquals("0", safeResponseBody("0", com.google.gson.JsonParser.parseString("0"), null, null, 0))
        assertEquals("<redacted 6 chars>", safeResponseBody("secret", null, null, null, null))
    }

    @Test
    fun deviceReadFailureFallsBackWithoutAffectingOtherFields() {
        assertEquals("", readDeviceAttribute("_nettype") { throw SecurityException() })
        assertEquals("en", readDeviceAttribute("lang") { "en" })
    }

    @Test
    fun refusesRedirectAndRetryAfterFollowUp() {
        listOf(302, 503).forEach { status ->
            withServer { server ->
                server.enqueue(response(status, "service unavailable")
                    .setHeader("Location", "/dana").setHeader("Retry-After", "0"))
                server.enqueue(response(200, """{"code":0}"""))
                assertEquals(status, upload(server).httpCode)
                assertEquals(1, server.requestCount)
            }
        }
    }

    @Test
    fun propagatesDnsFailure() {
        val lookups = AtomicInteger()
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                lookups.incrementAndGet()
                throw UnknownHostException("test DNS failure")
            }
        })
        assertThrows(UnknownHostException::class.java) {
            uploadUrl("http://dana.invalid/", DanaUpload(client))
        }
        assertEquals(1, lookups.get())
    }

    @Test
    fun propagatesConnectionFailure() {
        val port = ServerSocket(0).use { it.localPort }
        assertThrows(ConnectException::class.java) {
            uploadUrl("http://127.0.0.1:$port/", DanaUpload())
        }
    }

    @Test
    fun propagatesTimeoutBeforeHeaders() = withServer { server ->
        server.enqueue(response(200, """{"code":0}""").setHeadersDelay(600, TimeUnit.MILLISECONDS))
        assertThrows(SocketTimeoutException::class.java) { upload(server, shortTimeoutUploader()) }
    }

    @Test
    fun keepsStatusWhenReadingEitherResponseBodyTimesOut() = withServer { server ->
        listOf(200, 500).forEach { status ->
            server.enqueue(response(status, """{"code":0}""").setBodyDelay(600, TimeUnit.MILLISECONDS))
            val result = upload(server, shortTimeoutUploader())
            assertEquals(status, result.httpCode)
            assertTrue(result.readError is SocketTimeoutException)
        }
    }

    private fun shortTimeoutUploader() =
        DanaUpload(OkHttpClient.Builder().readTimeout(150, TimeUnit.MILLISECONDS))

    private fun response(code: Int, body: String) = MockResponse().setResponseCode(code).setBody(body)

    private fun upload(server: MockWebServer, uploader: DanaUpload = DanaUpload()) =
        uploadUrl(server.url("/").toString(), uploader)

    private fun uploadUrl(baseUrl: String, uploader: DanaUpload) = runBlocking {
        uploader.send(baseUrl, "payload", "signed", "topic", "encryption/x-gzip")
    }

    private fun withServer(block: (MockWebServer) -> Unit) {
        MockWebServer().use { server ->
            server.start()
            block(server)
        }
    }
}
