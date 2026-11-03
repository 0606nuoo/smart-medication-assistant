package com.smartmedication.assistant.alarm

import android.content.Context
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.data.remote.ApiClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * 从后端同步计划 → 排闹钟。
 *
 * 闹钟是后端数据的本地投影，所以**每次计划变动都要重新排**。
 * 只排一次的话，"改了时间还按老时间响"、"删了计划还在响"都是必然的。
 *
 * 另外，同步的结果会**存一份本地快照**：系统重启后闹钟表是空的，
 * 那时如果正好连不上后端，没有快照就等于"重启手机后再也不提醒"。
 */
object ReminderSync {

    /**
     * 拉全部计划，排好闹钟，并把结果写进本地快照。
     *
     * `GET /plans` 只给 id/名称/时间，药物明细要逐个 `GET /plans/{id}` 才拿得到。
     * 详情拉失败就退化成"只有名称和时间"——通知少一行字，比整个提醒发不出去强。
     */
    suspend fun sync(context: Context, api: ApiClient, store: SettingsStore) {
        val snapshots = fetchSnapshots(api)
        store.saveCachedPlans(snapshots)
        ReminderScheduler(context).rescheduleAll(snapshots)
    }

    /**
     * 只用本地快照排闹钟。
     *
     * 后端不可用时的兜底：宁可按上次知道的计划提醒，也不要一个都不响。
     */
    suspend fun rescheduleFromCache(context: Context, store: SettingsStore) {
        val cached = store.cachedPlans()
        if (cached.isEmpty()) return
        ReminderScheduler(context).rescheduleAll(cached)
    }

    suspend fun fetchSnapshots(api: ApiClient): List<PlanSnapshot> = coroutineScope {
        val plans = api.fetchPlans()
        plans.map { summary ->
            async {
                val medicines = try {
                    api.fetchPlan(summary.planId).medicines
                        .map { "${it.name} × ${it.count}" }
                } catch (e: Exception) {
                    emptyList()
                }
                PlanSnapshot(
                    id = summary.planId,
                    title = summary.title,
                    time = summary.time,
                    medicines = medicines,
                )
            }
        }.awaitAll()
    }
}
