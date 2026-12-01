package com.smartmedication.assistant.data.local

import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.RecordOp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「还没到期的稍后提醒」——**系统闹钟表被清空后要靠它重建**。
 *
 * 手机重启 / 应用被强停 / 应用更新之后，系统里的闹钟全没了。
 * 只存了相对量「推迟 10 分钟」是重建不出来的（不知道是从哪一刻推的），
 * 必须有**绝对时刻**（`snoozeUntil`）才能把那次提醒重新排回去。
 */
class LocalStoreTest {

    private val plan = LocalPlanEntity(localId = 1L, title = "早间服药", time = "08:00")

    private fun snoozeRecord(
        planLocalId: Long = 1L,
        snoozeUntil: Long? = NOW + 10 * 60_000L,
        status: DoseStatus = DoseStatus.PENDING,
        op: RecordOp = RecordOp.SNOOZE,
    ) = LocalRecordEntity(
        localId = 5L,
        planLocalId = planLocalId,
        date = "2026-12-01",
        time = "08:00",
        status = status,
        op = op,
        delayMinutes = 10,
        snoozeUntil = snoozeUntil,
    )

    @Test
    fun `还没到期的稍后提醒要能重建`() {
        val pending = toPendingSnoozes(
            plans = listOf(plan),
            records = listOf(snoozeRecord()),
            now = NOW,
        )

        assertEquals(1, pending.size)
        assertEquals(NOW + 10 * 60_000L, pending.single().triggerAt)
        assertEquals(1L, pending.single().plan.localId)
    }

    @Test
    fun `已经过了的稍后提醒不重建`() {
        // 那次提醒已经响过了；再排一次 = 同一顿药两次通知。
        val pending = toPendingSnoozes(
            plans = listOf(plan),
            records = listOf(snoozeRecord(snoozeUntil = NOW - 1_000L)),
            now = NOW,
        )

        assertTrue("过期的不该重建", pending.isEmpty())
    }

    @Test
    fun `确认服用之后不再重建`() {
        val pending = toPendingSnoozes(
            plans = listOf(plan),
            records = listOf(snoozeRecord(status = DoseStatus.COMPLETED)),
            now = NOW,
        )

        assertTrue("吃完了就没有稍后提醒了", pending.isEmpty())
    }

    @Test
    fun `没有推延时刻的旧记录不重建`() {
        // 老版本写的记录只有相对量，没有绝对时刻 → 重建不出来，也就不重建。
        val pending = toPendingSnoozes(
            plans = listOf(plan),
            records = listOf(snoozeRecord(snoozeUntil = null)),
            now = NOW,
        )

        assertTrue(pending.isEmpty())
    }

    @Test
    fun `计划已经没了的稍后提醒不重建`() {
        val pending = toPendingSnoozes(
            plans = emptyList(),
            records = listOf(snoozeRecord()),
            now = NOW,
        )

        assertTrue("没有计划就没法排闹钟", pending.isEmpty())
    }

    companion object {
        private const val NOW = 1_763_000_000_000L
    }
}
