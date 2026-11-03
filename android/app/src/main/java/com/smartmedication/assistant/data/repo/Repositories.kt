package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.data.remote.ApiClient
import com.smartmedication.assistant.domain.model.RecordsGroup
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
