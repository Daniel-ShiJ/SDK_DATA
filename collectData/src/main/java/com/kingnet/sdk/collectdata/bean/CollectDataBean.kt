package com.kingnet.sdk.collectdata.bean

import com.kingnet.sdk.collectdata.CollectDataConfig
import com.kingnet.sdk.collectdata.utils.DataMetaUtils
import com.kingnet.sdk.common.extensions.md5
import com.kingnet.sdk.collectdata.readDeviceAttribute
import com.kingnet.sdk.common.utils.LogUtils
import com.kingnet.sdk.common.utils.PhoneUtils
import org.json.JSONArray
import org.json.JSONObject

/**
 * Author:Daniel.ShiJ
 * Date:2024/10/12 11:43
 * Description:数据收集对象
 */
data class CollectDataBean @JvmOverloads constructor(
    private val ouid: String,
    private val project: String,
    private val did: String,
    private val event: String,
    private val timestamp: String,
    private val properties: JSONObject,
    private val topic: String = DataMetaUtils.getTopic()
){
    val eventid: String = (event + topic + did + timestamp).md5()

    fun selfToJson():String{
        try {
            val jsonArray = JSONArray()
            val jsonObject = JSONObject().apply {
                putOpt("project", project)
                putOpt("did", did)
                putOpt("ouid", ouid)
                put("timestamp", timestamp.toLong())
                putOpt("event", event)
                putOpt("eventid", eventid)
                //手机网络类型
                put("_nettype", readDeviceAttribute("_nettype") {
                    CollectDataConfig.mContext?.let(PhoneUtils::getNetWorkType).orEmpty()
                })
                putOpt("properties",properties)
            }
            jsonArray.put(jsonObject)
            return jsonArray.toString()
        }catch (e:Exception){
            LogUtils.debugException("Event serialization failed", e)
            return ""
        }
    }

}