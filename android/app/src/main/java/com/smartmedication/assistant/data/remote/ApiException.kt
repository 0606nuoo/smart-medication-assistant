package com.smartmedication.assistant.data.remote

/**
 * 接口调用失败时抛出的**唯一**异常类型。
 *
 * 页面层只 catch 这一种：网络不通、超时、HTTP 非 2xx、业务 `success:false`、
 * JSON 解不开、数据结构不对，全部收敛到这里。UI 不需要认识
 * `IOException` / `SerializationException` 这些传输层的脸。
 *
 * [message] 是可以直接展示给老人的中文。
 */
class ApiException(
    override val message: String,
    val statusCode: Int? = null,
) : Exception(message) {

    override fun toString(): String = "ApiException($statusCode): $message"
}
