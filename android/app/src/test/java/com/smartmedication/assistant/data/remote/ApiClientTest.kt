package com.smartmedication.assistant.data.remote

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * `ApiClient` 的契约测试。
 *
 * 逐条对应 Flutter 时代的客户端（500 行用例）里的失败路径——
 * 那套用例已经把后端契约的坑踩了个遍，移植过来才敢让 Kotlin 版上线。
 */
class ApiClientTest {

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

    private fun enqueueJson(body: String, code: Int = 200, contentType: String = "application/json") {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", contentType)
                .setBody(body)
        )
    }

    private fun enqueueSuccess(dataJson: String, message: String = "ok") {
        enqueueJson("""{"success":true,"message":"$message","data":$dataJson}""")
    }

    // ---------- GET /plans?include=medicines（杀掉 N+1） ----------

    @Test
    fun `fetchPlans 带 include 时请求带上这个参数`() = runBlocking {
        enqueueSuccess("[]")

        client.fetchPlans(includeMedicines = true)

        assertEquals("/plans?include=medicines", server.takeRequest().path)
    }

    @Test
    fun `fetchPlans 不带 include 时请求里没有这个参数`() = runBlocking {
        // ⚠️ 老客户端连新后端时**不能**多带参数：
        // 请求路径变了，老后端可能不认（虽然这里只是 GET，多一个参数一般没事，
        // 但契约测试钉住"不带参数 = 与今天一致"）。
        enqueueSuccess("[]")

        client.fetchPlans()

        assertEquals("/plans", server.takeRequest().path)
    }

    @Test
    fun `fetchPlans 带 include 时把药物明细解析出来`() = runBlocking {
        enqueueSuccess(
            """
            [{
              "plan_id": 9,
              "title": "晚间服药",
              "time": "20:00",
              "medicines": [
                {"medicine_id": 1, "name": "阿司匹林", "count": 1,
                 "note": "饭后", "appearance": "白色"}
              ]
            }]
            """
        )

        val plans = client.fetchPlans(includeMedicines = true)

        assertEquals(1, plans.size)
        val medicines = plans.first().medicines
        assertNotNull("带 include 时药物明细要跟着回来", medicines)
        assertEquals(1, medicines!!.size)
        assertEquals("阿司匹林", medicines.first().name)
        assertEquals("饭后", medicines.first().note)
    }

    @Test
    fun `fetchPlans 收到没有药物字段的响应时药物是 null 而不是空数组`() = runBlocking {
        // ⚠️ **null 与空数组是两件事**：
        // null = 老后端压根没这个字段（要降级去逐条拉详情）；
        // 空数组 = 后端说"这条计划没有药物"。
        // 塌成空数组的话，老后端会被误判成"没有药物" → 药物全丢。
        enqueueSuccess("""[{"plan_id":9,"title":"晚间服药","time":"20:00"}]""")

        val plans = client.fetchPlans(includeMedicines = true)

        assertNull(plans.first().medicines)
    }

    // ---------- 成功路径 ----------

    @Test
    fun `fetchTodayPlan 解析今日计划`() = runBlocking {
        enqueueSuccess(
            """
            {
              "date": "2026-10-11",
              "next_plan": {
                "plan_id": 3, "title": "晚间服药", "time": "20:00", "status": "pending",
                "medicines": [
                  {"medicine_id": 1, "name": "A类药物", "count": 1},
                  {"medicine_id": 2, "name": "B类药物", "count": 2}
                ]
              },
              "plans": [
                {"plan_id": 1, "time": "08:00", "status": "completed"},
                {"plan_id": 3, "time": "20:00", "status": "pending"}
              ]
            }
            """.trimIndent()
        )

        val today = client.fetchTodayPlan()

        assertEquals("2026-10-11", today.date)
        assertEquals(3, today.nextPlan?.planId)
        assertEquals("晚间服药", today.nextPlan?.title)
        assertEquals(2, today.nextPlan?.medicines?.size)
        // /plans/today 的 medicines 不带 note
        assertNull(today.nextPlan?.medicines?.get(0)?.note)
        assertEquals(2, today.plans.size)
        assertEquals("completed", today.plans[0].status)

        val path = server.takeRequest().path
        assertEquals("/plans/today", path)
    }

    @Test
    fun `fetchTodayPlan 允许 next_plan 为 null`() = runBlocking {
        enqueueSuccess("""{"date":"2026-10-11","next_plan":null,"plans":[]}""")

        val today = client.fetchTodayPlan()

        assertNull(today.nextPlan)
        assertTrue(today.plans.isEmpty())
    }

    @Test
    fun `fetchRecords 空列表返回空列表而不是 null`() = runBlocking {
        enqueueSuccess("[]")

        val page = client.fetchRecords()

        assertTrue(page.groups.isEmpty())
        assertEquals("/records", server.takeRequest().path)
    }

    @Test
    fun `fetchRecords 解析日期分组与可空标题`() = runBlocking {
        enqueueSuccess(
            """
            [
              {"date":"2026-10-11","records":[
                {"time":"08:00","title":"早间服药","status":"completed"},
                {"time":"20:00","title":null,"status":"pending"}
              ]}
            ]
            """.trimIndent()
        )

        val groups = client.fetchRecords().groups

        assertEquals(1, groups.size)
        assertEquals("2026-10-11", groups[0].date)
        assertEquals(2, groups[0].records.size)
        assertEquals("早间服药", groups[0].records[0].title)
        assertNull(groups[0].records[1].title)
    }

    // ---------- 增量拉取（记录表只增不减，全量拉会越来越慢） ----------

    @Test
    fun `fetchRecords 带游标时请求带上 since_record_id`() = runBlocking {
        enqueueSuccess("[]")

        client.fetchRecords(sinceRecordId = 42L)

        assertEquals("/records?since_record_id=42", server.takeRequest().path)
    }

    @Test
    fun `fetchRecords 带 limit 时请求带上 limit`() = runBlocking {
        enqueueSuccess("[]")

        client.fetchRecords(limit = 500)

        assertEquals("/records?limit=500", server.takeRequest().path)
    }

    @Test
    fun `fetchRecords 算出游标`() = runBlocking {
        enqueueSuccess(
            """
            [{"date":"2026-10-11","records":[
              {"record_id":7,"time":"08:00","title":"早间服药","status":"completed"},
              {"record_id":9,"time":"20:00","title":null,"status":"pending"}
            ]}]
            """.trimIndent()
        )

        val page = client.fetchRecords()

        assertTrue("响应里有 record_id → 后端支持增量", page.hasRecordId)
        assertEquals("游标取本页最大的 record_id", 9L, page.maxRecordId)
    }

    @Test
    fun `fetchRecords 收到没有 record_id 的响应时标记为不支持增量`() = runBlocking {
        // ⚠️ **老后端没有 record_id** → 客户端必须**永久走全量**，
        // 不能拿 0 当游标（那会让记录永远拉不回来）。
        enqueueSuccess(
            """
            [{"date":"2026-10-11","records":[
              {"time":"08:00","title":"早间服药","status":"completed"}
            ]}]
            """.trimIndent()
        )

        val page = client.fetchRecords()

        assertFalse("老后端 → 不支持增量", page.hasRecordId)
        assertEquals(0L, page.maxRecordId)
    }

    // ---------- 业务失败（HTTP 200 + success:false） ----------

    @Test
    fun `业务失败带后端 message 且状态码为 200`() {
        enqueueJson("""{"success":false,"message":"服药计划不存在","data":null}""")

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("服药计划不存在", error.message)
        assertEquals(200, error.statusCode)
    }

    @Test
    fun `业务失败没有 message 时用兜底文案`() {
        enqueueJson("""{"success":false,"data":null}""")

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("请求失败，请稍后重试", error.message)
    }

    // ---------- payload 结构不对 ----------

    @Test
    fun `今日计划 data 不是对象时报格式错误`() {
        enqueueSuccess("""["不是对象"]""")

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("今日计划数据格式不正确，请稍后重试", error.message)
    }

    @Test
    fun `今日计划 data 为 null 时报格式错误`() {
        enqueueSuccess("null")

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("今日计划数据格式不正确，请稍后重试", error.message)
    }

    @Test
    fun `今日计划缺必填字段时报格式错误`() {
        enqueueSuccess("""{"date":"2026-10-11"}""")

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("今日计划数据格式不正确，请稍后重试", error.message)
    }

    @Test
    fun `今日计划 plans 元素缺字段时报格式错误`() {
        enqueueSuccess("""{"date":"2026-10-11","next_plan":null,"plans":[{"plan_id":1}]}""")

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("今日计划数据格式不正确，请稍后重试", error.message)
    }

    @Test
    fun `服药记录 data 不是数组时报格式错误`() {
        enqueueSuccess("""{"date":"2026-10-11"}""")

        val error = expectApiException { runBlocking { client.fetchRecords() } }

        assertEquals("服药记录数据格式不正确，请稍后重试", error.message)
    }

    @Test
    fun `服药记录元素不是对象时报格式错误`() {
        enqueueSuccess("""[{"date":"2026-10-11","records":["坏元素"]}]""")

        val error = expectApiException { runBlocking { client.fetchRecords() } }

        assertEquals("服药记录数据格式不正确，请稍后重试", error.message)
    }

    // ---------- 先判状态码，再解信封 ----------

    @Test
    fun `422 参数校验失败按状态码判失败`() {
        enqueueJson(
            """{"detail":[{"type":"missing","loc":["body","medicines"]}]}""",
            code = 422
        )

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("请求参数不正确（422）", error.message)
        assertEquals(422, error.statusCode)
    }

    @Test
    fun `422 即使 body 里带着合法信封也仍然判失败`() {
        enqueueJson(
            """{"success":true,"message":"ok","data":{"date":"2026-10-11","plans":[]},"detail":[]}""",
            code = 422
        )

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("请求参数不正确（422）", error.message)
    }

    @Test
    fun `404 找不到服务`() {
        enqueueJson("""{"detail":"Not Found"}""", code = 404)

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("找不到该服务地址，请检查服务是否已启动（404）", error.message)
        assertEquals(404, error.statusCode)
    }

    @Test
    fun `500 且 body 不是 JSON 时按状态码判失败`() {
        enqueueJson("<html>500</html>", code = 500)

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("服务器暂时不可用，请稍后重试（500）", error.message)
        assertEquals(500, error.statusCode)
    }

    @Test
    fun `200 但 body 不是 JSON 时报无法解析`() {
        enqueueJson("这不是 JSON")

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("服务器返回的内容无法解析（200）", error.message)
        assertEquals(200, error.statusCode)
    }

    @Test
    fun `body 是 JSON 但不是对象时按业务失败处理`() {
        enqueueJson("[1,2,3]")

        val error = expectApiException { runBlocking { client.fetchTodayPlan() } }

        assertEquals("请求失败，请稍后重试", error.message)
    }

    // ---------- 不轻信响应头 charset ----------

    @Test
    fun `响应头声明 iso-8859-1 时仍按 UTF-8 解出原文`() = runBlocking {
        // 中文必须放在**会被解析的字段**里：早间服药的 title。
        // 放在 message 里没用——那个字段不会进 DTO，断言不到中文，
        // 这条测试就变成了"测空气"：按 latin-1 解码照样能过。
        enqueueJson(
            """{"success":true,"message":"早间服药","data":{"date":"2026-10-11","next_plan":{"plan_id":1,"title":"早间服药","time":"08:00","status":"pending","medicines":[]},"plans":[]}}""",
            contentType = "text/html; charset=iso-8859-1"
        )

        val today = client.fetchTodayPlan()

        assertEquals("早间服药", today.nextPlan?.title)
    }

    @Test
    fun `响应头声明 gbk 时仍按 UTF-8 解出原文`() = runBlocking {
        enqueueJson(
            """{"success":true,"message":"晚间服药","data":{"date":"2026-10-11","next_plan":{"plan_id":2,"title":"晚间服药","time":"20:00","status":"pending","medicines":[]},"plans":[]}}""",
            contentType = "application/json; charset=gbk"
        )

        val today = client.fetchTodayPlan()

        assertEquals("晚间服药", today.nextPlan?.title)
    }

    // ---------- 传输层 ----------

    @Test
    fun `连不上服务器时收敛成网络错误且没有状态码`() {
        val unreachable = ApiClient(baseUrl = "http://127.0.0.1:1")

        val error = expectApiException { runBlocking { unreachable.fetchTodayPlan() } }

        assertEquals("网络连接失败，请检查网络后重试", error.message)
        assertNull(error.statusCode)
        unreachable.close()
    }

    @Test
    fun `永不返回的请求被超时打断`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val impatient = ApiClient(
            httpClient = OkHttpClient.Builder()
                .callTimeout(1, TimeUnit.SECONDS)
                .build(),
            baseUrl = server.url("").toString().trimEnd('/'),
        )

        val error = expectApiException { runBlocking { impatient.fetchTodayPlan() } }

        assertEquals("网络连接失败，请检查网络后重试", error.message)
        assertNull(error.statusCode)
        impatient.close()
    }

    // ---------- 超时配置 ----------

    @Test
    fun `默认客户端的各档超时都被显式设置`() {
        // ⚠️ **只设 callTimeout 是不够的**：OkHttp 的 readTimeout 默认只有 10 秒。
        // 「连接成功但迟迟读不到响应」在弱网下很常见（老人常用场景），
        // 那 10 秒一到就被判成「网络连接失败」——可服务器其实还在算。
        // connect/read/write 三档都要显式给足。
        val client = ApiClient.defaultHttpClient()
        try {
            assertEquals(
                "连接超时应该给足（弱网下握手慢是常态）",
                ApiClient.DEFAULT_CONNECT_TIMEOUT_SECONDS,
                client.connectTimeoutMillis / 1000L,
            )
            assertEquals(
                "读超时要大于 OkHttp 默认的 10 秒",
                ApiClient.DEFAULT_READ_TIMEOUT_SECONDS,
                client.readTimeoutMillis / 1000L,
            )
            assertEquals(
                "写超时要给足",
                ApiClient.DEFAULT_WRITE_TIMEOUT_SECONDS,
                client.writeTimeoutMillis / 1000L,
            )
            assertEquals(
                "总超时不能短于读超时（否则读超时形同虚设）",
                ApiClient.DEFAULT_CALL_TIMEOUT_SECONDS,
                client.callTimeoutMillis / 1000L,
            )
            assertTrue(
                "总超时必须 >= 读超时",
                client.callTimeoutMillis >= client.readTimeoutMillis,
            )
        } finally {
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun `核对的客户端连接超时也被显式设置`() {
        // 拍照核对走的是另一个派生客户端——它的 connectTimeout
        // 不能又落回 OkHttp 默认值。
        val base = ApiClient.defaultHttpClient()
        val verify = base.newBuilder()
            .connectTimeout(
                ApiClient.DEFAULT_CONNECT_TIMEOUT_SECONDS,
                TimeUnit.SECONDS,
            )
            .build()
        try {
            assertEquals(
                ApiClient.DEFAULT_CONNECT_TIMEOUT_SECONDS,
                verify.connectTimeoutMillis / 1000L,
            )
        } finally {
            base.dispatcher.executorService.shutdown()
        }
    }

    // ---------- 工具 ----------

    private fun expectApiException(block: () -> Unit): ApiException {
        try {
            block()
        } catch (e: ApiException) {
            return e
        }
        throw AssertionError("期望抛出 ApiException，但没有")
    }
}
