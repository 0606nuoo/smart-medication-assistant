package com.smartmedication.assistant.ui.records

import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.model.DoseRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 记录折叠。
 *
 * 折叠的键是 **(时刻, 计划名)** 而不是只有时刻：两条计划都在 08:00 吃药时，
 * 只按时刻折叠会把其中一条**吃掉**——老人会以为今天只吃一种药。
 */
class RecordsFoldTest {

    @Test
    fun `同一时刻的不同计划都要留下`() {
        val records = listOf(
            DoseRecord("08:00", "早餐药", DoseStatus.COMPLETED),
            DoseRecord("08:00", "降压药", DoseStatus.PENDING),
        )

        val folded = records.foldByTime()

        assertEquals(2, folded.size)
        assertEquals(listOf("早餐药", "降压药"), folded.map { it.title })
    }

    @Test
    fun `同一个计划的重复记录折叠成一条 取状态最好的`() {
        // snooze 之后再 confirm：后端留下两条同日记录。
        // 原样显示就是"08:00 待完成"和"08:00 已完成"两行，老人会以为要吃两次。
        val records = listOf(
            DoseRecord("08:00", "早餐药", DoseStatus.PENDING),
            DoseRecord("08:00", "早餐药", DoseStatus.COMPLETED),
        )

        val folded = records.foldByTime()

        assertEquals(1, folded.size)
        assertEquals(DoseStatus.COMPLETED, folded.single().status)
    }

    @Test
    fun `按时刻排序`() {
        val records = listOf(
            DoseRecord("20:00", "晚间服药", DoseStatus.PENDING),
            DoseRecord("08:00", "早餐药", DoseStatus.PENDING),
        )

        val folded = records.foldByTime()

        assertEquals(listOf("08:00", "20:00"), folded.map { it.time })
    }

    @Test
    fun `折叠进来的记录里有未核对的就标成未核对`() {
        // 宁可提醒，不要漏：漏标一次「未核对」，老人就以为这一顿核对过了。
        val records = listOf(
            DoseRecord("08:00", "早餐药", DoseStatus.COMPLETED, verified = true),
            DoseRecord("08:00", "早餐药", DoseStatus.COMPLETED, verified = false),
        )

        val folded = records.foldByTime()

        assertEquals(1, folded.size)
        assertFalse("有一条没核对过，折叠结果就不能说核对过了", folded.single().verified)
    }

    @Test
    fun `全都核对过就还是核对过`() {
        val records = listOf(
            DoseRecord("08:00", "早餐药", DoseStatus.COMPLETED, verified = true),
            DoseRecord("08:00", "早餐药", DoseStatus.DELAYED, verified = true),
        )

        val folded = records.foldByTime()

        assertTrue(folded.single().verified)
    }

    @Test
    fun `待完成的记录不算未核对`() {
        // pending 是「还没吃」，不是「漏核对」——别混为一谈。
        val records = listOf(
            DoseRecord("08:00", "早餐药", DoseStatus.PENDING, verified = false),
            DoseRecord("08:00", "早餐药", DoseStatus.COMPLETED, verified = true),
        )

        val folded = records.foldByTime()

        assertEquals(DoseStatus.COMPLETED, folded.single().status)
        assertTrue(folded.single().verified)
    }
}
