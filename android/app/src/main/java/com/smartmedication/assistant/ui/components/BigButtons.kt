package com.smartmedication.assistant.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 页面级按钮的最小高度。
 *
 * **64dp 是本项目对老年用户的承诺**，不是随手定的数：
 * Flutter 时代的客户端把 `FilledButton` / `OutlinedButton` / `TextButton` 的
 * `minimumSize` 全部钉在 64×64，还写了测试断言它。
 * 迁移到 Compose 后这条规则丢了一半——只有提醒页那几个按钮是 64dp，
 * 首页「查看提醒」、加载失败的「重试」都还是 M3 默认的 40dp。
 * 其中「重试」是老人唯一的补救入口，最不该小。
 */
val BigButtonMinHeight = 64.dp

/**
 * 对话框里**确认**键的最小高度：56dp。
 *
 * ⚠️ **不是 64dp**：AGENTS 明说过「对话框里的按钮不套 64dp（会变成怪物）」——
 * 弹窗本来就矮，64dp 的按钮会把内容挤出去。
 * ⚠️ **也不能是 M3 默认的 40dp**：那太小，老人点不准。
 *
 * 折中取 56dp：比 64 小得多（弹窗撑得住），比 40 大一截（手指甲盖那么大）。
 */
val DialogButtonMinHeight = 56.dp

/**
 * 对话框里的**确认**键。
 *
 * 只给**确认**动作用（「确定」「删除」「保存」）——
 * 取消键仍用默认的 `TextButton`：一个弹窗里两颗都是 56dp 会显得笨重，
 * 而「取消」不是老人必须点准的那颗。
 */
@Composable
internal fun SmaDialogButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = DialogButtonMinHeight),
        colors = colors,
        content = content,
    )
}

/**
 * 主按钮（实心）。
 *
 * 统一 [BigButtonMinHeight]，免得每处自己写 `.height(64.dp)`——
 * 写十遍就漏一遍。
 */
@Composable
internal fun SmaButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = BigButtonMinHeight),
        content = content,
    )
}

/** 次按钮（描边）。 */
@Composable
internal fun SmaOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = BigButtonMinHeight),
        content = content,
    )
}

/** 第三级按钮（淡色填充）。 */
@Composable
internal fun SmaTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    content: @Composable RowScope.() -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = BigButtonMinHeight),
        colors = colors,
        content = content,
    )
}

/**
 * 文字按钮。
 *
 * **只在页面级主动作上用**（比如表单的「选择时间」「添加药物」）。
 * 对话框里的取消/删除按钮**不要**套——64dp 高的弹窗按钮会变成怪物，
 * 而且弹窗本来就短，撑不开。
 */
@Composable
internal fun SmaTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = BigButtonMinHeight),
        content = content,
    )
}
