package com.smartmedication.assistant.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smartmedication.assistant.alarm.PlanSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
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
 * 一个计划的闹钟状态。
 *
 * 有了它，客户端才知道"这个计划今天响过没有、排到什么时候"——
 * 没有它就会出现两类要命的错：
 * - 08:00:30 打开 App，把今天 08:00 那一顿重排到明天（**今天的药被静默跳过**）；
 * - 重排时把已经排好的、还没触发的闹钟往后推（等于**主动取消**了今天的提醒）。
 */
@Serializable
data class AlarmStateEntry(
    /** 排闹钟时用的计划时间（`HH:mm`）。与计划当前时间不一致 = 计划改过时间，要重排。 */
    val scheduledTime: String,
    /** 我们排到的时刻（epoch millis）。 */
    val nextTriggerAt: Long,
    /** 今天是否已经处理过（响过铃或已确认），`yyyy-MM-dd`；null = 今天还没处理。 */
    val handledDate: String? = null,
)

/**
 * 本地设置与**闹钟所需的本地状态**。
 *
 * - **设置**：字号档位、稍后提醒分钟数、提醒开关——真正属于设备/用户的偏好。
 * - **闹钟快照 + 闹钟状态**：上次同步到的计划列表、每个计划排到什么时候。
 *   这不是"给界面看的业务数据缓存"（界面上的数据一律现拉后端），
 *   而是**闹钟的调度输入**。存它的理由很硬：系统重启后闹钟表是空的，
 *   那时如果恰好连不上后端，没有快照就等于"重启手机后再也不提醒"——
 *   对一个服药 App 来说这是最不能接受的失败。
 */
class SettingsStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val FONT_SCALE = intPreferencesKey("font_scale")
        val SNOOZE_MINUTES = intPreferencesKey("snooze_minutes")
        val REMINDERS_ENABLED = intPreferencesKey("reminders_enabled")
        val CACHED_PLANS = stringPreferencesKey("cached_plans")
        val ALARM_STATE = stringPreferencesKey("alarm_state")
    }

    // ---------- 设置 ----------

    /** 字号缩放档位（百分比）：100 / 115 / 130。 */
    suspend fun fontScalePercent(): Int =
        context.settingsDataStore.data.first()[Keys.FONT_SCALE] ?: 100

    fun fontScalePercentFlow(): Flow<Int> =
        context.settingsDataStore.data.map { it[Keys.FONT_SCALE] ?: 100 }

    suspend fun setFontScalePercent(percent: Int) {
        context.settingsDataStore.edit { it[Keys.FONT_SCALE] = percent }
    }

    /** 稍后提醒的分钟数。 */
    suspend fun snoozeMinutes(): Int =
        context.settingsDataStore.data.first()[Keys.SNOOZE_MINUTES] ?: 10

    fun snoozeMinutesFlow(): Flow<Int> =
        context.settingsDataStore.data.map { it[Keys.SNOOZE_MINUTES] ?: 10 }

    suspend fun setSnoozeMinutes(minutes: Int) {
        context.settingsDataStore.edit { it[Keys.SNOOZE_MINUTES] = minutes }
    }

    /** 提醒总开关。关掉之后不再排任何闹钟。 */
    suspend fun remindersEnabled(): Boolean =
        context.settingsDataStore.data.first()[Keys.REMINDERS_ENABLED] != 0

    fun remindersEnabledFlow(): Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.REMINDERS_ENABLED] != 0 }

    suspend fun setRemindersEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.REMINDERS_ENABLED] = if (enabled) 1 else 0 }
    }

    // ---------- 闹钟快照 ----------

    suspend fun saveCachedPlans(plans: List<PlanSnapshot>) {
        val cached = plans.map { CachedPlan(it.id, it.title, it.time, it.medicines) }
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.CACHED_PLANS] = json.encodeToString(cached)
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

    // ---------- 闹钟状态 ----------

    suspend fun alarmState(): Map<Int, AlarmStateEntry> {
        val raw = context.settingsDataStore.data.first()[Keys.ALARM_STATE] ?: return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, AlarmStateEntry>>(raw).mapKeys {
                it.key.toIntOrNull() ?: -1
            }.filterKeys { it >= 0 }
        }.getOrElse { emptyMap() }
    }

    suspend fun saveAlarmState(state: Map<Int, AlarmStateEntry>) {
        val encoded = json.encodeToString(state.mapKeys { it.key.toString() })
        context.settingsDataStore.edit { it[Keys.ALARM_STATE] = encoded }
    }
}
