package com.smartmedication.assistant.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size

/**
 * 返回箭头。
 *
 * push 页面把底部导航栏藏起来了，所以顶栏上**必须**有返回入口——
 * 只靠系统返回键/手势，老人用户很容易卡在里面出不来。
 *
 * ⚠️ **触控目标 64dp**（M3 的 `IconButton` 默认只有 48dp）：
 * 老人手指粗、屏幕小，48dp 的目标他常点不中——点不中就意味着
 * 他**出不来**（这页没有底栏兜底）。图标本身仍是 24dp，
 * 只是可点的区域更大。
 */
@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(
        onClick = onBack,
        modifier = Modifier.size(64.dp),
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
    }
}
