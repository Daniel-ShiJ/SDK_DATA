package com.kingnet.sdk.collectdata

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.kingnet.sdk.common.SDKConfig
import com.kingnet.sdk.common.utils.LogUtils
import okhttp3.HttpUrl.Companion.toHttpUrl
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import retrofit2.Retrofit
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The HTTP status and any business result returned by Dana. */
data class EventResponse(
    val httpCode: Int,
    val code: Int?,
    val message: String?,
    val readError: IOException? = null
)

internal class DanaUpload(
    clientBuilder: OkHttpClient.Builder = OkHttpClient.Builder()
        .connectTimeout(90, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
) {
    private val client = clientBuilder
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .addInterceptor { chain ->
            chain.proceed(chain.request()).also { response ->
                chain.request().tag(AtomicInteger::class.java)?.set(response.code)
            }
        }
        .build()
    private val services = ConcurrentHashMap<String, IPopService>()
    private val gson = GsonBuilder().setStrictness(Strictness.STRICT).create()

    suspend fun send(
        baseUrl: String,
        encryptedData: String,
        authorization: String,
        topic: String,
        contentType: String,
        eventName: String = ""
    ): EventResponse {
        if (SDKConfig.isDebug) {
            val url = baseUrl.toHttpUrl().newBuilder()
                .username("").password("").encodedPath("/dana").query(null).fragment(null).build()
            LogUtils.d("event=$eventName requestUrl=$url")
        }
        val service = services.computeIfAbsent(baseUrl) { url ->
            Retrofit.Builder().baseUrl(url).client(client).build().create(IPopService::class.java)
        }
        val body = encryptedData.toByteArray().toRequestBody(contentType.toMediaType())
        val oneShotBody = object : RequestBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
        }
        // Retrofit buffers HTTP error bodies before returning the response.
        val status = AtomicInteger()
        val response = try {
            service.uploadResponse(oneShotBody, authorization, topic, status)
        } catch (error: IOException) {
            val httpCode = status.get()
            if (httpCode == 0) throw error
            return EventResponse(httpCode, null, error.message, error)
        }
        val payload = try {
            (response.body() ?: response.errorBody())?.use { it.string() }.orEmpty()
        } catch (error: IOException) {
            return EventResponse(response.code(), null, error.message, error)
        }
        val receipt = try {
            gson.fromJson(payload, JsonElement::class.java)
        } catch (error: JsonParseException) {
            LogUtils.debugException("event=$eventName invalid Dana response", error)
            null
        }
        val json = receipt?.takeIf { it.isJsonObject }?.asJsonObject
        val codeValue = if (json == null) receipt else json.get("code")
        val code = codeValue?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.toIntOrNull()
        if (SDKConfig.isDebug) {
            val safeBody = safeResponseBody(payload, receipt, json, codeValue, code)
            LogUtils.d("event=$eventName httpCode=${response.code()} responseBody=$safeBody code=$code")
        }
        val message = sequenceOf("message", "msg")
            .mapNotNull { json?.get(it)?.takeIf { value ->
                value.isJsonPrimitive && value.asJsonPrimitive.isString
            }?.asString }
            .firstOrNull { it.isNotBlank() }

        return EventResponse(
            response.code(),
            code,
            message ?: if (!response.isSuccessful) {
                payload.trim().takeIf { json == null && it.isNotEmpty() } ?: response.message()
            } else {
                null
            }
        )
    }
}

/** Only business codes are safe to copy verbatim. Free-form response data may contain credentials. */
internal fun safeResponseBody(
    payload: String,
    receipt: JsonElement?,
    json: JsonObject?,
    codeValue: JsonElement?,
    code: Int?
): String {
    if (payload.isBlank()) return "<empty>"
    if (json == null) {
        if (receipt?.isJsonPrimitive == true && code != null) {
            return if (receipt.asJsonPrimitive.isString) "\"$code\"" else code.toString()
        }
        return "<redacted ${payload.length} chars>"
    }
    val sanitized = JsonObject()
    for (key in listOf("code", "message", "msg")) {
        if (!json.has(key)) continue
        if (key == "code" && code != null) {
            if (codeValue?.asJsonPrimitive?.isString == true) sanitized.addProperty(key, code.toString())
            else sanitized.addProperty(key, code)
        } else {
            sanitized.addProperty(key, "[redacted]")
        }
    }
    if (json.size() > sanitized.size()) sanitized.addProperty("_other", "[redacted]")
    return sanitized.toString()
}
