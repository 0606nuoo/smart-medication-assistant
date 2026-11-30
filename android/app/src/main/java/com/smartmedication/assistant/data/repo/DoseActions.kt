package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.domain.model.LocalPlan

/**
 * 提醒页需要的**窄接口**。
 *
 * 真实现底下是本地库、闹钟调度器与通知——都要 Context 才起得来，
 * JVM 单测里换掉它，才能测「断网时直接确认」这条路径。
 *
 * 抽出来只有一个理由：**谁需要被替换**才值得抽出去
 * （与 `LocalDbGateway` 同一个原则）。
 */
interface DoseActions {

    /**
     * 确认服用。
     *
     * 一次「确认服用」包含四件事，**顺序不能乱**：
     * 1. 写服药记录（`verified` **如实记**：核对过 true，没核对 false）；
     * 2. 撤掉稍后提醒的闹钟（否则它还会再响一次）；
     * 3. 标记今天这一顿已处理（每日闹钟挪到下一个服药日）；
     * 4. 撤掉通知栏里那条提醒（这一顿已经处理完了）。
     */
    suspend fun confirmTaken(plan: LocalPlan, verified: Boolean)

    /**
     * 稍后提醒：写一条「待完成」记录，并把这一顿的闹钟**顶替**成 snooze。
     *
     * ⚠️ **顶替不是追加**：这一顿的每日闹钟要撤掉，再排 snooze。
     * 只排不撤的话，老人会先听到每日闹钟、再听到 snooze——
     * **同一顿药两次通知**，可能因此吃两次药。
     *
     * @param triggerAt 触发时刻（epoch millis，按**本机时钟**算出来的）。
     */
    suspend fun snooze(plan: LocalPlan, delayMinutes: Int, triggerAt: Long)
}
