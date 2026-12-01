package com.smartmedication.assistant.data.local

import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.RecordSyncState
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本地库的编码与解码。
 *
 * **坏 JSON 不许崩**：本地库坏了不该让 App 起不来；
 * 清库之后第一次联网同步会把后端的计划导回来（镜像的天然自愈能力）。
 */
class LocalDbCodecTest {

    @Test
    fun `计划与记录能原样往返`() {
        val db = LocalDb(
            plans = listOf(
                LocalPlanEntity(
                    localId = 1L,
                    remoteId = 7,
                    title = "早间服药",
                    time = "08:00",
                    medicines = listOf(LocalMedicineEntity("阿司匹林", 1, "饭后")),
                    syncState = PlanSyncState.SYNCED,
                    updatedAt = 100L,
                )
            ),
            records = listOf(
                LocalRecordEntity(
                    localId = 10L,
                    planLocalId = 1L,
                    remotePlanId = 7,
                    titleSnapshot = "早间服药",
                    date = "2026-11-15",
                    time = "08:00",
                    status = DoseStatus.COMPLETED,
                    syncState = RecordSyncState.SYNCED,
                )
            ),
            nextLocalId = 11L,
        )

        val decoded = LocalStore.decode(LocalStore.encode(db))

        assertEquals(db, decoded)
    }

    @Test
    fun `空值按空库处理`() {
        assertEquals(LocalDb(), LocalStore.decode(null))
        assertEquals(LocalDb(), LocalStore.decode(""))
        assertEquals(LocalDb(), LocalStore.decode("   "))
    }

    @Test
    fun `坏 JSON 返回空库而不是抛异常`() {
        val decoded = LocalStore.decode("{ 这不是 JSON")

        assertEquals(LocalDb(), decoded)
    }

    @Test
    fun `多出来的字段不认识的忽略掉`() {
        val raw = """{"schemaVersion":1,"plans":[],"records":[],"nextLocalId":1,"将来新增的字段":"x"}"""

        val decoded = LocalStore.decode(raw)

        assertEquals(1L, decoded.nextLocalId)
    }

    @Test
    fun `未知的同步状态落到默认值而不是让整份库读不出来`() {
        val raw = """
            {"schemaVersion":1,"nextLocalId":1,"records":[],
             "plans":[{"localId":1,"title":"x","time":"08:00","syncState":"WHAT_IS_THIS"}]}
        """.trimIndent()

        val decoded = LocalStore.decode(raw)

        assertEquals(1, decoded.plans.size)
        assertEquals(PlanSyncState.PENDING_CREATE, decoded.plans.single().syncState)
    }

    @Test
    fun `解码出来的状态枚举不认识时兜底为待完成`() {
        val raw = """
            {"schemaVersion":1,"nextLocalId":1,"plans":[],
             "records":[{"localId":1,"planLocalId":1,"date":"2026-11-15","time":"08:00","status":"brand_new"}]}
        """.trimIndent()

        val decoded = LocalStore.decode(raw)

        assertEquals(DoseStatus.PENDING, decoded.records.single().status)
    }

    @Test
    fun `状态落盘用的就是后端那套字符串`() {
        val raw = LocalStore.encode(
            LocalDb(
                records = listOf(
                    LocalRecordEntity(
                        localId = 1L,
                        planLocalId = 1L,
                        date = "2026-11-15",
                        time = "08:00",
                        status = DoseStatus.DELAYED,
                    )
                )
            )
        )

        assertTrue("落盘的必须是后端认得的字符串", raw.contains("\"delayed\""))
    }

    @Test
    fun `外观描述能编码再解码回来`() {
        val db = LocalDb(
            plans = listOf(
                LocalPlanEntity(
                    localId = 1L,
                    title = "早间服药",
                    time = "08:00",
                    medicines = listOf(
                        LocalMedicineEntity(
                            name = "阿司匹林",
                            count = 1,
                            note = "饭后",
                            appearance = "白色圆形片",
                        )
                    ),
                )
            ),
        )

        val decoded = LocalStore.decode(LocalStore.encode(db))

        assertEquals("白色圆形片", decoded.plans.single().medicines.single().appearance)
    }

    @Test
    fun `旧库里没有外观描述 解码成空而不是报错`() {
        // 外观描述是纯增量字段：老库的 JSON 没有这个 key，
        // 解码成 null 就行，不需要迁移，也不需要升 schemaVersion。
        val raw = """
            {"schemaVersion":1,"nextLocalId":1,"records":[],
             "plans":[{"localId":1,"title":"早间服药","time":"08:00","syncState":"SYNCED",
                       "medicines":[{"name":"阿司匹林","count":1,"note":"饭后"}]}]}
        """.trimIndent()

        val decoded = LocalStore.decode(raw)

        assertEquals(1, decoded.plans.size)
        assertNull(decoded.plans.single().medicines.single().appearance)
    }

    @Test
    fun `本地库结构版本没有变`() {
        assertEquals(1, LocalDb.SCHEMA_VERSION)
    }

    @Test
    fun `库版本比当前程序新时按空库处理`() {
        // 降级安装旧包，或数据来自更新的备份：结构读不懂就不能猜。
        // 猜错了就是给老人显示一份"今天不用吃药"的假数据。
        val raw = """
            {"schemaVersion":99,"nextLocalId":5,"records":[],
             "plans":[{"localId":1,"title":"早间服药","time":"08:00","syncState":"SYNCED"}]}
        """.trimIndent()

        val decoded = LocalStore.decode(raw)

        assertEquals(LocalDb(), decoded)
        assertTrue("空库的计划列表必须为空", decoded.plans.isEmpty())
    }

    @Test
    fun `库版本比当前程序旧时也按空库处理`() {
        // 现在只有 v1，不存在更旧的版本——所以"更旧"同样是读不懂的结构。
        // 将来 SCHEMA_VERSION 涨到 2 时，老数据要在这里迁移，
        // 而不是当成坏数据丢掉。
        val raw = """
            {"schemaVersion":0,"nextLocalId":5,"records":[],
             "plans":[{"localId":1,"title":"早间服药","time":"08:00","syncState":"SYNCED"}]}
        """.trimIndent()

        val decoded = LocalStore.decode(raw)

        assertEquals(LocalDb(), decoded)
    }

    @Test
    fun `参考照片路径与已核对能编码再解码回来`() {
        val db = LocalDb(
            plans = listOf(
                LocalPlanEntity(
                    localId = 1L,
                    title = "早间服药",
                    time = "08:00",
                    medicines = listOf(
                        LocalMedicineEntity(
                            name = "阿司匹林",
                            count = 1,
                            note = null,
                            appearance = "白色圆形片",
                            photoPath = "medicine_photos/med_1.jpg",
                        )
                    ),
                )
            ),
            records = listOf(
                LocalRecordEntity(
                    localId = 10L,
                    planLocalId = 1L,
                    date = "2026-11-15",
                    time = "08:00",
                    status = DoseStatus.COMPLETED,
                    verified = true,
                )
            ),
        )

        val decoded = LocalStore.decode(LocalStore.encode(db))

        assertEquals(
            "medicine_photos/med_1.jpg",
            decoded.plans.single().medicines.single().photoPath,
        )
        assertTrue(decoded.records.single().verified)
    }

    @Test
    fun `旧库里没有参考照片与已核对 解码成默认值而不是报错`() {
        // 两个都是纯增量字段：老库的 JSON 没有这些 key，
        // 解码成 null / false 就行，不需要迁移，也不需要升 schemaVersion。
        val raw = """
            {"schemaVersion":1,"nextLocalId":1,"records":[
             {"localId":1,"planLocalId":1,"date":"2026-11-15","time":"08:00","status":"completed"}],
             "plans":[{"localId":1,"title":"x","time":"08:00","syncState":"SYNCED",
                       "medicines":[{"name":"阿司匹林","count":1}]}]}
        """.trimIndent()

        val decoded = LocalStore.decode(raw)

        assertNull(decoded.plans.single().medicines.single().photoPath)
        assertFalse(decoded.records.single().verified)
    }

    @Test
    fun `推延时刻能编码再解码回来`() {
        val db = LocalDb(
            records = listOf(
                LocalRecordEntity(
                    localId = 1L,
                    planLocalId = 1L,
                    date = "2026-12-01",
                    time = "08:00",
                    status = DoseStatus.PENDING,
                    op = RecordOp.SNOOZE,
                    delayMinutes = 10,
                    snoozeUntil = 1_763_000_000_000L,
                )
            ),
        )

        val decoded = LocalStore.decode(LocalStore.encode(db))

        assertEquals(1_763_000_000_000L, decoded.records.single().snoozeUntil)
    }

    @Test
    fun `旧库里没有推延时刻 解码成空而不是报错`() {
        // 推延时刻是纯增量字段：老库的 JSON 没有这个 key，解码成 null 就行，
        // 不需要迁移，也不需要升 schemaVersion（老记录 = 没有推迟过）。
        val raw = """
            {"schemaVersion":1,"nextLocalId":1,"records":[
             {"localId":1,"planLocalId":1,"date":"2026-12-01","time":"08:00","status":"pending"}],
             "plans":[{"localId":1,"title":"早间服药","time":"08:00","syncState":"SYNCED"}]}
        """.trimIndent()

        val decoded = LocalStore.decode(raw)

        assertNull(decoded.records.single().snoozeUntil)
    }

    @Test
    fun `重复规则能编码再解码回来`() {
        val db = LocalDb(
            plans = listOf(
                LocalPlanEntity(
                    localId = 1L,
                    title = "早间服药",
                    time = "08:00",
                    repeat = RepeatRule(
                        type = RepeatType.WEEKLY,
                        daysOfWeek = setOf(1, 3, 5),
                        startDate = "2026-10-01",
                        endDate = "2026-12-31",
                    ),
                )
            ),
        )

        val decoded = LocalStore.decode(LocalStore.encode(db))

        val repeat = decoded.plans.single().repeat
        assertEquals(RepeatType.WEEKLY, repeat.type)
        assertEquals(setOf(1, 3, 5), repeat.daysOfWeek)
        assertEquals("2026-10-01", repeat.startDate)
        assertEquals("2026-12-31", repeat.endDate)
    }

    @Test
    fun `旧库里没有重复规则 解码成每天`() {
        // 重复规则是纯增量字段：老库的 JSON 没有这个 key，解码成「每天」就行，
        // 不需要迁移，也不需要升 schemaVersion。
        val raw = """
            {"schemaVersion":1,"nextLocalId":1,"records":[],
             "plans":[{"localId":1,"title":"早间服药","time":"08:00","syncState":"SYNCED"}]}
        """.trimIndent()

        val decoded = LocalStore.decode(raw)

        assertEquals(1, decoded.plans.size)
        assertEquals(RepeatRule(), decoded.plans.single().repeat)
        assertEquals(RepeatType.DAILY, decoded.plans.single().repeat.type)
    }
}
