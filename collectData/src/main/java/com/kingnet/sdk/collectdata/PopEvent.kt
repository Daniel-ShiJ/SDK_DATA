package com.kingnet.sdk.collectdata

import android.os.Build
import com.kingnet.sdk.collectdata.bean.CollectDataBean
import com.kingnet.sdk.collectdata.utils.DataMetaUtils
import com.kingnet.sdk.collectdata.utils.EncryptUtils
import com.kingnet.sdk.collectdata.utils.xxtea.XXTEA
import com.kingnet.sdk.common.utils.LogUtils
import com.kingnet.sdk.common.utils.PhoneUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Author:Daniel.ShiJ
 * Date:2024/10/12 10:40
 * Description:
 */
object PopEvent {
    /**
     * 公共参数
     */
    private val commonParams by lazy { buildCommonParams() }

    private fun buildCommonParams() = JSONObject().apply {
        CollectDataConfig.mContext?.apply {
            //token
            putOpt("app_key", DataMetaUtils.getToken())
            //imei
            putOpt("sdk_did",readDeviceAttribute("device_id") { PhoneUtils.getDeviceId(this) })
            //获取客户端版本号
            putOpt("gameversion",readDeviceAttribute("gameversion") { PhoneUtils.getVersionName(this) })
            //mac地址
            putOpt("mac", readDeviceAttribute("mac") { PhoneUtils.getMacAddress(this) })
//            //androidId
            putOpt("ssaid",readDeviceAttribute("device_id") { PhoneUtils.getDeviceId(this) })
//            //获取包名
            putOpt("bundle_id",readDeviceAttribute("bundle_id") { PhoneUtils.getPackageName(this) })
//            //获取应用名
            putOpt("gamename",readDeviceAttribute("gamename") { PhoneUtils.getAppName(this) })
            //终端
            putOpt("terminal","Android")
            //手机语言
            putOpt("lang",readDeviceAttribute("lang") { PhoneUtils.getLanguage(this) })
            //手机型号
            putOpt("_model", Build.MODEL)
            //手机品牌
            putOpt("_brand",Build.BRAND)
//            //分辨率
            putOpt("_res",readDeviceAttribute("_res") { PhoneUtils.getRes(this) })
//            //系统版本号
            putOpt("_osver","${Build.VERSION.SDK_INT}")
            //采集sdk类型
            putOpt("_sdk","Android")
            //数据sdk版本
            putOpt("_sdkserver",CollectDataConfig.VERSION)
        }
    }

    /**
     * 互斥锁是一种同步原语，用于保护关键代码段或共享资源，防止多个线程的并发访问。互斥锁确保一次只有一个协程可以获取锁，从而允许对受保护资源的独占访问。
     * 互斥锁在需要对 共享资源 进行独占访问 或 在并发环境中修改可变状态时 特别有用。它通过串行化对受保护资源的访问，有助于防止竞争条件并确保线程安全。
     */
    private val mutex = Mutex()
    private val danaUpload = DanaUpload()

    @Suppress("UNUSED_PARAMETER")
    suspend fun popEvent(
        userId: String,
        eventName: String,
        params: Map<String, Any?>,
        coroutineScope: CoroutineScope
    ) {
        uploadEvent(userId, eventName, params)
    }

    suspend fun uploadEvent(
        userId: String,
        eventName: String,
        params: Map<String, Any?>
    ): EventResponse {
        check(CollectData.isInitialized) { "SDK is not initialized" }
        val baseUrl = CollectDataConfig.baseUrl
        val topic = DataMetaUtils.getTopic()
        val compress = CollectDataConfig.isCompress
        val payload = mutex.withLock {
            buildCollectDataBean(userId, eventName, params, topic).selfToJson()
        }
        check(payload.isNotEmpty()) { "Event serialization failed" }
        val encryptedData = compressPostData(payload, compress)
        check(encryptedData.isNotEmpty()) { "Event encryption failed" }
        val authorization = EncryptUtils.getAuthorizationString(encryptedData, topic)
        val contentType = if (compress) "encryption/x-gzip" else "encryption/json"
        return danaUpload.send(baseUrl, encryptedData, authorization, topic, contentType, eventName)
    }

    /**
     * 将宿主事件属性合并到本次事件的公共属性副本。
     */
    private fun buildCollectDataBean(
        userId: String,
        eventName: String,
        params: Map<String, Any?>,
        topic: String
    ): CollectDataBean {
        val properties = JSONObject(commonParams, commonParams.keys().asSequence().toList().toTypedArray())
        params.forEach { (key, value) ->
            properties.putOpt(key, JSONObject.wrap(value))
        }
        return CollectDataBean(
            userId,
            DataMetaUtils.getProject(),
            readDeviceAttribute("did") { PhoneUtils.getDeviceId(CollectDataConfig.mContext!!) },
            eventName,
            "${System.currentTimeMillis()}",
            properties,
            topic
        )
    }

    /**
     * 加密
     */
    private fun compressPostData(source: String, isCompress: Boolean): String {
        return if (isCompress) {
            EncryptUtils.encodeData(source)
        } else {
            XXTEA.encryptToBase64String(source, DataMetaUtils.getToken())
        }
    }
}

internal inline fun readDeviceAttribute(name: String, read: () -> String): String {
    return try {
        read()
    } catch (error: Exception) {
        LogUtils.debugException("device attribute unavailable: $name", error)
        ""
    }
}
