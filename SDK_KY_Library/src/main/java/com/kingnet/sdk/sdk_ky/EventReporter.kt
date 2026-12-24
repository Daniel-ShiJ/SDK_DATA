package com.kingnet.sdk.sdk_ky

import com.kingnet.sdk.collectdata.EventResponse
import com.kingnet.sdk.common.utils.LogUtils
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

internal class EventReporter(
    private val isInitialized: () -> Boolean,
    private val upload: suspend (String, String, Map<String, Any?>) -> EventResponse
) {
    fun submit(
        userId: String,
        eventName: String,
        params: Map<String, Any?>,
        callback: ((ReportResult) -> Unit)?
    ) {
        val startedAt = System.currentTimeMillis()
        val startedNanos = System.nanoTime()
        val initialized = isInitialized()
        val properties = runCatching { params.toMap() }

        launchReport {
            LogUtils.d("event=$eventName startedAt=$startedAt")
            val result = if (initialized) {
                try {
                    val response = upload(userId, eventName, properties.getOrThrow())
                    response.readError?.let { LogUtils.debugException("event=$eventName response read failed", it) }
                    response.toReportResult()
                } catch (error: Throwable) {
                    LogUtils.debugException("event=$eventName report failed", error)
                    error.toReportFailure()
                }
            } else {
                ReportResult(false, message = "SDK is not initialized", errorType = ReportErrorType.NOT_INITIALIZED)
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)
            try {
                callback?.invoke(result)
            } catch (error: Throwable) {
                LogUtils.debugException("event=$eventName callback threw", error)
            } finally {
                LogUtils.d(
                    "event=$eventName elapsedMs=$elapsedMs httpCode=${result.httpCode} " +
                        "code=${result.code} isSuccess=${result.isSuccess} " +
                        "errorType=${result.errorType} callbackInvoked=${callback != null}"
                )
            }
        }
    }
}

internal fun EventResponse.toReportResult(): ReportResult {
    if (httpCode !in 200..299) {
        return ReportResult(false, code, message, httpCode, ReportErrorType.HTTP)
    }
    readError?.let { return it.toReportFailure(httpCode) }
    return when (code) {
        null -> ReportResult(
            false, message = message ?: "Missing or invalid business code", httpCode = httpCode,
            errorType = ReportErrorType.PARSE
        )
        0 -> ReportResult(true, code, message, httpCode)
        else -> ReportResult(false, code, message, httpCode, ReportErrorType.BUSINESS)
    }
}

internal fun Throwable.toReportFailure(httpCode: Int? = null): ReportResult {
    val type = when (this) {
        is InterruptedIOException -> ReportErrorType.TIMEOUT
        is IOException -> ReportErrorType.NETWORK
        else -> ReportErrorType.UNKNOWN
    }
    return ReportResult(false, message = message, httpCode = httpCode, errorType = type)
}
