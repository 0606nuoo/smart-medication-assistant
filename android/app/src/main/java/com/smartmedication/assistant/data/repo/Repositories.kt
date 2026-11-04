package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.data.remote.ApiClient
import com.smartmedication.assistant.data.remote.MedicineCreateDto
import com.smartmedication.assistant.domain.model.ConfirmResult
import com.smartmedication.assistant.domain.model.PlanDetail
import com.smartmedication.assistant.domain.model.PlanSummary
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.domain.model.SnoozeResult
import com.smartmedication.assistant.domain.model.TodayPlan

/**
 * 仓库层：把远端契约翻译成领域模型。
 *
 * 后端是唯一事实来源，这里**不缓存**——决策 1 之后 App 每次都问后端要最新数据。
 */
class TodayRepository(private val api: ApiClient) {

    suspend fun loadToday(): TodayPlan = api.fetchTodayPlan().toDomain()
}

class RecordsRepository(private val api: ApiClient) {

    suspend fun loadRecords(): List<RecordsGroup> = api.fetchRecords().map { it.toDomain() }
}

class PlanRepository(private val api: ApiClient) {

    suspend fun loadPlans(): List<PlanSummary> = api.fetchPlans().map { it.toDomain() }

    suspend fun loadPlan(planId: Int): PlanDetail = api.fetchPlan(planId).toDomain()

    suspend fun createPlan(
        title: String,
        time: String,
        medicines: List<MedicineCreateDto>,
    ): Int = api.createPlan(title, time, medicines)

    suspend fun updatePlan(
        planId: Int,
        title: String,
        time: String,
        medicines: List<MedicineCreateDto>,
    ): Int = api.updatePlan(planId, title, time, medicines)

    suspend fun deletePlan(planId: Int): Int = api.deletePlan(planId)
}

class RecordRepository(private val api: ApiClient) {

    /** 已服用。重复确认时后端返回既有结果，这里原样带出去。 */
    suspend fun confirm(planId: Int): ConfirmResult = api.confirm(planId).toDomain()

    /** 稍后提醒。已确认过会抛 [com.smartmedication.assistant.data.remote.ApiException]。 */
    suspend fun snooze(planId: Int, delayMinutes: Int = 10): SnoozeResult =
        api.snooze(planId, delayMinutes).toDomain()
}
