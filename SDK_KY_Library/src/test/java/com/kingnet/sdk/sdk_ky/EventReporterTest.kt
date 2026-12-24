package com.kingnet.sdk.sdk_ky

import com.kingnet.sdk.collectdata.EventResponse
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class EventReporterTest {
    @Before
    fun disableAndroidLogging() {
        KingNetSDK.setIsDebug(false)
    }

    @Test
    fun keepsOldSignatureAndReportsWithoutCallback() {
        KingNetSDK::class.java.getMethod("popEvent", String::class.java, String::class.java, Map::class.java)
        KingNetSDK.popEvent("user", "old")
        val sent = LinkedBlockingQueue<String>()
        val reporter = EventReporter({ true }) { _, event, _ ->
            sent.add(event)
            EventResponse(200, 0, null)
        }
        reporter.submit("user", "legacy", emptyMap(), null)
        assertEquals("legacy", sent.await())
    }

    @Test
    fun publicOverloadReturnsNotInitializedOnBackgroundThread() {
        val result = LinkedBlockingQueue<Pair<Thread, ReportResult>>()
        val caller = Thread.currentThread()
        KingNetSDK.popEvent("user", "not-ready") { result.add(Thread.currentThread() to it) }
        val (thread, report) = result.await()
        assertNotSame(caller, thread)
        assertEquals(ReportErrorType.NOT_INITIALIZED, report.errorType)
        assertFalse(report.isSuccess)
        assertNull(report.httpCode)
    }

    @Test
    fun callbackReportsSuccessfulAndFailedBusinessResults() {
        assertEquals(ReportResult(true, 0, "ok", 201), report { EventResponse(201, 0, "ok") })
        assertEquals(
            ReportResult(false, 17, "denied", 200, ReportErrorType.BUSINESS),
            report { EventResponse(200, 17, "denied") }
        )
    }

    @Test
    fun httpErrorsRetainRealStatusAndBusinessFields() {
        listOf(302, 400, 500).forEach { status ->
            assertEquals(
                ReportResult(false, 0, "server", status, ReportErrorType.HTTP),
                report { EventResponse(status, 0, "server") }
            )
        }
    }

    @Test
    fun parseErrorsPreserveHttpCodeAndServerMessage() {
        val result = report { EventResponse(200, null, "missing code") }
        assertEquals(ReportResult(false, null, "missing code", 200, ReportErrorType.PARSE), result)
    }

    @Test
    fun mapsDnsConnectionTimeoutAndUnexpectedExceptions() {
        val cases = listOf(
            UnknownHostException("DNS") to ReportErrorType.NETWORK,
            ConnectException("offline") to ReportErrorType.NETWORK,
            SocketTimeoutException("timeout") to ReportErrorType.TIMEOUT,
            IllegalStateException("unexpected") to ReportErrorType.UNKNOWN
        )
        cases.forEach { (exception, type) ->
            assertEquals(
                ReportResult(false, message = exception.message, errorType = type),
                report { throw exception }
            )
        }
        val timeout = SocketTimeoutException("read timeout")
        assertEquals(
            ReportResult(false, message = "read timeout", httpCode = 200, errorType = ReportErrorType.TIMEOUT),
            report { EventResponse(200, null, null, timeout) }
        )
    }

    @Test
    fun concurrentCallbacksStayPairedAndRunExactlyOnce() {
        val count = 24
        val completed = CountDownLatch(count)
        val results = ConcurrentHashMap<Int, MutableList<Int?>>()
        val calls = AtomicInteger()
        val reporter = EventReporter({ true }) { _, eventName, _ ->
            val id = eventName.toInt()
            delay((count - id).toLong())
            EventResponse(200, id, null)
        }

        repeat(count) { id ->
            reporter.submit("user", id.toString(), emptyMap()) { result ->
                synchronized(results) { results.getOrPut(id) { mutableListOf() }.add(result.code) }
                calls.incrementAndGet()
                completed.countDown()
            }
        }

        assertTrue(completed.await(5, TimeUnit.SECONDS))
        repeat(count) { assertEquals(listOf(it), results[it]) }
        assertEquals(count, calls.get())
    }

    @Test
    fun callbackCanReportAgainAndThrowWithoutAffectingOtherEvents() {
        val results = LinkedBlockingQueue<String>()
        val nestedDone = CountDownLatch(1)
        val reporter = EventReporter({ true }) { _, name, _ -> EventResponse(200, 0, name) }
        reporter.submit("user", "outer", emptyMap()) { result ->
            reporter.submit("user", "nested", emptyMap()) {
                results.add(it.message!!)
                nestedDone.countDown()
            }
            if (nestedDone.await(3, TimeUnit.SECONDS)) results.add(result.message!!)
            throw AssertionError("callback error")
        }
        assertEquals("nested", results.await())
        assertEquals("outer", results.await())
        reporter.submit("user", "later", emptyMap()) { results.add(it.message!!) }
        assertEquals("later", results.await())
        assertNull(results.poll(150, TimeUnit.MILLISECONDS))
    }

    private fun report(upload: suspend () -> EventResponse): ReportResult {
        val queue = LinkedBlockingQueue<ReportResult>()
        EventReporter({ true }) { _, _, _ -> upload() }.submit("user", "event", emptyMap()) { queue.add(it) }
        return queue.await()
    }

    private fun <T> LinkedBlockingQueue<T>.await(): T =
        checkNotNull(poll(5, TimeUnit.SECONDS)) { "Timed out waiting for the report" }
}
