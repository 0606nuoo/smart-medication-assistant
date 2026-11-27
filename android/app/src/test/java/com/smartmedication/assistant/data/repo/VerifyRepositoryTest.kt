package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.data.media.CompressedImage
import com.smartmedication.assistant.data.media.MedicinePhotoStore
import com.smartmedication.assistant.data.remote.ApiClient
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 拍照核对的仓库层。
 *
 * 这里钉住两件容易翻车的事：
 * - 计划快照里的外观描述**没填时是空字符串**，绝不是 null（null 会让后端校验失败）；
 * - 响应要映射成领域模型，界面不碰 DTO。
 */
class VerifyRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var api: ApiClient
    private lateinit var repository: VerifyRepository
    private lateinit var photoDir: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = ApiClient(baseUrl = server.url("").toString().trimEnd('/'))
        // 计划查找用函数注入：仓库层单测不用起一个真的 PlanRepository（它要 Android Context）。
        // 参考照片仓库用临时目录：它只要一个 filesDir，不用 Android Context。
        photoDir = Files.createTempDirectory("sma-photos").toFile()
        repository = VerifyRepository(
            api = api,
            photoStore = MedicinePhotoStore(photoDir),
            planProvider = { localId -> plans[localId] },
        )
    }

    @After
    fun tearDown() {
        api.close()
        server.shutdown()
    }

    private val plan = LocalPlan(
        localId = 1L,
        title = "晚间服药",
        time = "20:00",
        medicines = listOf(
            LocalMedicine(
                name = "阿司匹林肠溶片",
                count = 1,
                note = "饭后",
                appearance = "白色圆形片",
            ),
        ),
        remoteId = 7,
    )

    private val planWithoutAppearance = LocalPlan(
        localId = 2L,
        title = "晚间服药",
        time = "20:00",
        medicines = listOf(
            LocalMedicine(name = "维生素C片", count = 2, note = null, appearance = null),
        ),
        remoteId = null,
    )

    private val plans = mapOf(1L to plan)

    private val image = CompressedImage(
        bytes = byteArrayOf(1, 2, 3),
        mimeType = "image/jpeg",
        width = 1280,
        height = 960,
    )

    @Test
    fun `计划快照 JSON 带上了标题时间与药物`() = runBlocking {
        val json = repository.planJson(plan)

        val parsed = Json.parseToJsonElement(json).jsonObject
        assertEquals("晚间服药", parsed["title"]?.jsonPrimitive?.content)
        assertEquals("20:00", parsed["time"]?.jsonPrimitive?.content)

        val medicine = parsed["medicines"]?.jsonArray?.first()?.jsonObject
        assertEquals("阿司匹林肠溶片", medicine?.get("name")?.jsonPrimitive?.content)
        assertEquals(1, medicine?.get("count")?.jsonPrimitive?.int)
        assertEquals("白色圆形片", medicine?.get("appearance")?.jsonPrimitive?.content)
    }

    @Test
    fun `没填外观描述时发的是空字符串而不是 null`() = runBlocking {
        val json = repository.planJson(planWithoutAppearance)

        assertTrue("必须显式带上 appearance 字段：$json", json.contains("\"appearance\":\"\""))
        assertFalse("绝不能发 null 过去：$json", json.contains("null"))

        val medicine = Json.parseToJsonElement(json).jsonObject["medicines"]
            ?.jsonArray?.first()?.jsonObject
        assertEquals("", medicine?.get("appearance")?.jsonPrimitive?.content)
    }

    @Test
    fun `计划不在时快照是空`() = runBlocking {
        assertNull(repository.planJson(999L))
    }

    @Test
    fun `核对结果映射成领域模型`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {"success":true,"message":"核对完成","data":{
                      "matched":false,
                      "detected":[{"name":"unknown","count":1,"confidence":0.52,
                                   "source":null,"appearance":null,"matched_name":null}],
                      "differences":[{"name":"维生素C片","expected":2,"detected":1,
                                      "reason":"count_mismatch"}],
                      "result_message":"存在无法可靠识别的药片，请人工确认。",
                      "needs_manual_confirmation":true,
                      "plan_source":"plan_json"}}
                    """.trimIndent()
                )
        )

        val result = repository.verify(plan, image)

        assertFalse(result.matched)
        assertTrue(result.needsManualConfirmation)
        assertEquals("存在无法可靠识别的药片，请人工确认。", result.resultMessage)

        val detected = result.detected.single()
        assertEquals("unknown", detected.name)
        assertEquals(1, detected.count)
        assertEquals(0.52, detected.confidence, 0.0001)
        assertNull(detected.source)
        assertNull(detected.matchedName)

        val difference = result.differences.single()
        assertEquals("维生素C片", difference.name)
        assertEquals(2, difference.expected)
        assertEquals(1, difference.detected)
        assertEquals("count_mismatch", difference.reason)
    }

    @Test
    fun `上传时把计划快照和远端 id 一起发过去`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {"success":true,"message":"核对完成","data":{
                      "matched":true,"detected":[],"differences":[],
                      "result_message":"检测结果与当前服药计划一致",
                      "needs_manual_confirmation":false,"plan_source":"plan_json"}}
                    """.trimIndent()
                )
        )

        repository.verify(plan, image)

        val request = server.takeRequest()
        val body = request.body.readUtf8()
        assertTrue("带上计划快照", body.contains("name=\"plan_json\""))
        assertTrue("带上远端 id", body.contains("name=\"plan_id\""))
    }
}
