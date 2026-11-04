package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.data.remote.MedicationRecordDto
import com.smartmedication.assistant.data.remote.MedicineDto
import com.smartmedication.assistant.data.remote.PlanDto
import com.smartmedication.assistant.data.remote.TodayPlanDto
import com.smartmedication.assistant.data.remote.TodayStatusEntryDto
import com.smartmedication.assistant.domain.DoseStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * DTO → 领域模型的映射。
 *
 * 这里消化契约的三个坑：状态是裸字符串、`note` 可能是空、`title` 可能是空。
 * 映射层漏掉任何一个，界面就会开始处理它不该处理的东西。
 */
class MappersTest {

    @Test
    fun `已知状态映射成对应枚举`() {
        val entry = TodayStatusEntryDto(planId = 1, time = "08:00", status = "delayed")

        assertEquals(DoseStatus.DELAYED, entry.toDomain().status)
    }

    @Test
    fun `未知状态兜底为 pending`() {
        val entry = TodayStatusEntryDto(planId = 1, time = "08:00", status = "将来新增的状态")

        assertEquals(DoseStatus.PENDING, entry.toDomain().status)
    }

    @Test
    fun `计划的 status 为空时是 null`() {
        val plan = PlanDto(planId = 1, title = "早间服药", time = "08:00")

        assertNull(plan.toDomain().status)
    }

    @Test
    fun `计划的 medicines 为空时是空列表而不是 null`() {
        val plan = PlanDto(planId = 1, title = "早间服药", time = "08:00", medicines = null)

        assertEquals(emptyList<Any>(), plan.toDomain().medicines)
    }

    @Test
    fun `药物的 note 可以为空`() {
        val medicine = MedicineDto(medicineId = 1, name = "A类药物", count = 1, note = null)

        assertNull(medicine.toDomain().note)
    }

    @Test
    fun `记录的 title 可以为空（计划已删）`() {
        val record = MedicationRecordDto(time = "08:00", title = null, status = "completed")

        assertNull(record.toDomain().title)
        assertEquals(DoseStatus.COMPLETED, record.toDomain().status)
    }

    @Test
    fun `今日计划的 next_plan 为空时是 null`() {
        val today = TodayPlanDto(
            date = "2026-10-11",
            nextPlan = null,
            plans = listOf(TodayStatusEntryDto(1, "08:00", "completed")),
        )

        assertNull(today.toDomain().nextPlan)
        assertEquals(1, today.toDomain().entries.size)
    }
}
