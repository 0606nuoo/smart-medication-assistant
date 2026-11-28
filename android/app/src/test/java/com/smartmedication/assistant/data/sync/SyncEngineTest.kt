package com.smartmedication.assistant.data.sync

import com.smartmedication.assistant.data.local.LocalDb
import com.smartmedication.assistant.data.local.LocalDbGateway
import com.smartmedication.assistant.data.local.LocalMedicineEntity
import com.smartmedication.assistant.data.local.LocalPlanEntity
import com.smartmedication.assistant.data.local.LocalRecordEntity
import com.smartmedication.assistant.data.remote.ApiClient
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.RecordSyncState
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * 同步引擎的整轮同步测试。
 *
 * 引擎是**唯一**需要被整轮跑起来的编排层，它身上挂着三条不许破的规矩：
 *
 * 1. **先推计划、再推记录**——后端按 `plan_id` 认计划，计划没同步上去就传记录，
 *    只会得到「服药计划不存在」。
 * 2. **一项失败不能拖死整轮**——一条计划推失败了，后面的计划照样要推。
 * 3. **远端已经没了的，就地收敛**——本地是权威，改成"重建"，而不是永远 PUT 一个
 *    已经死掉的 id。
 *
 * 这三条以前**一个用例都没有**：`Reconciler` 与 `LocalMerge` 是纯函数，被测了；
 * 编排它们的引擎没有。纯函数对了、顺序错了，一样是坏的。
 */
class SyncEngineTest {

    private lateinit var server: MockWebServer
    private lateinit var client: ApiClient
    private lateinit var local: FakeLocalDb
    private var plansChangedCalls = 0

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = ApiClient(baseUrl = server.url("").toString().trimEnd('/'))
        local = FakeLocalDb()
        plansChangedCalls = 0
    }

    @After
    fun tearDown() {
        client.close()
        server.shutdown()
    }

    // ---------- 工具 ----------

    private fun enqueueJson(body: String, code: Int = 200) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
        )
    }

    private fun enqueueSuccess(dataJson: String, message: String = "ok") {
        enqueueJson("""{"success":true,"message":"$message","data":$dataJson}""")
    }

    /** 业务失败：HTTP 200 + success:false。 */
    private fun enqueueBusinessFailure(message: String) {
        enqueueJson("""{"success":false,"message":"$message","data":null}""")
    }

    private fun newEngine() = SyncEngine(
        api = client,
        local = local,
        scope = CoroutineScope(Dispatchers.Unconfined + kotlinx.coroutines.Job()),
        onPlansChanged = { plansChangedCalls++ },
    )

    private fun pendingPlan(localId: Long, title: String, time: String) = LocalPlanEntity(
        localId = localId,
        remoteId = null,
        title = title,
        time = time,
        medicines = listOf(LocalMedicineEntity(name = "阿司匹林", count = 1)),
        syncState = PlanSyncState.PENDING_CREATE,
        updatedAt = 1L,
    )

    /** 每周指定的星期（ISO 编号：1 = 周一 … 7 = 周日）。 */
    private fun weekly(vararg days: Int) = RepeatRule(
        type = RepeatType.WEEKLY,
        daysOfWeek = days.toSet(),
    )

    private fun pendingRecord(localId: Long, planLocalId: Long, title: String) =
        LocalRecordEntity(
            localId = localId,
            planLocalId = planLocalId,
            remotePlanId = null,
            titleSnapshot = title,
            date = "2026-11-27",
            time = "08:00",
            status = DoseStatus.COMPLETED,
            syncState = RecordSyncState.PENDING_UPLOAD,
            op = RecordOp.CONFIRM,
        )

    private fun allRequests(): List<RecordedRequest> {
        val requests = mutableListOf<RecordedRequest>()
        while (true) {
            val next = server.takeRequest(1, TimeUnit.MILLISECONDS) ?: break
            requests += next
        }
        return requests
    }

    /** 请求的「方法 + 路径」——`GET /plans` 与 `POST /plans` 路径相同，得一起看。 */
    private fun allCalls(): List<String> =
        allRequests().map { "${it.method} ${it.path.orEmpty()}" }

    // ---------- 用例 ----------

    @Test
    fun `先推计划 再推记录`() = runTest {
        local.db = LocalDb(
            schemaVersion = LocalDb.SCHEMA_VERSION,
            plans = listOf(pendingPlan(1L, "早间服药", "08:00")),
            records = listOf(pendingRecord(10L, 1L, "早间服药")),
            nextLocalId = 11L,
        )

        enqueueSuccess("[]")                          // GET /plans
        enqueueSuccess("""{"plan_id":5}""")            // POST /plans
        enqueueSuccess("[]")                          // GET /records
        enqueueSuccess("""{"plan_id":5,"status":"completed","confirm_time":"2026-11-27 08:05:00"}""")

        val result = newEngine().syncOnce()

        assertNull(result.error)
        assertEquals(1, result.pushedPlans)

        val calls = allCalls()
        val planIndex = calls.indexOfFirst { it == "POST /plans" }
        val confirmIndex = calls.indexOfFirst { it == "POST /records/confirm" }
        assertTrue("应该推了记录，实际请求：$calls", confirmIndex >= 0)
        assertTrue(
            "计划必须先于记录推上去，实际请求：$calls",
            planIndex in 0 until confirmIndex,
        )

        // 计划拿到了远端 id，状态变成已同步。
        val plan = local.db.plans.single()
        assertEquals(5, plan.remoteId)
        assertEquals(PlanSyncState.SYNCED, plan.syncState)
        // 记录也推上去了。
        assertEquals(RecordSyncState.SYNCED, local.db.records.single().syncState)
    }

    @Test
    fun `计划还没同步上去时 记录不许发`() = runTest {
        // 后端按 plan_id 认计划。计划没拿到 remoteId 就发记录，
        // 只会得到「服药计划不存在」——那条记录就会永远卡在待上传。
        local.db = LocalDb(
            plans = listOf(pendingPlan(1L, "早间服药", "08:00")),
            records = listOf(pendingRecord(10L, 1L, "早间服药")),
            nextLocalId = 11L,
        )

        enqueueSuccess("[]")            // GET /plans
        enqueueJson("boom", code = 500) // POST /plans 失败
        enqueueSuccess("[]")            // GET /records

        val result = newEngine().syncOnce()

        assertNotNull("计划没推上去，这一轮该是失败的", result.error)
        val calls = allCalls()
        assertTrue(
            "记录不该被推上去，实际请求：$calls",
            calls.none { it.startsWith("POST /records/confirm") },
        )
        // 记录保持待上传，等计划同步成功了下一轮再推。
        assertEquals(RecordSyncState.PENDING_UPLOAD, local.db.records.single().syncState)
    }

    @Test
    fun `一项失败不能拖死整轮`() = runTest {
        local.db = LocalDb(
            plans = listOf(
                pendingPlan(1L, "早间服药", "08:00"),
                pendingPlan(2L, "晚间服药", "20:00"),
            ),
            nextLocalId = 3L,
        )

        enqueueSuccess("[]")             // GET /plans
        enqueueJson("boom", code = 500)  // 第一条计划失败
        enqueueSuccess("""{"plan_id":6}""") // 第二条计划成功
        enqueueSuccess("[]")             // GET /records

        val result = newEngine().syncOnce()

        val calls = allCalls()
        assertEquals(
            "两条计划都要各推一次，后面的不能被前面的失败拖死",
            2,
            calls.count { it == "POST /plans" },
        )
        assertEquals(1, result.pushedPlans)

        val first = local.db.plans.first { it.localId == 1L }
        val second = local.db.plans.first { it.localId == 2L }
        // 失败的那条保持待创建，下一轮再推。
        assertEquals(PlanSyncState.PENDING_CREATE, first.syncState)
        assertNull(first.remoteId)
        // 成功的那条已经同步。
        assertEquals(PlanSyncState.SYNCED, second.syncState)
        assertEquals(6, second.remoteId)
    }

    @Test
    fun `远端已经没了的计划就地收敛成重建`() = runTest {
        // 本地是权威：远端那条被别处删了，就该**重建**，
        // 而不是永远 PUT 一个已经死掉的 id（那样每轮都失败，永远推不完）。
        local.db = LocalDb(
            plans = listOf(
                pendingPlan(1L, "早间服药", "08:00").copy(
                    remoteId = 5,
                    syncState = PlanSyncState.PENDING_UPDATE,
                )
            ),
            nextLocalId = 2L,
        )

        enqueueSuccess("[]")                          // GET /plans：远端什么都没有
        enqueueBusinessFailure("服药计划不存在")       // PUT /plans/5
        enqueueSuccess("[]")                          // GET /records

        newEngine().syncOnce()

        val plan = local.db.plans.single()
        assertNull("死掉的远端 id 必须作废", plan.remoteId)
        assertEquals(
            "要改成待创建，下一轮重建",
            PlanSyncState.PENDING_CREATE,
            plan.syncState,
        )
    }

    @Test
    fun `导入远端计划后会重排闹钟`() = runTest {
        // 导入的计划是"新"出现在本地的：不排闹钟，它就"看得见、却不会响"——
        // 对服药 App 来说这是最不能接受的失败。
        local.db = LocalDb(nextLocalId = 1L)

        enqueueSuccess("""[{"plan_id":9,"title":"晚间服药","time":"20:00"}]""") // GET /plans
        enqueueSuccess(
            """{"plan_id":9,"title":"晚间服药","time":"20:00","medicines":[{"medicine_id":1,"name":"阿司匹林","count":1,"note":"","appearance":""}]}"""
        )                                                                        // GET /plans/9
        enqueueSuccess("[]")                                                   // GET /records

        val result = newEngine().syncOnce()

        assertEquals(1, result.importedPlans)
        assertEquals("导入的计划必须重排闹钟", 1, plansChangedCalls)
        assertEquals("晚间服药", local.db.plans.single().title)
    }

    // ---------- 重复规则 ----------

    @Test
    fun `远端带回的重复规则会落到本地`() = runTest {
        local.db = LocalDb(nextLocalId = 1L)

        enqueueSuccess(
            """[{"plan_id":9,"title":"晚间服药","time":"20:00","repeat":{"type":"weekly",
               "days_of_week":[1,3,5],"interval_days":1,"start_date":null,"end_date":null}}]"""
        )                                                                        // GET /plans
        enqueueSuccess(
            """{"plan_id":9,"title":"晚间服药","time":"20:00",
               "medicines":[{"medicine_id":1,"name":"阿司匹林","count":1,"note":"","appearance":""}],
               "repeat":{"type":"weekly","days_of_week":[1,3,5],"interval_days":1,
               "start_date":null,"end_date":null}}"""
        )                                                                        // GET /plans/9
        enqueueSuccess("[]")                                                   // GET /records

        newEngine().syncOnce()

        assertEquals(
            "远端是「每周一三五」，本地就不能是「每天」",
            weekly(1, 3, 5),
            local.db.plans.single().repeat,
        )
    }

    @Test
    fun `详情取不到时 重复规则以列表里的为准`() = runTest {
        // 远端快照是「列表 + 详情」合并出来的，详情可能取不到（404 / 网络抖动）。
        // 重复规则只挂在详情上 → 快照里没有 → 每轮同步都判成漂移。
        local.db = LocalDb(nextLocalId = 1L)

        enqueueSuccess(
            """[{"plan_id":9,"title":"晚间服药","time":"20:00","repeat":{"type":"weekly",
               "days_of_week":[1,3,5],"interval_days":1,"start_date":null,"end_date":null}}]"""
        )                                                                        // GET /plans
        enqueueBusinessFailure("服药计划不存在")                              // GET /plans/9 → 404
        enqueueSuccess("[]")                                                   // GET /records

        newEngine().syncOnce()

        assertEquals(weekly(1, 3, 5), local.db.plans.single().repeat)
    }

    @Test
    fun `远端没有重复规则时 导入的计划就是每天`() = runTest {
        // 老后端压根没有 repeat 字段 → 那是「未知」，导入时按「每天」处理。
        local.db = LocalDb(nextLocalId = 1L)

        enqueueSuccess("""[{"plan_id":9,"title":"晚间服药","time":"20:00"}]""")   // GET /plans
        enqueueSuccess(
            """{"plan_id":9,"title":"晚间服药","time":"20:00","medicines":[{"medicine_id":1,"name":"阿司匹林","count":1,"note":"","appearance":""}]}"""
        )                                                                        // GET /plans/9
        enqueueSuccess("[]")                                                   // GET /records

        newEngine().syncOnce()

        assertEquals(RepeatRule(), local.db.plans.single().repeat)
    }

    @Test
    fun `新建计划时重复规则跟着推上去`() = runTest {
        local.db = LocalDb(
            plans = listOf(
                pendingPlan(1L, "早间服药", "08:00").copy(repeat = weekly(1, 3, 5))
            ),
            nextLocalId = 2L,
        )

        enqueueSuccess("[]")                          // GET /plans
        enqueueSuccess("""{"plan_id":5}""")            // POST /plans
        enqueueSuccess("[]")                          // GET /records

        newEngine().syncOnce()

        val body = allRequests().first { it.method == "POST" && it.path == "/plans" }
            .body.readUtf8()
        assertTrue("请求体要带上重复规则：$body", body.contains(""""days_of_week":[1,3,5]"""))
        assertTrue(body.contains(""""type":"weekly""""))
    }

    @Test
    fun `推完之后不会又推一次同一条计划`() = runTest {
        // 推完计划后，远端视图里也要换成新内容——包括重复规则。
        // 漏了它 = 推完之后对账又判成「远端漂移」→ 每 60 秒推一次 PUT，
        // 永远推不完（`appearance` 那个 bug 的同款）。
        local.db = LocalDb(
            plans = listOf(
                pendingPlan(1L, "早间服药", "08:00").copy(repeat = weekly(1, 3, 5))
            ),
            nextLocalId = 2L,
        )

        enqueueSuccess("[]")                          // GET /plans
        enqueueSuccess("""{"plan_id":5}""")            // POST /plans
        enqueueSuccess("[]")                          // GET /records

        newEngine().syncOnce()

        val calls = allCalls()
        assertEquals("新建一次就够", 1, calls.count { it == "POST /plans" })
        assertEquals(
            "推完之后不该又判成远端漂移再推一次",
            0,
            calls.count { it.startsWith("PUT /plans") },
        )
    }

    @Test
    fun `规则变了只推一次 下一轮不再重推`() = runTest {
        // 本地是「每周一三五」、远端还是「每天」→ 判成漂移 → 推一次。
        // 推完之后下一轮远端也变了 → 不该再推（否则永远推不完）。
        local.db = LocalDb(
            plans = listOf(
                pendingPlan(1L, "早间服药", "08:00").copy(
                    remoteId = 5,
                    syncState = PlanSyncState.SYNCED,
                    repeat = weekly(1, 3, 5),
                )
            ),
            nextLocalId = 2L,
        )

        // 第 1 轮：远端是「每天」→ 漂移 → PUT。
        enqueueSuccess(
            """[{"plan_id":5,"title":"早间服药","time":"08:00","repeat":{"type":"daily",
               "days_of_week":[],"interval_days":1,"start_date":null,"end_date":null}}]"""
        )                                                                        // GET /plans
        enqueueSuccess(
            """{"plan_id":5,"title":"早间服药","time":"08:00",
               "medicines":[{"medicine_id":1,"name":"阿司匹林","count":1,"note":"","appearance":""}],
               "repeat":{"type":"daily","days_of_week":[],"interval_days":1,
               "start_date":null,"end_date":null}}"""
        )                                                                        // GET /plans/5
        enqueueSuccess("""{"plan_id":5}""")                                    // PUT /plans/5
        enqueueSuccess("[]")                                                   // GET /records

        val engine = newEngine()
        engine.syncOnce()

        val firstRound = allCalls()
        assertEquals("规则变了该推一次", 1, firstRound.count { it == "PUT /plans/5" })

        // 第 2 轮：远端已经是「每周一三五」→ 不该再推。
        enqueueSuccess(
            """[{"plan_id":5,"title":"早间服药","time":"08:00","repeat":{"type":"weekly",
               "days_of_week":[1,3,5],"interval_days":1,"start_date":null,"end_date":null}}]"""
        )                                                                        // GET /plans
        enqueueSuccess(
            """{"plan_id":5,"title":"早间服药","time":"08:00",
               "medicines":[{"medicine_id":1,"name":"阿司匹林","count":1,"note":"","appearance":""}],
               "repeat":{"type":"weekly","days_of_week":[1,3,5],"interval_days":1,
               "start_date":null,"end_date":null}}"""
        )                                                                        // GET /plans/5
        enqueueSuccess("[]")                                                   // GET /records

        engine.syncOnce()

        val secondRound = allCalls()
        assertEquals(
            "已经推上去了，不该再推",
            0,
            secondRound.count { it.startsWith("PUT /plans") },
        )
    }
}

/** 内存版的本地库：JVM 单测里起不了 DataStore，但同步引擎只需要这两个方法。 */
private class FakeLocalDb(var db: LocalDb = LocalDb()) : LocalDbGateway {
    override suspend fun snapshot(): LocalDb = db

    override suspend fun mutate(block: (LocalDb) -> LocalDb): LocalDb {
        db = block(db)
        return db
    }
}
