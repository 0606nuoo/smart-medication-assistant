package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.data.remote.ConfirmResultDto
import com.smartmedication.assistant.data.remote.MedicationRecordDto
import com.smartmedication.assistant.data.remote.MedicineDto
import com.smartmedication.assistant.data.remote.PlanDetailDto
import com.smartmedication.assistant.data.remote.PlanDto
import com.smartmedication.assistant.data.remote.PlanSummaryDto
import com.smartmedication.assistant.data.remote.RecordsGroupDto
import com.smartmedication.assistant.data.remote.SnoozeResultDto
import com.smartmedication.assistant.data.remote.TodayPlanDto
import com.smartmedication.assistant.data.remote.TodayStatusEntryDto
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.model.ConfirmResult
import com.smartmedication.assistant.domain.model.DoseRecord
import com.smartmedication.assistant.domain.model.Medicine
import com.smartmedication.assistant.domain.model.Plan
import com.smartmedication.assistant.domain.model.PlanDetail
import com.smartmedication.assistant.domain.model.PlanSummary
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.domain.model.SnoozeResult
import com.smartmedication.assistant.domain.model.TodayEntry
import com.smartmedication.assistant.domain.model.TodayPlan

/**
 * DTO → 领域模型的映射。
 *
 * 契约的三个坑在这里被吸收掉，界面层不必再知道：
 * - 状态是字符串，未知值兜底 [DoseStatus.PENDING]（数据库没有 CHECK 约束）；
 * - `/plans/today` 的 `next_plan.medicines` 不带 `note`，`note` 因此可空；
 * - `/records` 的 `title` 可空（计划已删、名称快照取不回来）。
 */

internal fun MedicineDto.toDomain(): Medicine = Medicine(
    id = medicineId,
    name = name,
    count = count,
    note = note,
)

internal fun PlanDto.toDomain(): Plan = Plan(
    id = planId,
    title = title,
    time = time,
    medicines = medicines?.map { it.toDomain() } ?: emptyList(),
    status = status?.let(DoseStatus::fromWire),
)

internal fun TodayStatusEntryDto.toDomain(): TodayEntry = TodayEntry(
    planId = planId,
    time = time,
    status = DoseStatus.fromWire(status),
)

internal fun TodayPlanDto.toDomain(): TodayPlan = TodayPlan(
    date = date,
    nextPlan = nextPlan?.toDomain(),
    entries = plans.map { it.toDomain() },
)

internal fun MedicationRecordDto.toDomain(): DoseRecord = DoseRecord(
    time = time,
    title = title,
    status = DoseStatus.fromWire(status),
)

internal fun RecordsGroupDto.toDomain(): RecordsGroup = RecordsGroup(
    date = date,
    records = records.map { it.toDomain() },
)

internal fun PlanSummaryDto.toDomain(): PlanSummary = PlanSummary(
    id = planId,
    title = title,
    time = time,
)

internal fun PlanDetailDto.toDomain(): PlanDetail = PlanDetail(
    id = planId,
    title = title,
    time = time,
    medicines = medicines.map { it.toDomain() },
)

internal fun ConfirmResultDto.toDomain(): ConfirmResult = ConfirmResult(
    planId = planId,
    status = DoseStatus.fromWire(status),
    confirmTime = confirmTime,
)

internal fun SnoozeResultDto.toDomain(): SnoozeResult = SnoozeResult(
    planId = planId,
    nextReminderTime = nextReminderTime,
)
