package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.data.remote.MedicationRecordDto
import com.smartmedication.assistant.data.remote.MedicineDto
import com.smartmedication.assistant.data.remote.PlanDetailDto
import com.smartmedication.assistant.data.remote.RecordsGroupDto
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * DTO → 领域模型的映射。
 *
 * 这里消化契约的坑：状态是裸字符串、`note` 可能是空、`title` 可能是空。
 * 映射层漏掉任何一个，同步层就会开始处理它不该处理的东西。
 */
class MappersTest {

    @Test
    fun `已知状态映射成对应枚举`() {
        val record = MedicationRecordDto(time = "08:00", title = "早间服药", status = "delayed")

        assertEquals(DoseStatus.DELAYED, record.toDomain().status)
    }

    @Test
    fun `未知状态兜底为 pending`() {
        val record = MedicationRecordDto(time = "08:00", title = "早间服药", status = "将来新增的状态")

        assertEquals(DoseStatus.PENDING, record.toDomain().status)
    }

    @Test
    fun `药物的 note 可以为空`() {
        val medicine = MedicineDto(medicineId = 1, name = "A类药物", count = 1, note = null)

        assertNull(medicine.toDomain().note)
    }

    @Test
    fun `计划的药物明细带上 note`() {
        val plan = PlanDetailDto(
            planId = 1,
            title = "早间服药",
            time = "08:00",
            medicines = listOf(MedicineDto(medicineId = 1, name = "A类药物", count = 1, note = "饭后")),
        )

        assertEquals("饭后", plan.toDomain().medicines.single().note)
    }

    @Test
    fun `药物的外观描述映射到领域模型`() {
        val medicine = MedicineDto(
            medicineId = 1,
            name = "阿司匹林",
            count = 1,
            note = null,
            appearance = "白色圆形片",
        )

        assertEquals("白色圆形片", medicine.toDomain().appearance)
    }

    @Test
    fun `药物的外观描述可以为空`() {
        // `/plans/today` 的药物明细不带 appearance，也允许没填过。
        val medicine = MedicineDto(medicineId = 1, name = "A类药物", count = 1)

        assertNull(medicine.toDomain().appearance)
    }

    @Test
    fun `记录的 title 可以为空（计划已删）`() {
        val record = MedicationRecordDto(time = "08:00", title = null, status = "completed")

        assertNull(record.toDomain().title)
        assertEquals(DoseStatus.COMPLETED, record.toDomain().status)
    }

    @Test
    fun `记录按日期分组`() {
        val group = RecordsGroupDto(
            date = "2026-11-15",
            records = listOf(
                MedicationRecordDto(time = "08:00", title = "早间服药", status = "completed"),
            ),
        )

        val mapped = group.toDomain()

        assertEquals("2026-11-15", mapped.date)
        assertEquals(1, mapped.records.size)
        assertEquals("早间服药", mapped.records.single().title)
    }

    // ---------- 排闹钟用的快照 ----------

    /**
     * 快照必须带上重复规则。
     *
     * ⚠️ `markHandledToday` 有**两个**调用方：`ReminderReceiver`（闹钟响了）
     * 与 `ui/verify/VerifyImageViewModel`（用户拍照核对确认服用）。
     * 两条路都走 `PlanSnapshot`——漏了 repeat，**用户确认服用后的续排
     * 会按「每天」算**：周一确认的每周计划会被排到周二。
     */
    @Test
    fun `排闹钟的快照带上重复规则`() {
        val rule = RepeatRule(
            type = RepeatType.WEEKLY,
            daysOfWeek = setOf(1, 3, 5),
            startDate = "2026-11-01",
            endDate = "2026-12-05",
        )
        val plan = LocalPlan(
            localId = 7L,
            title = "早间服药",
            time = "08:00",
            medicines = listOf(LocalMedicine(name = "阿司匹林", count = 1)),
            repeat = rule,
        )

        val snapshot = plan.toAlarmSnapshot()

        assertEquals(rule, snapshot.repeat)
        assertEquals(rule.key(), snapshot.repeat.key())
    }

    @Test
    fun `没设重复规则时快照是每天`() {
        val plan = LocalPlan(
            localId = 7L,
            title = "早间服药",
            time = "08:00",
            medicines = listOf(LocalMedicine(name = "阿司匹林", count = 1)),
        )

        assertEquals(RepeatRule(), plan.toAlarmSnapshot().repeat)
    }
}
