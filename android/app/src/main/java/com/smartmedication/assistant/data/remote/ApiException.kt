package com.smartmedication.assistant.data.remote

/**
 * 接口调用失败时抛出的**唯一**异常类型。
 *
 * 页面层只 catch 这一种：网络不通、超时、HTTP 非 2xx、业务 `success:false`、
 * JSON 解不开、数据结构不对，全部收敛到这里。UI 不需要认识
 * `IOException` / `SerializationException` 这些传输层的脸。
 *
 * [message] 是可以直接展示给老人的中文。
 *
 * [errorCode] 是**机器可读**的失败类别（后端给的 `error_code` 字段）：
 * 页面要按失败原因给不同的出路时靠它 ——
 * 比如「药名对不上」该给「重新拍照」（同一张照片重传永远过不了），
 * 而网络错误该给「重试」。只靠中文消息分不出这两者。
 */
class ApiException(
    override val message: String,
    val statusCode: Int? = null,
    /** 后端给的业务失败类别；null = 没有类别（网络错误、HTTP 错误等）。 */
    val errorCode: String? = null,
) : Exception(message) {

    override fun toString(): String = "ApiException($statusCode): $message"
}

/** 业务失败类别：照片上的药名与计划不一致。 */
const val ERROR_CODE_NAME_MISMATCH = "drug_name_mismatch"
