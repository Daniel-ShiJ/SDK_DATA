# SDK_DATA

## Gradle 接入

在宿主项目的 `settings.gradle.kts` 中，将 JitPack 加入 `dependencyResolutionManagement.repositories`。

```kotlin
maven("https://jitpack.io") {
    content { includeGroup("com.github.Daniel-ShiJ.SDK_DATA") }
}
```

在 App 模块的 `build.gradle.kts` 中添加依赖。

```kotlin
implementation("com.github.Daniel-ShiJ.SDK_DATA:SDK_KY_Library:v1.0.8")
```

## 初始化与上报

在 `Application.onCreate()` 中使用已配置 Dana 参数的宿主应用初始化 SDK。

```kotlin
import com.kingnet.sdk.sdk_ky.KingNetSDK

KingNetSDK.initCollectData(application, danaBaseUrl)
```

原接口可以继续使用。

```kotlin
KingNetSDK.popEvent("100028391", "video_play_start", mapOf("episode_no" to 1))
```

需要获知结果时使用带回调的重载。每次调用完成后，SDK 在后台线程执行一次回调。更新 UI 时，请切换到主线程。

```kotlin
KingNetSDK.popEvent("100028391", "video_play_start", mapOf("episode_no" to 1)) { result ->
    if (result.isSuccess) {
        // 已收到成功回执
    } else {
        // 使用 result.errorType、result.code、result.httpCode 和 result.message 处理失败
    }
}
```

## 回调结果

```kotlin
fun popEvent(
    userId: String,
    eventName: String,
    params: Map<String, Any?> = emptyMap(),
    callback: (ReportResult) -> Unit
)
```

`ReportResult` 包含 `isSuccess: Boolean`、`code: Int?`、`message: String?`、`httpCode: Int?` 和 `errorType: ReportErrorType?`。HTTP 2xx 且Dana 返回的业务码为 `0` 时，上报成功。支持根级业务码 `0`、字符串 `"0"` 和对象中的 `code`。其余结果按原因区分为 `NETWORK`、`TIMEOUT`、`HTTP`、`BUSINESS`、`PARSE`、`NOT_INITIALIZED` 或 `UNKNOWN`。

| 场景 | 示例结果 |
| --- | --- |
| HTTP 200，Dana 返回 `{"code":0}` | `ReportResult(true, code = 0, httpCode = 200)` |
| HTTP 200，Dana 返回 `{"code":17,"msg":"rejected"}` | `ReportResult(false, code = 17, message = "rejected", httpCode = 200, errorType = ReportErrorType.BUSINESS)` |
| 连接超时 | `ReportResult(false, errorType = ReportErrorType.TIMEOUT)` |

调试时可调用 `KingNetSDK.setIsDebug(true)` 查看上报开始时间、耗时、HTTP 状态、业务码、失败类型和回调执行状态。每次调用只尝试发送一次，由宿主决定如何处理失败事件。
