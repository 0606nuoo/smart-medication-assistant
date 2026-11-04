package com.smartmedication.assistant.ui.verify

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import com.smartmedication.assistant.ui.components.BackButton
import com.smartmedication.assistant.ui.components.SmaButton
import com.smartmedication.assistant.ui.components.SmaTextButton
import com.smartmedication.assistant.ui.theme.Dimens
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign

/**
 * 药片核对页（占位）。
 *
 * AI 视觉能力不在本次范围内，后端也没有 `POST /verify-image`。
 * 这里保留入口与页面骨架，"拍照"按钮**故意禁用**——
 * 给老人一个按不动的按钮，比给一个会失败的按钮好。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerifyImageScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("药片核对") },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(Dimens.FormPadding),
        ) {
            Text(
                text = "请将本次准备的药片摆好",
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(Dimens.SpaceLg))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "相机预览区域\n（功能后续接入）",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(Dimens.SpaceLg))
            SmaButton(
                onClick = {},
                enabled = false,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("拍照")
            }
            Spacer(Modifier.height(Dimens.SpaceMd))
            SmaTextButton(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("返回")
            }
            Spacer(Modifier.height(Dimens.SpaceLg))
        }
    }
}
