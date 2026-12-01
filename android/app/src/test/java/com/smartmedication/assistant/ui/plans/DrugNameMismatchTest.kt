package com.smartmedication.assistant.ui.plans

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 药名与「照片上读到的药名」的比对。
 *
 * **纯函数**，三态必须分得开 —— 塌成两态就会出真 bug：
 * - `null`（没跑识别）→ 放行
 * - `""`（跑了但没读出）→ 拦
 */
class DrugNameMismatchTest {

    @Test
    fun `没跑过识别时放行`() {
        // read == null = 没跑识别 → 没有「照片上读到的名字」可比。
        // 编辑老计划时就是这种情况（本地库里没有 readName），
        // 要是这里拦下来，老人连改个数量都做不到。
        assertNull(drugNameMismatch("阿司匹林肠溶片", null))
        assertNull(drugNameMismatch("", null))
    }

    @Test
    fun `一致时放行`() {
        assertNull(drugNameMismatch("阿司匹林肠溶片", "阿司匹林肠溶片"))
    }

    @Test
    fun `首尾空白不算不一致`() {
        assertNull(drugNameMismatch("  阿司匹林肠溶片  ", "阿司匹林肠溶片"))
        assertNull(drugNameMismatch("阿司匹林肠溶片", "  阿司匹林肠溶片  "))
    }

    @Test
    fun `不一致时拦下并说清两个名字`() {
        val message = drugNameMismatch("阿司匹林肠溶片", "布洛芬缓释胶囊")

        assertNotNull("药名对不上就该拦", message)
        assertEquals(
            "提示要说清照片上的是哪个、填的是哪个",
            "照片上的药名是「布洛芬缓释胶囊」，与您填的「阿司匹林肠溶片」不一致，请重新拍照或修改药名",
            message,
        )
    }

    @Test
    fun `差一个字也算不一致`() {
        // 「阿司匹林」与「阿司匹林肠溶片」不是同一个东西 ——
        // 差一点就可能吃错药，所以逐字比。
        assertNotNull(drugNameMismatch("阿司匹林", "阿司匹林肠溶片"))
        assertNotNull(drugNameMismatch("阿司匹林肠溶片", "阿司匹林"))
    }

    @Test
    fun `没读出药名时拦下`() {
        // read == "" = 跑了识别但照片上没药名。
        // 这跟「没跑识别」（null）是两回事，不能放行。
        assertEquals(
            "没认出药名，请拍一张能看清药名的照片",
            drugNameMismatch("阿司匹林肠溶片", ""),
        )
    }

    @Test
    fun `只有空白的读数也算没读出`() {
        assertEquals(
            "没认出药名，请拍一张能看清药名的照片",
            drugNameMismatch("阿司匹林肠溶片", "   "),
        )
    }
}
