package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.data.remote.ConfirmResultDto
import com.smartmedication.assistant.data.remote.MedicationRecordDto
import com.smartmedication.assistant.data.remote.MedicineDto
import com.smartmedication.assistant.data.remote.PlanDetailDto
import com.smartmedication.assistant.data.remote.RecordsGroupDto
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.model.ConfirmResult
import com.smartmedication.assistant.domain.model.DoseRecord
import com.smartmedication.assistant.domain.model.Medicine
import com.smartmedication.assistant.domain.model.PlanDetail
import com.smartmedication.assistant.domain.model.RecordsGroup

/**
 * DTO → 领域模型的映射。
 *
 * 契约的坑在这里被吸收掉，同步层不必再知道：
 * - 状态是字符串，未知值兜底 [DoseStatus.PENDING]（数据库没有 CHECK 约束）；
 * - `/records` 的 `title` 可空（计划已删、名称快照取不回来）；
 * - `/plans/{id}` 的药物带 `note`（只有 `/plans/today` 的那份不带）。
 */
internal fun MedicineDto.toDomain(): Medicine = Medicine(
    id = medicineId,
    name = name,
    count = count,
    note = note,
    appearance = appearance,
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
