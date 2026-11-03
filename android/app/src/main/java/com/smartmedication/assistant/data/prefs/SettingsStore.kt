package com.smartmedication.assistant.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smartmedication.assistant.alarm.PlanSnapshot
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sma_settings",
)

@Serializable
private data class CachedPlan(
    val id: Int,
    val title: String,
    val time: String,
    val medicines: List<String>,
)

/**
 * 本地设置与**闹钟快照缓存**。
 *
 * 设置：主题模式、稍后提醒分钟数、提醒开关——真正属于设备/用户的偏好。
 *
 * 闹钟快照：上次同步到的计划列表。**这不是给界面看的业务数据缓存**，
 * 而是闹钟的调度输入。存它的理由很硬：系统重启后闹钟表是空的，
 * 如果这时恰好连不上后端，没有缓存就等于"重启手机后再也不提醒"——
 * 对一个服药 App 来说这是最不能接受的失败。
 * 界面上的数据仍然一律现拉后端，不读这份缓存。
 */
class SettingsStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SNOOZE_MINUTES = stringPreferencesKey("snooze_minutes")
        val REMINDERS_ENABLED = stringPreferencesKey("reminders_enabled")
        val CACHED_PLANS = stringPreferencesKey("cached_plans")
        val LAST_SYNC_AT = stringPreferencesKey("last_sync_at")
    }

    suspend fun saveCachedPlans(plans: List<PlanSnapshot>) {
        val cached = plans.map {
            CachedPlan(it.id, it.title, it.time, it.medicines)
        }
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.CACHED_PLANS] = json.encodeToString(cached)
            prefs[Keys.LAST_SYNC_AT] = System.currentTimeMillis().toString()
        }
    }

    /** 读缓存的计划列表；没有缓存（或缓存损坏）时返回空列表。 */
    suspend fun cachedPlans(): List<PlanSnapshot> {
        val raw = context.settingsDataStore.data.first()[Keys.CACHED_PLANS] ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<CachedPlan>>(raw).map {
                PlanSnapshot(it.id, it.title, it.time, it.medicines)
            }
        }.getOrElse { emptyList() }
    }
}
