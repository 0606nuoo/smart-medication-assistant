package com.smartmedication.assistant.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smartmedication.assistant.alarm.PlanSnapshot
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.localDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sma_local",
)

/**
 * **本地库**：服药计划与服药记录的**唯一事实来源**。
 *
 * 为什么是本地而不是后端：老人在没网的地方也要能看见今天该吃什么药、
 * 改了时间也能存下来。"看到的是旧数据"这个顾虑，
 * 用「本地就是最新的」来化解——后端降级成远端镜像。
 *
 * 存储形态：DataStore（Preferences）+ **单 key 存整份 JSON 文档**。
 * 单 key 的好处是一次 `edit{}` 就是一次原子文件替换，
 * 对账时"计划与记录一起变"能一次落库，不会出现半截状态。
 *
 * **一个存储一个主人**：这个类只在 `AppContainer` 里创建。
 * DataStore 的单写者保证是**按文件**的（`preferencesDataStore` 委托是进程内单例），
 * 多建对象不会写坏文件——但"两处各自维护状态"是真的 bug，所以别那么写。
 */
class LocalStore(context: Context) : LocalDbGateway {

    private val appContext: Context = context.applicationContext

    private object Keys {
        val LOCAL_DB = stringPreferencesKey("local_db")
    }

    /** 整份本地库的流。 */
    val db: Flow<LocalDb> =
        appContext.localDataStore.data.map { decode(it[Keys.LOCAL_DB]) }

    /** 计划（**不含墓碑**：墓碑是同步用的中间态，界面不该看见）。 */
    val plans: Flow<List<LocalPlan>> = db.map { current ->
        current.plans
            .filter { it.syncState != PlanSyncState.PENDING_DELETE }
            .map { it.toDomain() }
    }

    /** 记录。 */
    val records: Flow<List<LocalDoseRecord>> = db.map { current ->
        current.records.map { it.toDomain() }
    }

    /**
     * 读-改-写一次完成，**返回改完之后的那份库**。
     *
     * `block` 在 DataStore 的写锁内执行，所以「读出来 → 改 → 写回去」不会
     * 丢掉并发的另一笔修改。所有本地改动都走这里，不要自己 `edit`。
     */
    override suspend fun mutate(block: (LocalDb) -> LocalDb): LocalDb {
        var result: LocalDb = LocalDb()
        appContext.localDataStore.edit { prefs ->
            val current = decode(prefs[Keys.LOCAL_DB])
            result = block(current)
            prefs[Keys.LOCAL_DB] = encode(result)
        }
        return result
    }

    /** 读一份快照。 */
    override suspend fun snapshot(): LocalDb = db.first()

    /** 按本地 id 找一条计划。 */
    suspend fun plan(localId: Long): LocalPlan? =
        snapshot().plans.firstOrNull { it.localId == localId }?.toDomain()

    /**
     * 排闹钟用的快照。
     *
     * **本地库就是闹钟的调度输入**——以前这里存的是"从后端拉下来的副本"，
     * 现在不需要了：本地库自己就是最新的。
     */
    suspend fun alarmSnapshots(): List<PlanSnapshot> =
        toAlarmSnapshots(snapshot().plans)

    /**
     * 解析本地库。
     *
     * **坏 JSON 返回空库，不抛异常**：本地库坏了不该让 App 崩掉。
     * 而且清库之后第一次联网同步会把后端的计划导回来——
     * 这是"本地优先 + 远端镜像"的天然自愈能力。
     */
    companion object {

        private val json = Json {
            ignoreUnknownKeys = true
            // 未知枚举值（比如后端将来加了新状态）落到属性默认值，
            // 而不是让整份库读不出来。
            coerceInputValues = true
            encodeDefaults = true
        }

        /** 纯函数，好让 JVM 单测直接测（不用起 DataStore）。 */
        fun decode(raw: String?): LocalDb {
            if (raw.isNullOrBlank()) return LocalDb()
            val decoded = runCatching { json.decodeFromString<LocalDb>(raw) }
                .getOrElse { error ->
                    // 写一行日志：本地库坏了要能查。
                    //
                    // **只记异常类型，不记异常消息**：解码异常的 message 里会带出
                    // 出错那段的 JSON 片段，而本地库存的是**服药计划与服药记录**
                    // （健康数据）——把它写进 logcat 等于把病情泄给任何能读日志的人。
                    // `android.util.Log` 在 JVM 单测里会抛"未 mock"，
                    // 所以包一层——日志失败不该把解码也带崩。
                    runCatching {
                        android.util.Log.w(
                            "LocalStore",
                            "本地库损坏，按空库处理：${error::class.java.simpleName}",
                        )
                    }
                    LocalDb()
                }
            return checkSchemaVersion(decoded)
        }

        /**
         * 版本对不上就按空库处理。
         *
         * 本地库是**权威来源**，读不懂结构时不能猜——猜错了就是给老人显示
         * 一份"今天不用吃药"的假数据。清空之后第一次联网同步会把后端的计划
         * 导回来，这是远端镜像的天然自愈能力。
         *
         * - **比当前新**：用户降级装了旧包，或数据来自更新的备份。结构读不懂。
         * - **比当前旧**：以后 [LocalDb.SCHEMA_VERSION] 涨上去时，老数据要在这里
         *   **迁移**成新结构——迁移点就是这一行，别把老数据当坏数据丢掉。
         *   现在只有 v1，不存在更旧的版本，所以两种情况都按空库处理。
         */
        private fun checkSchemaVersion(db: LocalDb): LocalDb {
            if (db.schemaVersion == LocalDb.SCHEMA_VERSION) return db
            runCatching {
                android.util.Log.w(
                    "LocalStore",
                    "本地库版本对不上，按空库处理：读到的 ${db.schemaVersion}，" +
                        "当前 ${LocalDb.SCHEMA_VERSION}",
                )
            }
            return LocalDb()
        }

        /** 编码（对称于 [decode]）。 */
        fun encode(db: LocalDb): String = json.encodeToString(db)
    }
}

/**
 * 本地计划 → 排闹钟用的快照。
 *
 * 抽成顶层函数是为了**能在 JVM 单测里直接验**（`LocalStore` 底下要
 * DataStore 与 Android Context，单测里起不来）。
 *
 * ⚠️ **重复规则必须带上**：排的是「下一个服药日」，不是固定明天。
 * 漏了它，每周的计划会**天天响**。
 */
internal fun toAlarmSnapshots(plans: List<LocalPlanEntity>): List<PlanSnapshot> =
    plans
        .filter { it.syncState != PlanSyncState.PENDING_DELETE }
        .map {
            PlanSnapshot(
                localId = it.localId,
                title = it.title,
                time = it.time,
                medicines = it.medicines.map { m -> "${m.name} × ${m.count}" },
                repeat = it.repeat,
            )
        }
