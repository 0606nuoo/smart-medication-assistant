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
 * 写路径的契约测试。
 *
 * 重点不在"能发出去"，而在**发出去的形状对不对**：
 * 路径、请求体字段名、重复确认的语义——这些错了，后端会静默地做错事。
 */
class ApiClientWriteTest {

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

    private fun enqueue(body: String, code: Int = 200) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
        )
    }

    // ---------- confirm ----------

    @Test
    fun `confirm 提交 plan_id 并解析确认结果`() = runBlocking {
        enqueue("""{"success":true,"message":"确认成功","data":{"plan_id":3,"status":"completed","confirm_time":"2026-10-11 08:00:12"}}""")

        val result = client.confirm(3)

        assertEquals(3, result.planId)
        assertEquals("completed", result.status)
        assertEquals("2026-10-11 08:00:12", result.confirmTime)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/records/confirm", request.path)
        assertEquals("""{"plan_id":3}""", request.body.readUtf8())
    }

    @Test
    fun `重复确认返回既有结果而不是报错`() = runBlocking {
        // 后端对已确认的重复 confirm 返回 success:true + 旧状态（可能是 delayed）
        enqueue("""{"success":true,"message":"今天已经确认过服药","data":{"plan_id":3,"status":"delayed","confirm_time":"2026-10-11 07:00:00"}}""")

        val result = client.confirm(3)

        assertEquals("delayed", result.status)
        assertEquals("2026-10-11 07:00:00", result.confirmTime)
    }

    @Test
    fun `确认不存在的计划时带出后端的业务失败`() {
        enqueue("""{"success":false,"message":"服药计划不存在","data":null}""")

        val error = expectApiException { runBlocking { client.confirm(999) } }

        assertEquals("服药计划不存在", error.message)
        assertEquals(200, error.statusCode)
    }

    // ---------- snooze ----------

    @Test
    fun `snooze 提交 plan_id 与延迟分钟数`() = runBlocking {
        enqueue("""{"success":true,"message":"将在10分钟后再次提醒","data":{"plan_id":3,"next_reminder_time":"2026-10-11 08:10:00"}}""")

        val result = client.snooze(3, 10)

        assertEquals(3, result.planId)
        assertEquals("2026-10-11 08:10:00", result.nextReminderTime)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/records/snooze", request.path)
        assertEquals("""{"plan_id":3,"delay_minutes":10}""", request.body.readUtf8())
    }

    @Test
    fun `已确认过时 snooze 返回业务错误`() {
        enqueue("""{"success":false,"message":"今天已经确认过服药，无需再次提醒","data":null}""")

        val error = expectApiException { runBlocking { client.snooze(3) } }

        assertEquals("今天已经确认过服药，无需再次提醒", error.message)
    }

    // ---------- 计划增删改查 ----------

    @Test
    fun `fetchPlans 解析计划列表`() = runBlocking {
        enqueue(
            """{"success":true,"message":"获取成功","data":[{"plan_id":1,"title":"早间服药","time":"08:00",
               "repeat":{"type":"weekly","days_of_week":[1,3,5],"interval_days":1,
               "start_date":null,"end_date":null}}]}"""
        )

        val plans = client.fetchPlans()

        assertEquals(1, plans.size)
        assertEquals(1, plans[0].planId)
        assertEquals("早间服药", plans[0].title)
        assertEquals("weekly", plans[0].repeat?.type)
        assertEquals(listOf(1, 3, 5), plans[0].repeat?.daysOfWeek)
        assertEquals("/plans", server.takeRequest().path)
    }

    @Test
    fun `老后端不带重复规则时解成 null 而不是每天`() = runBlocking {
        // null = **未知**（后端压根没这个字段），不是「每天」。
        // 把未知当成「每天」→ 恒判漂移 → 每 60 秒推一次 PUT，永远推不完。
        enqueue("""{"success":true,"message":"获取成功","data":[{"plan_id":1,"title":"早间服药","time":"08:00"}]}""")

        val plans = client.fetchPlans()

        assertNull(plans.single().repeat)
    }

    @Test
    fun `fetchPlan 解析计划详情且药物带 note`() = runBlocking {
        enqueue(
            """{"success":true,"message":"获取成功","data":{"plan_id":1,"title":"早间服药","time":"08:00",
               "medicines":[{"medicine_id":1,"name":"A类药物","count":1,"note":"饭后"}],
               "repeat":{"type":"interval","days_of_week":[],"interval_days":2,
               "start_date":"2026-10-05","end_date":null}}}"""
        )

        val plan = client.fetchPlan(1)

        assertEquals(1, plan.planId)
        assertEquals("饭后", plan.medicines[0].note)
        assertEquals("interval", plan.repeat?.type)
        assertEquals(2, plan.repeat?.intervalDays)
        assertEquals("2026-10-05", plan.repeat?.startDate)
        assertEquals("/plans/1", server.takeRequest().path)
    }

    @Test
    fun `createPlan 提交完整计划并返回新 id`() = runBlocking {
        enqueue("""{"success":true,"message":"服药计划创建成功","data":{"plan_id":7}}""")

        val id = client.createPlan(
            title = "晚间服药",
            time = "20:00",
            medicines = listOf(
                MedicineCreateDto(name = "A类药物", count = 1, note = "饭后"),
                MedicineCreateDto(name = "B类药物", count = 2),
            ),
        )

        assertEquals(7, id)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/plans", request.path)
        val body = request.body.readUtf8()
        assertEquals(true, body.contains(""""title":"晚间服药""""))
        assertEquals(true, body.contains(""""time":"20:00""""))
        assertEquals(true, body.contains(""""name":"A类药物""""))
        assertEquals(true, body.contains(""""count":2"""))
        assertEquals(
            """{"type":"daily","days_of_week":[],"interval_days":1,"start_date":null,"end_date":null}""",
            repeatOf(body),
        )
    }

    @Test
    fun `createPlan 的请求体带上重复规则`() = runBlocking {
        enqueue("""{"success":true,"message":"服药计划创建成功","data":{"plan_id":7}}""")

        client.createPlan(
            title = "晚间服药",
            time = "20:00",
            medicines = listOf(MedicineCreateDto(name = "A类药物", count = 1)),
            repeat = RepeatRuleDto(
                type = "weekly",
                daysOfWeek = listOf(1, 3, 5),
                startDate = "2026-10-01",
                endDate = "2026-12-31",
            ),
        )

        val body = server.takeRequest().body.readUtf8()
        assertEquals(
            """{"title":"晚间服药","time":"20:00","medicines":[{"name":"A类药物","count":1}],""" +
                """"repeat":{"type":"weekly","days_of_week":[1,3,5],"interval_days":1,""" +
                """"start_date":"2026-10-01","end_date":"2026-12-31"}}""",
            body,
        )
    }

    @Test
    fun `updatePlan 用 PUT 且带上计划 id`() = runBlocking {
        enqueue("""{"success":true,"message":"服药计划修改成功","data":{"plan_id":7}}""")

        val result = client.updatePlan(
            planId = 7,
            title = "晚间服药",
            time = "20:30",
            medicines = listOf(MedicineCreateDto(name = "A类药物", count = 1)),
        )

        assertEquals(7, result.planId)
        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/plans/7", request.path)
        val body = request.body.readUtf8()
        assertEquals(true, body.contains(""""time":"20:30""""))
        assertEquals(
            """{"type":"daily","days_of_week":[],"interval_days":1,"start_date":null,"end_date":null}""",
            repeatOf(body),
        )
    }

    /**
     * `base_version` 是**多设备护栏**：客户端带上它，服务端发现
     * 版本对不上就拒绝（不覆盖对方的改动）。
     */
    @Test
    fun `updatePlan 带 baseVersion 时请求体里有它`() = runBlocking {
        enqueue("""{"success":true,"message":"服药计划修改成功","data":{"plan_id":7,"version":3}}""")

        val result = client.updatePlan(
            planId = 7,
            title = "晚间服药",
            time = "20:30",
            medicines = listOf(MedicineCreateDto(name = "A类药物", count = 1)),
            baseVersion = 2,
        )

        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains(""""base_version":2"""))
        assertEquals(3, result.version)
    }

    /**
     * 不带 `base_version` → 请求体里**不许**有这个键。
     *
     * ⚠️ 与老后端/老客户端的兼容：没有版本号的场合一律按老规矩来。
     */
    @Test
    fun `updatePlan 不带 baseVersion 时请求体里没有它`() = runBlocking {
        enqueue("""{"success":true,"message":"服药计划修改成功","data":{"plan_id":7}}""")

        client.updatePlan(
            planId = 7,
            title = "晚间服药",
            time = "20:30",
            medicines = listOf(MedicineCreateDto(name = "A类药物", count = 1)),
        )

        val body = server.takeRequest().body.readUtf8()
        assertFalse(body.contains("base_version"))
    }

    @Test
    fun `updatePlan 的请求体带上重复规则`() = runBlocking {
        enqueue("""{"success":true,"message":"服药计划修改成功","data":{"plan_id":7}}""")

        client.updatePlan(
            planId = 7,
            title = "晚间服药",
            time = "20:30",
            medicines = listOf(MedicineCreateDto(name = "A类药物", count = 1)),
            repeat = RepeatRuleDto(
                type = "interval",
                intervalDays = 2,
                startDate = "2026-10-05",
            ),
        )

        val body = server.takeRequest().body.readUtf8()
        assertEquals(
            """{"title":"晚间服药","time":"20:30","medicines":[{"name":"A类药物","count":1}],""" +
                """"repeat":{"type":"interval","days_of_week":[],"interval_days":2,""" +
                """"start_date":"2026-10-05","end_date":null}}""",
            body,
        )
    }

    @Test
    fun `deletePlan 用 DELETE`() = runBlocking {
        enqueue("""{"success":true,"message":"服药计划删除成功","data":{"plan_id":7}}""")

        val id = client.deletePlan(7)

        assertEquals(7, id)
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/plans/7", request.path)
    }

    @Test
    fun `删除不存在的计划时带出后端的业务失败`() {
        enqueue("""{"success":false,"message":"服药计划不存在","data":null}""")

        val error = expectApiException { runBlocking { client.deletePlan(999) } }

        assertEquals("服药计划不存在", error.message)
    }

    @Test
    fun `参数不合法时按 422 报请求参数不正确`() {
        enqueue("""{"detail":[{"type":"greater_than","loc":["body","delay_minutes"]}]}""", code = 422)

        val error = expectApiException { runBlocking { client.snooze(3, 0) } }

        assertEquals("请求参数不正确（422）", error.message)
        assertEquals(422, error.statusCode)
    }

    @Test
    fun `写路径的 data 结构不对时报格式错误`() {
        enqueue("""{"success":true,"message":"ok","data":"不是对象"}""")

        val error = expectApiException { runBlocking { client.confirm(1) } }

        assertEquals("服药记录保存失败，请稍后重试", error.message)
    }

    private fun expectApiException(block: () -> Unit): ApiException {
        try {
            block()
        } catch (e: ApiException) {
            return e
        }
        throw AssertionError("期望抛出 ApiException，但没有")
    }

    /** 从请求体里抠出 `repeat` 那一段（逐字节比）。 */
    private fun repeatOf(body: String): String {
        val start = body.indexOf(""""repeat":""")
        assertTrue("请求体里得有 repeat：$body", start >= 0)
        val from = body.indexOf('{', start)
        var depth = 0
        for (index in from until body.length) {
            when (body[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return body.substring(from, index + 1)
                }
            }
        }
        throw AssertionError("repeat 那一段没闭合：$body")
    }
}
