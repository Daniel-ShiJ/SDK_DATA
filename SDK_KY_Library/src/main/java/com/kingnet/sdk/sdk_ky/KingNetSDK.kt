package com.kingnet.sdk.sdk_ky

import android.app.Application
import com.kingnet.sdk.collectdata.CollectData
import com.kingnet.sdk.collectdata.PopEvent
import com.kingnet.sdk.common.SDKConfig

/**
 * Author:Daniel.ShiJ
 * Date:2024/10/12 09:52
 * Description:初始化sdk
 */
object KingNetSDK {
    private val eventReporter = EventReporter({ CollectData.isInitialized }) { userId, eventName, params ->
        PopEvent.uploadEvent(userId, eventName, params)
    }

    /**
     * 初始化
     */
    private fun init(application: Application) {
        SDKApplication.mContext = application
    }

    fun setIsDebug(isDebug:Boolean){
        SDKConfig.isDebug = isDebug
    }

    /**
     * 初始化数据收集
     */
    fun initCollectData(application: Application, url: String) {
        init(application)
        CollectData.init(application, url)
    }

    /**
     * 上传事件
     * @param params 宿主事件属性，支持 JSON 字符串、数字、布尔值、对象、数组和 null。
     */
    fun popEvent(userId: String, eventName: String, params: Map<String, Any?> = emptyMap()) {
        eventReporter.submit(userId, eventName, params, callback = null)
    }

    /**
     * 异步上传一次事件，完成后在 SDK 后台线程上回调一次。更新 UI 时请切换到主线程。
     */
    fun popEvent(
        userId: String,
        eventName: String,
        params: Map<String, Any?> = emptyMap(),
        callback: (ReportResult) -> Unit
    ) {
        eventReporter.submit(userId, eventName, params, callback)
    }
}
