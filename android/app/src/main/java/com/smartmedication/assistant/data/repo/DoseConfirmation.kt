package com.smartmedication.assistant.data.repo

/**
 * 一次「确认服用」包含四件事，**顺序不能乱**：
 * 1. 写服药记录（本地库是权威）；
 * 2. 撤掉通知栏里那条提醒（记录写上了，这一顿就算处理完了，通知再挂着是白吓人）；
 * 3. 撤掉稍后提醒的闹钟（否则它还会再响一次）；
 * 4. 标记今天这一顿已处理（每日闹钟挪到下一个服药日）。
 *
 * 哪一步炸了会怎样（所以顺序不能换）：
 * - 写记录炸 → 后面全不执行 → 这一顿成了「没人记过的服用」，界面却显示「已记录」；
 * - 撤通知炸 → 只是通知还挂在通知栏里，不该连累后面的闹钟收尾；
 * - 撤稍后炸 → 稍后提醒会**再响一次**（同一顿药两次通知，可能因此吃两次药）；
 * - 标记已处理炸 → 下一顿的闹钟可能没续上（这一顿永远不响）。
 *
 * 写成独立的纯函数（不引 Android），是为了让 JVM 单测能直接断言调用顺序；
 * 「撤通知」是**必填参数**，忘了传就编译不过。
 */
suspend fun confirmDose(
    writeRecord: suspend () -> Unit,
    dismissNotification: () -> Unit,
    cancelSnoozeAlarm: () -> Unit,
    markHandledToday: suspend () -> Unit,
) {
    writeRecord()
    dismissNotification()
    cancelSnoozeAlarm()
    markHandledToday()
}
