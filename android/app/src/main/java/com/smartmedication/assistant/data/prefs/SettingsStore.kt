package com.smartmedication.assistant.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sma_settings",
)

/**
 * 一个计划的闹钟状态。
 *
 * 有了它，客户端才知道"这个计划今天响过没有、排到什么时候"——
 * 没有它就会出两类要命的错：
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
    /**
     * 排这个闹钟时的**重复规则指纹**（`RepeatRule.key()`）。
     *
     * 为什么必须有它：`resolveTrigger` 的规矩是「已排的还在未来就保持它」，
     * 这条规矩对**改过重复规则**的计划会咬人——老规则排的是明天 08:00，
     * 新规则算出的是下周三，`existing < candidate` → 保留旧的 → 明天照响，
     * 而那天根本不是服药日。改了规则就按新算的排（与「计划改了时间」同一待遇）。
     *
     * 指纹必须包含**全部**影响排程的字段：类型 + 星期 + 间隔 + **开始日** + **结束日**。
     * 漏了结束日，用户把结束日期从 12-31 改成 11-30 → 指纹不变 →
     * **已过期的计划还在响**。
     *
     * ⚠️ **用 String，不要用 enum**：`SettingsStore` 的 Json 没开
     * `coerceInputValues`，未知枚举值会让**整张闹钟状态表** decode 失败 →
     * 空表 → 所有闹钟当作「没排过」全量重排。
     *
     * 老状态读出来是 `""`（不等于任何计划的指纹）→ 自然判成「规则变了」→ 重排一次。
     */
    val repeatKey: String = "",
)

/**
 * 本地设置与**闹钟所需的本地状态**。
 *
 * - **设置**：字号档位、稍后提醒分钟数、提醒开关——真正属于设备/用户的偏好。
 * - **闹钟状态**：每个计划排到什么时候。存它的理由很硬：系统重启后闹钟表是空的，
 *   那时如果恰好读不到本地库，就等于"重启手机后再也不提醒"——
 *   对一个服药 App 来说这是最不能接受的失败。
 *
 * **注意**：服药计划与记录**不在这里**——它们在 `data/local/` 的本地库里
 * （那个库才是事实来源）。这里只放"偏好"与"闹钟调度状态"。
 *
 * **一个存储一个主人**：这个类只在 `AppContainer` 里创建。
 */
class SettingsStore(private val context: Context) {

    private object Keys {
        val FONT_SCALE = intPreferencesKey("font_scale")
        val SNOOZE_MINUTES = intPreferencesKey("snooze_minutes")
        val REMINDERS_ENABLED = intPreferencesKey("reminders_enabled")
        val ALARM_STATE = stringPreferencesKey("alarm_state")
        val ALARM_STATE_VERSION = intPreferencesKey("alarm_state_version")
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

    // ---------- 闹钟状态 ----------

    /**
     * 读闹钟状态。
     *
     * **键是本地计划 id**（`Long`）。旧版本的键是**后端 plan id**——
     * 两种 id 混在一起会拿远端 id 去 cancel 一个本地 id 的闹钟，排出来的闹钟
     * 全是错的。所以带一个版本号：版本不对就**清空**旧状态，重新排一遍。
     */
    suspend fun alarmState(): Map<Long, AlarmStateEntry> {
        val prefs = context.settingsDataStore.data.first()
        val version = prefs[Keys.ALARM_STATE_VERSION] ?: 0
        if (version < ALARM_STATE_VERSION) {
            // 旧格式（键是远端 id）：整个丢掉。丢掉是安全的——闹钟会被重新排一遍，
            // 留着旧数据才是危险的。
            context.settingsDataStore.edit {
                it.remove(Keys.ALARM_STATE)
                it[Keys.ALARM_STATE_VERSION] = ALARM_STATE_VERSION
            }
            return emptyMap()
        }
        val raw = prefs[Keys.ALARM_STATE] ?: return emptyMap()
        return runCatching {
            SettingsStore.json.decodeFromString<Map<String, AlarmStateEntry>>(raw).mapKeys {
                it.key.toLongOrNull() ?: -1L
            }.filterKeys { it >= 0L }
        }.getOrElse { emptyMap() }
    }

    suspend fun saveAlarmState(state: Map<Long, AlarmStateEntry>) {
        val encoded = SettingsStore.json.encodeToString(state.mapKeys { it.key.toString() })
        context.settingsDataStore.edit {
            it[Keys.ALARM_STATE] = encoded
            it[Keys.ALARM_STATE_VERSION] = ALARM_STATE_VERSION
        }
    }

    /**
     * 闹钟状态的**流**版本。
     *
     * 给首页用：它要「今天响过提醒」的那些计划，好让那一行
     * **无视时钟一律进得去**（见 `HomeData.remindedPlanIds`）。
     *
     * ⚠️ **只读**：版本不对（旧格式的键是远端 id）时返回空表，
     * 但**不在这里做清理**——清理要写盘，由 [alarmState] 那条写路径去做。
     * 这里是给界面看的读路径，不该有副作用。
     */
    fun alarmStateFlow(): Flow<Map<Long, AlarmStateEntry>> =
        context.settingsDataStore.data.map { prefs ->
            val version = prefs[Keys.ALARM_STATE_VERSION] ?: 0
            if (version < ALARM_STATE_VERSION) return@map emptyMap()
            val raw = prefs[Keys.ALARM_STATE] ?: return@map emptyMap()
            runCatching {
                SettingsStore.json.decodeFromString<Map<String, AlarmStateEntry>>(raw).mapKeys {
                    it.key.toLongOrNull() ?: -1L
                }.filterKeys { it >= 0L }
            }.getOrElse { emptyMap() }
        }

    companion object {
        /**
         * 闹钟状态表用的 Json。
         *
         * ⚠️ **没开 `coerceInputValues`**：未知枚举值会让**整张表** decode 失败 →
         * `runCatching` → 空表 → 所有闹钟当作「没排过」全量重排。
         * 所以闹钟状态里的字段**一律用 String / Long / 布尔**，别用 enum。
         *
         * 放在 companion 里是为了**能在 JVM 单测里用同一个实例验解码**。
         */
        internal val json = Json { ignoreUnknownKeys = true }

        /**
         * 闹钟状态表的版本。
         *
         * 2 = 键从「后端 plan id」换成「本地计划 id」。
         * 读到旧版本就清空（清空是安全的：闹钟会被重新排一遍，
         * 留着旧数据才是危险的）。
         */
        const val ALARM_STATE_VERSION = 2
    }
}
