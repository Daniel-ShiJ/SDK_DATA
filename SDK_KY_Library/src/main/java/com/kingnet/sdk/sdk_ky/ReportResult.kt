package com.kingnet.sdk.sdk_ky

data class ReportResult(
    val isSuccess: Boolean,
    val code: Int? = null,
    val message: String? = null,
    val httpCode: Int? = null,
    val errorType: ReportErrorType? = null
)

enum class ReportErrorType {
    NETWORK,
    TIMEOUT,
    HTTP,
    BUSINESS,
    PARSE,
    NOT_INITIALIZED,
    UNKNOWN
}
