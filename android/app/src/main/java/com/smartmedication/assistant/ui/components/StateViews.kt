package com.smartmedication.assistant.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.smartmedication.assistant.ui.theme.Dimens

/** 加载中。三块内容缺一不可：转圈、"加载中…"文案。 */
@Composable
fun LoadingView(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceXl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(48.dp),
            strokeWidth = 4.dp,
        )
        Spacer(Modifier.height(Dimens.SpaceMd))
        Text("加载中…", style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * 失败态的**出路**。
 *
 * ⚠️ **「不可重试」与「没有出路」不能同时成立**——
 * 一个既不能重试、又一颗按钮都没有的错误页是**死胡同**：
 * 老人停在那里，除了杀进程没有别的办法。
 *
 * 用类型把这件事钉死：出路要么是 [Retry]（再试一次），
 * 要么是 [Back]（走人）——**不可能两者都没有**。
 */
sealed interface ErrorExit {
    /** 再试一次（读盘失败这类，重试一次可能就好了）。 */
    data class Retry(val onRetry: () -> Unit) : ErrorExit

    /**
     * 走人（计划被删了这类，重试一百次也是这个结果）。
     *
     * 一颗永远会再失败的重试按钮比没有还糟——老人点了它界面毫无反应，
     * 于是以为 App 坏了。
     */
    data class Back(val onBack: () -> Unit) : ErrorExit
}

/**
 * 加载失败。三块内容缺一不可：失败标题、原因、出路按钮。
 *
 * [message] 已经是能直接给老人看的中文，原样透出，不要再包一层。
 *
 * @param exit 这条路走得出去吗：[ErrorExit.Retry] 给「重试」，
 *   [ErrorExit.Back] 给「返回」。**两者必居其一**——见 [ErrorExit]。
 */
@Composable
fun LoadErrorView(
    message: String,
    exit: ErrorExit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceLg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.CloudOff,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.height(Dimens.SpaceMd))
        Text("加载失败", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(Dimens.SpaceMd))
        Text(
            text = message,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Dimens.SpaceLg))
        when (exit) {
            is ErrorExit.Retry -> {
                // 「重试」是老人唯一的补救入口，必须够大——原来只有 M3 默认的 40dp。
                SmaButton(onClick = exit.onRetry) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null)
                    Spacer(Modifier.size(Dimens.SpaceSm))
                    Text("重试")
                }
            }
            is ErrorExit.Back -> {
                // 重试没用（重试一百次还是这个结果）→ 给一条真正走得出去的路。
                SmaButton(onClick = exit.onBack) {
                    Icon(Icons.Outlined.ArrowBack, contentDescription = null)
                    Spacer(Modifier.size(Dimens.SpaceSm))
                    Text("返回")
                }
            }
        }
    }
}
