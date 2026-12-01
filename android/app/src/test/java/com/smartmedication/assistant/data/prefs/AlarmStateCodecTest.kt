package com.smartmedication.assistant.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 闹钟状态表的编解码。
 *
 * ⚠️ **这张表解不出来 = 所有闹钟当作「没排过」全量重排**——
 * 而「全量重排」会把每一条计划都当成新的排一遍，
 * 正在响的提醒可能被推走。所以解码必须稳。
 *
 * 钉住的两件事：
 *
 * 1. **老状态（没有 `repeatKey`）要能读出来**——字段有默认值，
 *    老数据读出来是 `""`（≠ 任何计划的指纹）→ 自然判成「规则变了」→ 重排一次。
 *    所以**不需要升 `ALARM_STATE_VERSION`**。
 * 2. **未知字段不能让整张表读不出来**（`ignoreUnknownKeys = true`），
 *    **未知枚举更不能**——所以表里的字段一律用 String / Long。
 */
class AlarmStateCodecTest {

    private fun encode(state: Map<Long, AlarmStateEntry>): String =
        SettingsStore.json.encodeToString(state.mapKeys { it.key.toString() })

    private fun decode(raw: String): Map<Long, AlarmStateEntry> =
        SettingsStore.json.decodeFromString<Map<String, AlarmStateEntry>>(raw)
            .mapKeys { it.key.toLongOrNull() ?: -1L }
            .filterKeys { it >= 0L }

    @Test
    fun `新旧状态都能往返`() {
        val state = mapOf(
            1L to AlarmStateEntry(
                scheduledTime = "08:00",
                nextTriggerAt = 1_762_000_000_000L,
                handledDate = "2026-11-04",
                repeatKey = "w|1,3,5|1||",
            ),
        )

        assertEquals(state, decode(encode(state)))
    }

    @Test
    fun `老状态没有 repeatKey 也能读出来`() {
        // 老版本写的 JSON 里没有 repeatKey 这个键。
        val raw = """{"1":{"scheduledTime":"08:00","nextTriggerAt":1762000000000,"handledDate":"2026-11-04"}}"""

        val entry = decode(raw).getValue(1L)

        assertEquals("", entry.repeatKey)
        assertEquals("08:00", entry.scheduledTime)
    }

    @Test
    fun `老状态的指纹是空串 不等于任何计划的指纹`() {
        // 空串 ≠ 任何规则的 key → 判成「规则变了」→ 重排一次。
        val raw = """{"1":{"scheduledTime":"08:00","nextTriggerAt":1762000000000}}"""

        assertTrue(decode(raw).getValue(1L).repeatKey.isEmpty())
    }

    @Test
    fun `未知字段不能让整张表读不出来`() {
        // 以后加字段时，老版本 App 读新版本写的表不该崩。
        val raw = """{"1":{"scheduledTime":"08:00","nextTriggerAt":1762000000000,"将来加的字段":123}}"""

        assertEquals("08:00", decode(raw).getValue(1L).scheduledTime)
    }
}
