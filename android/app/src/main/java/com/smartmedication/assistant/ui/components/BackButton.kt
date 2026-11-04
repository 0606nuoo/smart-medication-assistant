package com.smartmedication.assistant.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable

/**
 * 返回箭头。
 *
 * push 页面把底部导航栏藏起来了，所以顶栏上**必须**有返回入口——
 * 只靠系统返回键/手势，老人用户很容易卡在里面出不来。
 */
@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
    }
}
