package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.alarm.PlanSnapshot
import com.smartmedication.assistant.data.local.LocalMedicineEntity
import com.smartmedication.assistant.data.remote.IdentifyResultDto
import com.smartmedication.assistant.data.remote.MedicationRecordDto
import com.smartmedication.assistant.data.remote.MedicineDto
import com.smartmedication.assistant.data.remote.PlanDetailDto
import com.smartmedication.assistant.data.remote.RepeatRuleDto
import com.smartmedication.assistant.data.remote.RecordsGroupDto
import com.smartmedication.assistant.data.remote.VerifyDetectedDto
import com.smartmedication.assistant.data.remote.VerifyDifferenceDto
import com.smartmedication.assistant.data.remote.VerifyImageResultDto
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.model.DetectedMedicine
import com.smartmedication.assistant.domain.model.DoseRecord
import com.smartmedication.assistant.domain.model.IdentifyResult
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.Medicine
import com.smartmedication.assistant.domain.model.MedicineDifference
import com.smartmedication.assistant.domain.model.PlanDetail
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import com.smartmedication.assistant.domain.model.VerifyResult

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
    verified = verified,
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
    repeat = repeat?.toDomain(),
)

/**
 * 远端的重复规则 → 领域模型。
 *
 * 星期用**集合**接：后端把星期去重并按升序返回，「三五周一」与「周一三五」
 * 是同一条规则——按顺序比会判成「远端漂移」，然后每 60 秒推一次 PUT，
 * 永远推不完。
 */
internal fun RepeatRuleDto.toDomain(): RepeatRule = RepeatRule(
    type = RepeatType.fromWire(type),
    daysOfWeek = daysOfWeek.toSet(),
    intervalDays = intervalDays,
    startDate = startDate,
    endDate = endDate,
)

// ---------- 拍照核对 ----------

/**
 * 拍照核对的响应 → 领域模型。
 *
 * 和这个文件里其它映射一样：**界面永远不碰 DTO**。
 * 这里把契约的坑消化掉——字段名是 snake_case（靠 `@SerialName`）、
 * `source` 可能为空、差异的原因是一段英文标识。
 * 语义**一个字都不改**：`needs_manual_confirmation` 为真时，
 * 界面必须走人工确认的提示，不能当成「一致」。
 */
internal fun VerifyImageResultDto.toDomain(): VerifyResult = VerifyResult(
    matched = matched,
    detected = detected.map { it.toDomain() },
    differences = differences.map { it.toDomain() },
    resultMessage = resultMessage,
    needsManualConfirmation = needsManualConfirmation,
)

internal fun VerifyDetectedDto.toDomain(): DetectedMedicine = DetectedMedicine(
    name = name,
    count = count,
    confidence = confidence,
    source = source,
    appearance = appearance,
    matchedName = matchedName,
)

internal fun VerifyDifferenceDto.toDomain(): MedicineDifference = MedicineDifference(
    name = name,
    expected = expected,
    detected = detected,
    reason = reason,
)

/**
 * AI 识别药物的结果 → 领域模型。
 *
 * 和这个文件里其它映射一样：**界面永远不碰 DTO**。
 */
internal fun IdentifyResultDto.toDomain(): IdentifyResult = IdentifyResult(
    name = name,
    appearance = appearance,
    count = count,
    confidence = confidence,
)

/**
 * 本地计划 → 排闹钟用的快照。
 *
 * 提醒页与核对页都要用它排/撤闹钟，放在映射层免得两处各写一份。
 */
internal fun LocalPlan.toAlarmSnapshot(): PlanSnapshot = PlanSnapshot(
    localId = localId,
    title = title,
    time = time,
    medicines = medicines.map { "${it.name} × ${it.count}" },
    // ⚠️ **必须带上 repeat**：`markHandledToday` 有**两个**调用方——
    // `ReminderReceiver`（闹钟响了）与 `di/AppContainer` 里的确认服用收尾
    // （提醒页直确认与拍照核对确认服用都走它）。两条路都走 `PlanSnapshot`，
    // 漏了这条，**用户确认服用后的续排会按「每天」算**：
    // 周一确认的每周计划会被排到周二。
    repeat = repeat,
)

// ---------- 同步比对用的投影 ----------

/**
 * 比对前要抹掉/统一的东西：
 *
 * - **参考照片**（`photoPath`）：只在本机，远端镜像里没有 → 抹掉。
 *   不抹的话本地有 photoPath、远端恒为 null → 每轮同步都判成「远端漂移」
 *   → 转 PENDING_UPDATE → 每 60 秒推一次 PUT，永远推不完，
 *   「待同步」计数也永远挂着。
 * - **`note` / `appearance` 的 null 与空串**：**远端镜像里这两者是一回事**——
 *   后端没有 null，用 `''` 表示「没填」（`toCreateDto()` 推过去时
 *   `appearance.orEmpty()`，回拉时远端就是 `''`）。
 *   而本地表单产出的是 **null**（`appearance.trim().ifBlank { null }`），
 *   `note` 也是空串、不是 null。
 *   不统一的话：本地 `null` vs 远端 `''` → 判成内容不同 →
 *   **每一条没写外观描述的计划都会每 60 秒推一次 PUT，永远推不完**
 *   （`appearance` 那个坑的同款，只是根因在比较而不是映射）。
 *
 * **两边都要过**（本地与远端对称），只过一边照样不相等。
 */
internal fun LocalMedicineEntity.syncComparable(): LocalMedicineEntity = copy(
    photoPath = null,
    note = note.orEmpty(),
    appearance = appearance.orEmpty(),
)
