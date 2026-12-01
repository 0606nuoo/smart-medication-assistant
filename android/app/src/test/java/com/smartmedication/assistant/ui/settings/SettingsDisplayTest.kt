package com.smartmedication.assistant.ui.settings

import com.smartmedication.assistant.data.sync.SyncStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置页「立即同步」那一行的文案与可点性。
 *
 * ⚠️ **正在同步时要有反馈**：老人点了「立即同步」之后，
 * 如果界面毫无变化，他会以为没点着——于是连点，
 * 或者干脆去找别的地方。
 *
 * 抽成纯函数是为了能在 JVM 单测里钉住它们：
 * 这些话是给老人看的，写错了没人会拦。
 */
class SettingsDisplayTest {

    @Test
    fun `正在同步时副标题说正在同步`() {
        assertEquals("正在同步…", syncRowSubtitle(SyncStatus(running = true)))
    }

    @Test
    fun `有待同步项时显示还有几项`() {
        assertEquals("3 项待同步", syncRowSubtitle(SyncStatus(pendingCount = 3)))
    }

    @Test
    fun `没有待同步项时显示已全部同步`() {
        assertEquals("已全部同步", syncRowSubtitle(SyncStatus()))
    }

    @Test
    fun `正在同步时不能再点一次`() {
        // ⚠️ 正在同步的那一瞬间再点一次 = 并发跑两轮同步，
        // 白打后端，还可能让「待同步」计数闪一下。
        assertFalse(canTriggerSync(SyncStatus(running = true)))
        assertTrue(canTriggerSync(SyncStatus()))
    }
}
