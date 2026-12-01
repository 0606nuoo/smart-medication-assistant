package com.smartmedication.assistant.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smartmedication.assistant.alarm.PendingSnooze
import com.smartmedication.assistant.alarm.PlanSnapshot
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.PlanSyncState
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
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
class LocalStore(
    /**
     * 底层存储。
     *
     * ⚠️ **注入进来是为了能在 JVM 单测里跑真行为**（`DataStore` 是个接口，
     * 可以塞一个内存替身）。生产环境用的是 [Context.localDataStore]——
     * 「一个存储一个主人」那条规矩没变：这个对象仍然只在 `AppContainer` 里创建。
     */
    private val dataStore: DataStore<Preferences>,
    /**
     * 解码与共享流用的作用域。
     *
     * 必须是 **IO 调度器**：整库 JSON 解码是重活，在主线程做会掉帧。
     * 生产环境注入的是 `AppContainer.appScope`（`Dispatchers.IO`）。
     */
    private val scope: CoroutineScope,
    /**
     * 解码函数。默认走 [Companion.decode]。
     *
     * 注入它只是为了**能数解码次数**（单测要证明「一次写盘只解码一次」）。
     */
    private val decode: (String?) -> LocalDb = { Companion.decode(it) },
) : LocalDbGateway {

    /**
     * 生产用的构造：真 Context + 真 DataStore + 应用级 IO 作用域。
     *
     * ⚠️ **「一个存储一个主人」**：这个对象仍然只在 `AppContainer` 里创建，
     * 界面不要自己 new。
     */
    constructor(
        context: Context,
        scope: CoroutineScope,
    ) : this(
        dataStore = context.applicationContext.localDataStore,
        scope = scope,
    )

    private object Keys {
        val LOCAL_DB = stringPreferencesKey("local_db")
    }

    /**
     * **整份本地库的流**。
     *
     * ⚠️ **用 `shareIn` 而不是 `stateIn`**：
     * `stateIn` 带一个**初始值** → 订阅的瞬间就会发一个「空库」出去 →
     * 首页首帧变成 `Ready(空)` → 界面说「今日无服药计划」——
     * 那是**替老人断言**一件还没确定的事。假终态比慢一拍严重得多。
     *
     * `shareIn` **没有初始值**：订阅之前一个值都不发，首帧只能是 `Loading`。
     *
     * 共享的另一个好处：**一次写盘只解码一次**。
     * 原来 `plans` 与 `records` 各自订阅 `db` → 每次写盘触发**两次**整库解码，
     * 而且都在主线程（`map` 跟随收集者的上下文）。
     */
    val db: SharedFlow<LocalDb> =
        dataStore.data
            .map { prefs -> decode(prefs[Keys.LOCAL_DB]) }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)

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
     *
     * ⚠️ **读的是原始 prefs，不是共享流**：共享流里那份可能过期，
     * 而这里必须读到**当下**磁盘上的内容——否则会覆盖用户刚做的修改。
     */
    override suspend fun mutate(block: (LocalDb) -> LocalDb): LocalDb {
        var result: LocalDb = LocalDb()
        dataStore.edit { prefs ->
            val current = decode(prefs[Keys.LOCAL_DB])
            result = block(current)
            prefs[Keys.LOCAL_DB] = encode(result)
        }
        return result
    }

    /**
     * 读一份**新鲜**的快照。
     *
     * ⚠️ **这里必须绕开共享流**（不能写 `db.first()`）：
     * 共享流带 `replay = 1`，`first()` 拿到的可能是**过期**的那份——
     * 而同步引擎与闹钟重排都靠它判断「计划变没变」。
     * 读到旧快照 = **覆盖用户在这期间刚做的修改**。
     *
     * 所以这里直接读磁盘：绕开共享流，也顺带绕开了「共享流正在解码中」的时刻。
     */
    override suspend fun snapshot(): LocalDb =
        decode(dataStore.data.first()[Keys.LOCAL_DB])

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
     * 还没到期的「稍后提醒」。
     *
     * 系统闹钟表在重启 / 强停 / 应用更新之后是空的 → 那次稍后提醒会丢。
     * 推延时刻落了盘，这里就能把它**重建**出来（见 [toPendingSnoozes]）。
     */
    suspend fun pendingSnoozes(now: Long = System.currentTimeMillis()): List<PendingSnooze> {
        val current = snapshot()
        return toPendingSnoozes(plans = current.plans, records = current.records, now = now)
    }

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

/**
 * 还没到期的「稍后提醒」——**系统闹钟表被清空后要靠它重建**。
 *
 * 手机重启 / 应用被强停 / 应用更新之后，系统里的闹钟全没了。
 * 只存了相对量「推迟 10 分钟」是重建不出来的（不知道是从哪一刻推的），
 * 必须有**绝对时刻**（`snoozeUntil`）才能把那次提醒重新排回去。
 *
 * ⚠️ **过期的不重建**：那次提醒已经响过了，再排一次 = 同一顿药两次通知。
 * ⚠️ **没有推延时刻的不重建**：老版本写的记录只有相对量，重建不出来。
 */
internal fun toPendingSnoozes(
    plans: List<LocalPlanEntity>,
    records: List<LocalRecordEntity>,
    now: Long,
): List<PendingSnooze> {
    // 复用排闹钟用的那份快照映射：**PlanSnapshot 只有一处构造**，
    // 不用在这里把 localId/title/time/medicines/repeat 再抄一遍。
    // 顺带把墓碑（待删除的计划）滤掉——计划已经删了，提醒不该再响。
    val plansById = toAlarmSnapshots(plans).associateBy { it.localId }
    return records
        // 只有「稍后提醒」的待完成记录才对应一次待发的提醒。
        .filter { it.op == RecordOp.SNOOZE && it.status == DoseStatus.PENDING }
        .mapNotNull { record ->
            val triggerAt = record.snoozeUntil ?: return@mapNotNull null
            if (triggerAt <= now) return@mapNotNull null
            val plan = plansById[record.planLocalId] ?: return@mapNotNull null
            PendingSnooze(
                plan = plan,
                triggerAt = triggerAt,
                // 这一顿归属的那一天：用来判断「被顶替的是不是今天这一顿」。
                occurrenceDate = record.date,
            )
        }
}
