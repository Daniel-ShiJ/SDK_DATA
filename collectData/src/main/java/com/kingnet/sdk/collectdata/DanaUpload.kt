package com.kingnet.sdk.collectdata

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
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
        contentType: String
    ): EventResponse {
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
        val json = try {
            gson.fromJson(payload, JsonElement::class.java)?.takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: JsonParseException) {
            null
        }
        val code = json?.get("code")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            ?.asString?.toIntOrNull()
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
