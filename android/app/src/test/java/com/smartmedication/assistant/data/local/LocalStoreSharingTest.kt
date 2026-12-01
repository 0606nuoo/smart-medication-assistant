package com.smartmedication.assistant.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 本地库的**读路径**护栏。
 *
 * 这三条是「本地库读路径离开主线程」那次改造的核心不变式：
 *
 * 1. **共享流不产生初始空值**。用 `stateIn` 的话它带一个初始值，
 *    首页首帧就会变成 `Ready(空库)` → 界面说「今日无服药计划」——
 *    那是**替老人断言**一件还没确定的事（假终态比慢一拍严重得多）。
 *    `shareIn` 没有初始值，首帧只能是 `Loading`。
 * 2. **`snapshot()` 读到的是磁盘上的最新值**，不是共享流里那份可能过期的 replay。
 *    同步引擎与闹钟重排都拿 `snapshot()`——拿旧快照会**覆盖用户刚做的修改**。
 * 3. **一次写盘只解码一次**。原来 `plans` 与 `records` 各自订阅 `db`，
 *    每次写盘触发**两次**整库 JSON 解码，都在主线程。
 *
 * 这些用**真的 DataStore 接口**（它是个 interface，可以注入替身）跑，
 * 不是读源码断言——读源码只能证明「代码长这样」，证明不了「行为是这样」。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalStoreSharingTest {

    /** 内存里的 DataStore 替身：模拟磁盘上的那一份 preferences。 */
    private class FakeDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())

        override val data: Flow<Preferences> = state

        override suspend fun updateData(
            transform: suspend (Preferences) -> Preferences,
        ): Preferences {
            val next = transform(state.value)
            state.value = next
            return next
        }

        /** 模拟「有人写了库」。 */
        fun put(value: String) {
            state.value = state.value.toMutablePreferences().apply {
                set(stringPreferencesKey("local_db"), value)
            }
        }
    }

    private fun store(
        fake: FakeDataStore,
        scope: CoroutineScope,
        decodeCount: IntArray = intArrayOf(0),
    ): LocalStore = LocalStore(
        dataStore = fake,
        scope = scope,
        decode = { raw ->
            decodeCount[0] += 1
            LocalStore.decode(raw)
        },
    )

    @Test
    fun `共享流的首个值就是磁盘上的真实内容`() = runTest {
        val fake = FakeDataStore()
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val local = store(fake, scope)

        // 先往磁盘上写点东西。
        val db = LocalDb(
            plans = listOf(
                LocalPlanEntity(localId = 1L, title = "早间服药", time = "08:00"),
            ),
            nextLocalId = 2L,
        )
        fake.put(LocalStore.encode(db))

        // 订阅的瞬间拿到的**就是磁盘上那份**，不是凭空捏出来的空库。
        //
        // ⚠️ 用 `stateIn` 的话这里会拿到 `initialValue`（空库）——
        // 首页首帧变成 `Ready(空)` → 界面说「今日无服药计划」，
        // 那是**替老人断言**一件还没确定的事。假终态比慢一拍严重得多。
        val first = local.db.first()

        assertEquals(
            "共享流的首个值必须是磁盘上的真实内容，不是凭空捏出来的空库——" +
                "空库会让首页显示「今日无服药计划」，那是替老人断言假事实",
            1,
            first.plans.size,
        )
        assertEquals("早间服药", first.plans.single().title)
    }

    @Test
    fun `snapshot_读到的是最新写入的内容`() = runTest {
        val fake = FakeDataStore()
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val local = store(fake, scope)

        val db = LocalDb(
            plans = listOf(
                LocalPlanEntity(localId = 1L, title = "早间服药", time = "08:00"),
            ),
            nextLocalId = 2L,
        )
        fake.put(LocalStore.encode(db))

        val snapshot = local.snapshot()

        assertEquals(1, snapshot.plans.size)
        assertEquals("早间服药", snapshot.plans.single().title)
        assertEquals(2L, snapshot.nextLocalId)
    }

    @Test
    fun `一次写盘只解码一次`() = runTest {
        val fake = FakeDataStore()
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val decodeCount = intArrayOf(0)
        val local = store(fake, scope, decodeCount)

        // 订阅两条流（首页就是这样：`plans` 与 `records` 都订阅 `db`）。
        val plansJob = scope.launch { local.plans.collect { } }
        val recordsJob = scope.launch { local.records.collect { } }

        // 等订阅真正建立起来（首次订阅会解码一次磁盘上的当前内容）。
        kotlinx.coroutines.yield()
        val before = decodeCount[0]

        val db = LocalDb(
            plans = listOf(
                LocalPlanEntity(localId = 1L, title = "早间服药", time = "08:00"),
            ),
            nextLocalId = 2L,
        )
        fake.put(LocalStore.encode(db))
        kotlinx.coroutines.yield()

        // 断言：两条流**共享**同一份解码结果，不各解一遍。
        assertEquals(
            "一次写盘只该新增一次解码——原来 plans 与 records 各自订阅 db，" +
                "每次写盘触发两次整库 JSON 解码，都在主线程",
            1,
            decodeCount[0] - before,
        )

        plansJob.cancel()
        recordsJob.cancel()
    }
}
