package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.RecordOp
import com.smartmedication.assistant.domain.model.LocalPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

/**
 * 写一条服药记录时，**推延时刻跟不跟着走**。
 *
 * 推延时刻（`snoozeUntil`）是「这一顿被推到了几点」——只在本机，
 * 不进远端镜像（后端那个 `next_reminder_time` 是服务端时钟，按本机时区解释会差一个时区）。
 *
 * 但它得**落盘**：
 * - 不落盘，首页就不知道下一次服药是 08:10 还是 08:00；
 * - 不落盘，手机重启后那次稍后提醒就**重建不出来**（系统闹钟表在重启后是空的）。
 */
class RecordFactoryTest {

    private val plan = LocalPlan(
        localId = 1L,
        title = "早间服药",
        time = "08:00",
        medicines = emptyList(),
    )

    private val now = LocalDateTime.of(2026, 12, 1, 8, 0)

    private val triggerAt = 1_763_000_000_000L

    @Test
    fun `稍后提醒把推延时刻一起写进记录`() {
        val record = buildRecordEntity(
            plan = plan,
            status = DoseStatus.PENDING,
            op = RecordOp.SNOOZE,
            delayMinutes = 10,
            verified = false,
            now = now,
            snoozeUntil = triggerAt,
        )

        assertEquals(triggerAt, record.snoozeUntil)
        assertEquals(RecordOp.SNOOZE, record.op)
        assertEquals("稍后提醒不是「延迟完成」", DoseStatus.PENDING, record.status)
        assertEquals("记录里的时刻是**原定**时刻", "08:00", record.time)
    }

    @Test
    fun `确认服用不带推延时刻`() {
        val record = buildRecordEntity(
            plan = plan,
            status = DoseStatus.COMPLETED,
            op = RecordOp.CONFIRM,
            delayMinutes = null,
            verified = true,
            now = now,
            snoozeUntil = null,
        )

        assertNull("吃完了就没有「推迟」这回事了", record.snoozeUntil)
        assertNotNull("确认时刻要写上", record.confirmTime)
    }
}
