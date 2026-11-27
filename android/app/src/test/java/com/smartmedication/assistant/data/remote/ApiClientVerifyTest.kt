package com.smartmedication.assistant.data.remote

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 拍照核对的契约测试。
 *
 * 重点是**发出去的形状**：multipart 的字段名、照片、计划快照、plan_id 有没有传。
 * 形状错了后端不会报错，只会回一句"没拍到"——老人根本看不出哪里错了。
 */
class ApiClientVerifyTest {

    private lateinit var server: MockWebServer
    private lateinit var client: ApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = ApiClient(baseUrl = server.url("").toString().trimEnd('/'))
    }

    @After
    fun tearDown() {
        client.close()
        server.shutdown()
    }

    private fun enqueue(body: String, code: Int = 200, contentType: String = "application/json") {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", contentType)
                .setBody(body)
        )
    }

    private fun expectApiException(block: () -> Unit): ApiException {
        try {
            block()
        } catch (e: ApiException) {
            return e
        }
        throw AssertionError("期望抛出 ApiException，但没有")
    }

    // ---------- 成功路径 ----------

    @Test
    fun `上传照片并解析核对结果`() = runBlocking {
        enqueue(
            """
            {"success":true,"message":"核对完成","data":{
              "matched":false,
              "detected":[{"name":"阿司匹林肠溶片","count":1,"confidence":0.96,
                           "source":"package","appearance":null,
                           "matched_name":"阿司匹林肠溶片"}],
              "differences":[{"name":"维生素C片","expected":2,"detected":1,
                              "reason":"count_mismatch"}],
              "result_message":"维生素C片数量与计划不一致，请重新核对",
              "needs_manual_confirmation":false,
              "plan_source":"plan_json"}}
            """.trimIndent()
        )

        val result = client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON)

        assertFalse(result.matched)
        assertEquals(1, result.detected.size)
        val detected = result.detected.single()
        assertEquals("阿司匹林肠溶片", detected.name)
        assertEquals(1, detected.count)
        assertEquals(0.96, detected.confidence, 0.0001)
        assertEquals("package", detected.source)
        assertNull(detected.appearance)
        assertEquals("阿司匹林肠溶片", detected.matchedName)

        assertEquals(1, result.differences.size)
        val difference = result.differences.single()
        assertEquals("维生素C片", difference.name)
        assertEquals(2, difference.expected)
        assertEquals(1, difference.detected)
        assertEquals("count_mismatch", difference.reason)

        assertEquals("维生素C片数量与计划不一致，请重新核对", result.resultMessage)
        assertFalse(result.needsManualConfirmation)
        assertEquals("plan_json", result.planSource)
    }

    @Test
    fun `低置信度的结果也要解出来`() = runBlocking {
        enqueue(
            """
            {"success":true,"message":"核对完成","data":{
              "matched":false,
              "detected":[{"name":"unknown","count":1,"confidence":0.52,
                           "source":null,"appearance":null,"matched_name":null}],
              "differences":[],
              "result_message":"存在无法可靠识别的药片，请人工确认。",
              "needs_manual_confirmation":true,
              "plan_source":"plan_json"}}
            """.trimIndent()
        )

        val result = client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON)

        assertFalse(result.matched)
        assertTrue(result.needsManualConfirmation)
        assertEquals("unknown", result.detected.single().name)
        assertNull(result.detected.single().matchedName)
        assertEquals("存在无法可靠识别的药片，请人工确认。", result.resultMessage)
    }

    // ---------- 请求的形状 ----------

    @Test
    fun `请求是 multipart 且带上了照片与计划快照`() = runBlocking {
        enqueue(SUCCESS_BODY)

        client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/verify-image", request.path)
        val contentType = request.getHeader("Content-Type")
        assertTrue("必须是 multipart：$contentType", contentType!!.startsWith("multipart/form-data; boundary="))

        val body = request.body.readUtf8()
        assertTrue("要有 image 这个 part", body.contains("name=\"image\""))
        assertTrue("照片要有文件名", body.contains("filename=\"medication.jpg\""))
        assertTrue("照片内容要在", body.contains("FAKE-JPEG-BYTES"))
        assertTrue("要有 plan_json 这个 part", body.contains("name=\"plan_json\""))
        assertTrue("计划快照原文要在", body.contains(PLAN_JSON))
    }

    @Test
    fun `没传 plan_id 时请求体里就不该有这个 part`() = runBlocking {
        enqueue(SUCCESS_BODY)

        client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON)

        val body = server.takeRequest().body.readUtf8()
        assertFalse("没有远端 id 就不该发空字段", body.contains("name=\"plan_id\""))
    }

    @Test
    fun `传了 plan_id 时要带上`() = runBlocking {
        enqueue(SUCCESS_BODY)

        client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON, planId = 7)

        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("name=\"plan_id\""))
        assertTrue(body.contains("7"))
    }

    @Test
    fun `参考照片的 part 名带下标`() = runBlocking {
        enqueue(SUCCESS_BODY)

        client.verifyImage(
            imageBytes = IMAGE_BYTES,
            planJson = PLAN_JSON,
            references = listOf(REFERENCE_0, REFERENCE_1),
        )

        val body = server.takeRequest().body.readUtf8()
        // part 名必须带下标，与 plan_json.medicines[i] 一一对应。
        assertTrue("要有 reference_0 这个 part", body.contains("name=\"reference_0\""))
        assertTrue("要有 reference_1 这个 part", body.contains("name=\"reference_1\""))
    }

    @Test
    fun `没有参考照片的那味药不发那个 part`() = runBlocking {
        // 后端就是靠「没有 reference_<i> 这个 part」知道那味药没有参考照片的。
        enqueue(SUCCESS_BODY)

        client.verifyImage(
            imageBytes = IMAGE_BYTES,
            planJson = PLAN_JSON,
            references = listOf(null, REFERENCE_1),
        )

        val body = server.takeRequest().body.readUtf8()
        assertFalse(
            "第 0 味药没有参考照片就不该发 reference_0",
            body.contains("name=\"reference_0\""),
        )
        assertTrue("第 1 味药有参考照片，仍要发 reference_1", body.contains("name=\"reference_1\""))
    }

    @Test
    fun `identifyMedicine 的 part 名是 image`() = runBlocking {
        enqueue(IDENTIFY_SUCCESS_BODY)

        val result = client.identifyMedicine(imageBytes = IMAGE_BYTES)

        assertEquals("阿司匹林肠溶片", result.name)
        assertEquals("白色圆形片", result.appearance)
        assertEquals("铝塑板包装", result.description)
        assertEquals(1, result.count)
        assertEquals(0.96, result.confidence, 0.0001)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/ai/identify", request.path)
        val body = request.body.readUtf8()
        assertTrue("part 名是 image", body.contains("name=\"image\""))
        assertTrue("照片内容要在", body.contains("FAKE-JPEG-BYTES"))
    }

    @Test
    fun `confirm 带上 verified`() = runBlocking {
        enqueue("""{"success":true,"message":"确认成功","data":{"plan_id":3,"status":"completed"}}""")

        client.confirm(3, verified = true)

        val body = server.takeRequest().body.readUtf8()
        assertTrue("请求体要带 verified：$body", body.contains("\"verified\":true"))
    }

    // ---------- 失败路径 ----------

    @Test
    fun `后端的业务失败原样带出来`() {
        enqueue("""{"success":false,"message":"AI 识别服务未配置","data":null}""")

        val error = expectApiException {
            runBlocking { client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON) }
        }

        assertEquals("AI 识别服务未配置", error.message)
    }

    @Test
    fun `参数校验失败是 422`() {
        enqueue("""{"detail":[{"loc":["body"],"msg":"字段缺失"}]}""", code = 422)

        val error = expectApiException {
            runBlocking { client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON) }
        }

        assertEquals("请求参数不正确（422）", error.message)
        assertEquals(422, error.statusCode)
    }

    @Test
    fun `路径不存在是 404`() {
        enqueue("""{"detail":"Not Found"}""", code = 404)

        val error = expectApiException {
            runBlocking { client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON) }
        }

        assertEquals("找不到该服务地址，请检查服务是否已启动（404）", error.message)
    }

    @Test
    fun `服务器出错且返回的不是 JSON`() {
        enqueue("<html>服务器炸了</html>", code = 500, contentType = "text/html")

        val error = expectApiException {
            runBlocking { client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON) }
        }

        assertEquals("服务器暂时不可用，请稍后重试（500）", error.message)
    }

    @Test
    fun `返回的不是 JSON`() {
        enqueue("这不是 JSON")

        val error = expectApiException {
            runBlocking { client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON) }
        }

        assertEquals("服务器返回的内容无法解析（200）", error.message)
    }

    @Test
    fun `data 的结构不对时收敛成数据格式不正确`() {
        enqueue("""{"success":true,"message":"核对完成","data":{"matched":"是"}}""")

        val error = expectApiException {
            runBlocking { client.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON) }
        }

        assertEquals("识别结果数据格式不正确，请稍后重试", error.message)
    }

    @Test
    fun `连不上服务器时收敛成网络错误`() {
        val unreachable = ApiClient(baseUrl = "http://127.0.0.1:1")

        val error = expectApiException {
            runBlocking { unreachable.verifyImage(imageBytes = IMAGE_BYTES, planJson = PLAN_JSON) }
        }

        assertEquals("网络连接失败，请检查网络后重试", error.message)
        assertNull(error.statusCode)
        unreachable.close()
    }

    companion object {
        /** 假图片字节：只要在请求体里能看见就行。 */
        private val IMAGE_BYTES = "FAKE-JPEG-BYTES".toByteArray()

        /** 假参考照片字节。 */
        private val REFERENCE_0 = "FAKE-REF-0".toByteArray()
        private val REFERENCE_1 = "FAKE-REF-1".toByteArray()

        private const val PLAN_JSON =
            """{"title":"晚间服药","time":"20:00","medicines":[{"name":"阿司匹林肠溶片","count":1,"appearance":"白色圆形片"}]}"""

        private const val SUCCESS_BODY =
            """{"success":true,"message":"核对完成","data":{"matched":true,"detected":[],"differences":[],"result_message":"检测结果与当前服药计划一致","needs_manual_confirmation":false,"plan_source":"plan_json"}}"""

        private const val IDENTIFY_SUCCESS_BODY =
            """{"success":true,"message":"识别完成","data":{"name":"阿司匹林肠溶片","appearance":"白色圆形片","description":"铝塑板包装","count":1,"confidence":0.96}}"""
    }
}
