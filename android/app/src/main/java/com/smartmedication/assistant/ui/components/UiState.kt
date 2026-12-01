package com.smartmedication.assistant.ui.components

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/**
 * 界面状态机。
 *
 * **三态的语义负担不只是样式**：
 *
 * - [Loading] 时绝不出现"今日无服药计划"；
 * - [Error] 时把后端/网络的中文原因原样透出，再给一颗「重试」；
 * - 只有 [Ready] 里才谈"有数据"还是"确实为空"。
 *
 * 「没取到」≠「确实没有」。在还没加载时显示"今日无服药计划"，
 * 那是在替老人断言"今天不用吃药"——假终态比慢一拍严重得多。
 */
sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>

    /**
     * 失败。
     *
     * @param message 给老人看的中文原因，原样透出。
     * @param retryable **再试一次有没有可能成功**。
     *
     *   默认 true（大多数失败是读盘/网络，重试有意义）。
     *
     *   ⚠️ **false 时界面不许给「重试」**——
     *   一颗**永远会再失败**的「重试」比没有还糟：
     *   老人点了它，界面一点变化都没有，于是以为 App 坏了。
     *
     *   典型的 false：「找不到这条服药计划」——
     *   计划已经被删了（通知还挂在通知栏里），再读一百次还是找不到。
     *   那时该给的是「返回」。
     */
    data class Error(val message: String, val retryable: Boolean = true) : UiState<Nothing>

    data class Ready<T>(val data: T) : UiState<T>
}

/**
 * 把会抛异常的流变成「成功值 / 失败」的流。
 *
 * **为什么需要它**：界面状态机有「加载失败」这一态，但异常从上游冒出来时，
 * 流会直接终止——`stateIn` 的订阅者永远等不到那个错误态，界面停在「加载中」。
 * 更糟的是 combine：只要有一条分支抛异常，整条流就死了。
 *
 * 所以先在**每一条分支上**把异常变成值，再合并。
 * 分支在 catch 之后正常完成——这没关系：外层的 reload 触发器会重新订阅整条链。
 */
internal fun <T> Flow<T>.asResult(): Flow<Result<T>> =
    map { Result.success(it) }.catch { emit(Result.failure(it)) }
