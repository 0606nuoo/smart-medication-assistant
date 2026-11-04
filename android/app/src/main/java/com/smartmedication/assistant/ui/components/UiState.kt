package com.smartmedication.assistant.ui.components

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
    data class Error(val message: String) : UiState<Nothing>
    data class Ready<T>(val data: T) : UiState<T>
}
