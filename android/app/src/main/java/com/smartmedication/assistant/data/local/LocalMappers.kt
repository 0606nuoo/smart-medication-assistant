package com.smartmedication.assistant.data.local

import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan

/**
 * 本地库实体 ↔ 领域模型的映射。
 *
 * 与 `data/repo/Mappers.kt`（远端 DTO → 领域模型）是同一层职责：
 * **界面永远不碰持久化实体**。
 */
internal fun LocalPlanEntity.toDomain(): LocalPlan = LocalPlan(
    localId = localId,
    title = title,
    time = time,
    medicines = medicines.map {
        LocalMedicine(
            name = it.name,
            count = it.count,
            note = it.note,
            appearance = it.appearance,
            photoPath = it.photoPath,
        )
    },
    remoteId = remoteId,
    // 重复规则必须一起带上：漏了的话界面会以为这条计划每天都吃。
    repeat = repeat,
)

internal fun LocalRecordEntity.toDomain(): LocalDoseRecord = LocalDoseRecord(
    localId = localId,
    planLocalId = planLocalId,
    titleSnapshot = titleSnapshot,
    date = date,
    time = time,
    status = status,
    confirmedAt = confirmTime?.let { parseConfirmTime(it) },
    delayMinutes = delayMinutes,
    snoozeUntil = snoozeUntil,
    verified = verified,
)

/**
 * 把 `yyyy-MM-dd HH:mm:ss` 的确认时间转成 epoch millis。
 *
 * 解析不了就返回 null——**宁可没有时间，也不要一个错的时间**。
 */
private fun parseConfirmTime(value: String): Long? = runCatching {
    java.time.LocalDateTime.parse(value, java.time.format.DateTimeFormatter
        .ofPattern("yyyy-MM-dd HH:mm:ss"))
        .atZone(java.time.ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()
}.getOrNull()
