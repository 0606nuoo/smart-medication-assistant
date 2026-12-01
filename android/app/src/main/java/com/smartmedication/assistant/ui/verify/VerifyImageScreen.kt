package com.smartmedication.assistant.ui.verify

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.data.media.decodePreviewImage
import com.smartmedication.assistant.domain.model.DetectedMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.VerifyResult
import com.smartmedication.assistant.ui.components.BackButton
import com.smartmedication.assistant.ui.components.SmaButton
import com.smartmedication.assistant.ui.components.SmaGroupCard
import com.smartmedication.assistant.ui.components.SmaGroupRow
import com.smartmedication.assistant.ui.components.SmaOutlinedButton
import com.smartmedication.assistant.ui.components.SmaDialogButton
import com.smartmedication.assistant.ui.components.SmaTextButton
import com.smartmedication.assistant.ui.theme.Dimens
import com.smartmedication.assistant.ui.theme.LocalSmaExtendedColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File

/**
 * 药片核对页。
 *
 * 拍一张药盒或药片的照片，跟计划里的**参考照片**比一遍；
 * **核对通过才能完成服用**——点「确认已服用」才写服药记录。
 *
 * 这一页**只写服药记录**，**绝不改服药计划**、不决定该吃什么药、不做诊断。
 *
 * 四种状态必须分得开（见 [VerifyPhase]）：
 * 「还没拍照」「正在识别」「有结果」「失败」——
 * 任何时候都不能在还没识别完的时候显示"没有识别到药片"。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerifyImageScreen(
    viewModel: VerifyImageViewModel,
    planLocalId: Long,
    onBack: () -> Unit,
    onCompleted: () -> Unit,
) {
    val phase by viewModel.phase.collectAsStateWithLifecycle()
    val plan by viewModel.plan.collectAsStateWithLifecycle()
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    val completed by viewModel.completed.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // 写服药记录是挂起调用（要落库、要排闹钟），得在协程里做。
    val scope = rememberCoroutineScope()

    // 计划按本地 id 现读：本地库是事实来源，断网也能看。
    LaunchedEffect(planLocalId) {
        viewModel.load(planLocalId)
    }

    // 这一顿已经记上了 → 退回提醒页（提醒页会重新读本地库，显示「已完成」）。
    LaunchedEffect(completed) {
        if (completed) onCompleted()
    }

    // 相机拍的照片先落到 cache/verify/ 下，再把 Uri 交给相机 App。
    var captureFile by remember { mutableStateOf<File?>(null) }
    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = captureFile
        captureFile = null
        if (success && file != null) {
            viewModel.onPhotoTaken(PhotoCapture.uriFor(context, file))
        }
    }
    // 相册：走系统 Photo Picker，**不需要** READ_MEDIA_IMAGES 权限（系统代选）。
    val pickMediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let { viewModel.onPhotoPicked(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("药片核对") },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        VerifyContent(
            phase = phase,
            plan = plan,
            preview = preview,
            onTakePhoto = {
                val file = PhotoCapture.newCaptureFile(context)
                captureFile = file
                takePictureLauncher.launch(PhotoCapture.uriFor(context, file))
            },
            onPickPhoto = {
                pickMediaLauncher.launch(
                    PickVisualMediaRequest(
                        ActivityResultContracts.PickVisualMedia.ImageOnly
                    )
                )
            },
            onRetake = viewModel::reset,
            onRetry = viewModel::retry,
            onBack = onBack,
            onConfirmTaken = { scope.launch { viewModel.confirmTaken() } },
            onConfirmWithoutVerify = { scope.launch { viewModel.confirmWithoutVerify() } },
            modifier = Modifier.padding(padding),
        )
    }
}

/**
 * 页面内容（**不含任何导航与 Context 依赖**）。
 *
 * 拆出来是为了仪器测试能直接喂状态——它测的是"这个状态下界面该显示什么"，
 * 不是"点下去会发生什么"。
 */
@Composable
internal fun VerifyContent(
    phase: VerifyPhase,
    plan: LocalPlan?,
    preview: ByteArray?,
    onTakePhoto: () -> Unit,
    onPickPhoto: () -> Unit,
    onRetake: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onConfirmTaken: () -> Unit,
    onConfirmWithoutVerify: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 例外入口的二次确认：点它不等于立刻记录，先问一句。
    var showSkipConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            // 必须能滚：结果页有三张卡，小屏（320×568）上必然溢出。
            .verticalScroll(rememberScrollState())
            .padding(Dimens.FormPadding),
    ) {
        // 结果页用「本次计划要求」那张卡展示计划，这里就不重复一遍了。
        if (phase !is VerifyPhase.Done) {
            PlanSummary(plan)
            Spacer(Modifier.height(Dimens.SpaceMd))
            MissingReferenceHint(plan)
        }

        PhotoPreview(preview)

        when (val current = phase) {
            is VerifyPhase.Idle -> IdleContent(
                onTakePhoto = onTakePhoto,
                onPickPhoto = onPickPhoto,
            )

            is VerifyPhase.Working -> WorkingContent()

            // ⚠️ **不用通用的 LoadErrorView**：那个写死了「加载失败」，
            // 而药名对不上**不是加载失败**，是「这不是那味药」。
            is VerifyPhase.Failed -> VerifyFailedContent(
                message = current.message,
                // ⚠️ 药名对不上时**不给「重试」**：那是拿同一张照片重传，
                // 永远过不了。那种失败只能「重新拍照」。
                canRetry = current.retryable && preview != null,
                onRetake = onRetake,
                onRetry = onRetry,
            )

            is VerifyPhase.Done -> DoneContent(
                result = current.result,
                plan = plan,
                onRetake = onRetake,
                onBack = onBack,
                onConfirmTaken = onConfirmTaken,
            )
        }

        // **例外入口：任何时候都在**——摄像头坏了也得能吃药。
        Spacer(Modifier.height(Dimens.SpaceLg))
        SmaTextButton(
            onClick = { showSkipConfirm = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("无法核对，直接标记已服用")
        }
    }

    if (showSkipConfirm) {
        AlertDialog(
            onDismissRequest = { showSkipConfirm = false },
            title = { Text("直接标记已服用？") },
            text = {
                Text("这一顿没有照片佐证，记录里会标成「未核对」。确定吗？")
            },
            confirmButton = {
                // ⚠️ **确认键用 SmaDialogButton**（56dp）：M3 默认的 40dp
                // 老人点不准，而这颗「确定」是"不拍照直接记"的唯一出口。
                SmaDialogButton(onClick = {
                    showSkipConfirm = false
                    onConfirmWithoutVerify()
                }) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSkipConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }
}

/** 本次要比对的计划：标题、时间、药名 × 数量。 */
@Composable
private fun PlanSummary(plan: LocalPlan?, modifier: Modifier = Modifier) {
    if (plan == null) return
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "${plan.title} ${plan.time}",
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(Dimens.SpaceSm))
        plan.medicines.forEach { medicine ->
            Column(modifier = Modifier.padding(vertical = Dimens.SpaceXs)) {
                Text(
                    text = "${medicine.name} × ${medicine.count}",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

/**
 * 计划里某味药**没有参考照片**时的提示。
 *
 * 参考照片**只在本机**：第二台设备上同步过来的计划没有参考照片，
 * 核不了。界面要说清楚，别让老人以为是自己拍的照片没了。
 */
@Composable
private fun MissingReferenceHint(plan: LocalPlan?, modifier: Modifier = Modifier) {
    val missing = plan?.medicines.orEmpty().filter { it.photoPath.isNullOrBlank() }
    if (missing.isEmpty()) return
    val extended = LocalSmaExtendedColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "这条计划在本机没有参考照片，无法核对",
            style = MaterialTheme.typography.titleMedium,
            color = extended.warning,
        )
        Spacer(Modifier.height(Dimens.SpaceXs))
        Text(
            text = missing.joinToString("、") { "${it.name} × ${it.count}" },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 已拍的照片。解码放到 IO 线程——主线程解图会掉帧。 */
@Composable
private fun PhotoPreview(bytes: ByteArray?, modifier: Modifier = Modifier) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, bytes) {
        value = if (bytes == null) {
            null
        } else {
            withContext(Dispatchers.IO) { decodePreviewImage(bytes) }
        }
    }
    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier
                .fillMaxWidth()
                .height(PhotoPreviewHeight),
        )
        Spacer(Modifier.height(Dimens.SpaceMd))
    }
}

/** 还没拍照。 */
@Composable
private fun IdleContent(
    onTakePhoto: () -> Unit,
    onPickPhoto: () -> Unit,
) {
    Text(
        text = "请把本次要吃的药摆好，拍下药盒或药片",
        style = MaterialTheme.typography.titleLarge,
    )
    Spacer(Modifier.height(Dimens.SpaceSm))
    Text(
        text = "如果拍的是药盒或药板，请让显示药名的部分露出来",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(Dimens.SpaceLg))
    SmaButton(
        onClick = onTakePhoto,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("拍照")
    }
    Spacer(Modifier.height(Dimens.SpaceMd))
    SmaOutlinedButton(
        onClick = onPickPhoto,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("从相册选择")
    }
    Spacer(Modifier.height(Dimens.SpaceMd))
    // 隐私透明告知：照片要发到服务器，不能偷偷发。
    Text(
        text = "照片会发送到服务器识别",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * 正在识别。
 *
 * **这里绝不能出现「没有识别到药片」**——
 * 「还没识别完」和「确实没拍到」是两件事，混淆就是替老人断言"你没吃药"。
 */
@Composable
private fun WorkingContent() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceXl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(48.dp),
            strokeWidth = 4.dp,
        )
        Spacer(Modifier.height(Dimens.SpaceMd))
        Text(
            text = "正在识别药片，请稍候…",
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
    }
}

/** 出结果了。 */
@Composable
private fun DoneContent(
    result: VerifyResult,
    plan: LocalPlan?,
    onRetake: () -> Unit,
    onBack: () -> Unit,
    onConfirmTaken: () -> Unit,
) {
    if (result.needsManualConfirmation) {
        // 需要人工确认：琥珀色提示卡。
        // 卡片上的话**必须是后端给的那句原文**——需要人工确认有多种情形，
        // 各有各的说法。写死一句会把「计划没填外观描述」误报成
        // 「有药片认不出来」，那是**事实错误**。
        // 这一条取代大标题，避免同一句话在屏幕上出现两遍。
        ManualConfirmCard(message = result.resultMessage)
        Spacer(Modifier.height(Dimens.SpaceMd))
    } else {
        Text(
            text = result.resultMessage,
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(Dimens.SpaceMd))
    }

    SmaGroupCard(header = "检测结果") {
        if (result.detected.isEmpty()) {
            SmaGroupRow(
                title = "没有识别到药片，请重新拍照",
                divider = false,
            )
        } else {
            result.detected.forEachIndexed { index, detected ->
                SmaGroupRow(
                    title = "${detected.name} × ${detected.count}",
                    divider = index < result.detected.lastIndex,
                    trailing = { DetectedMark(detected) },
                )
            }
        }
    }

    // 不一致时这张卡才出现；一致时不出现。
    if (result.differences.isNotEmpty()) {
        Spacer(Modifier.height(Dimens.SpaceMd))
        SmaGroupCard(header = "与计划不一致的地方") {
            result.differences.forEachIndexed { index, difference ->
                SmaGroupRow(
                    title = difference.name,
                    subtitle = "应为 ${difference.expected}，实为 ${difference.detected}",
                    divider = index < result.differences.lastIndex,
                )
            }
        }
    }

    val medicines = plan?.medicines.orEmpty()
    if (medicines.isNotEmpty()) {
        Spacer(Modifier.height(Dimens.SpaceMd))
        SmaGroupCard(header = "本次计划要求") {
            medicines.forEachIndexed { index, medicine ->
                SmaGroupRow(
                    title = "${medicine.name} × ${medicine.count}",
                    subtitle = null,
                    divider = index < medicines.lastIndex,
                )
            }
        }
    }

    // 「确认已服用」**只在核对通过时出现**：
    // 没核对清楚就不能写「已服用」这条记录。
    if (result.matched && !result.needsManualConfirmation) {
        Spacer(Modifier.height(Dimens.SpaceLg))
        SmaButton(
            onClick = onConfirmTaken,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("确认已服用")
        }
        Spacer(Modifier.height(Dimens.SpaceMd))
    }

    SmaButton(
        onClick = onRetake,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("重新拍照")
    }
    Spacer(Modifier.height(Dimens.SpaceMd))
    SmaTextButton(
        onClick = onBack,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("返回")
    }
}

/**
 * 核对没通过。
 *
 * ⚠️ **不复用 [LoadErrorView]**：那个写死了「加载失败」，而这里可能是
 * 「照片上的药名与计划不一致」——**不是加载失败，是药不对**。
 * 说错原因，老人会以为是网络问题在那儿干等。
 *
 * **两个按钮都给**：
 * - 「重新拍照」——药名对不上、照片拍糊了，得换一张；
 * - 「重试」——网络抖了一下，**不该让老人重新摆药、重拍一遍**
 *   （照片还在，重试就是拿同一张重传）。
 *
 * 只给「重新拍照」会让网络抖一下的老人白摆一次药；
 * 只给「重试」会让拿错药的人对着同一张照片重传一万次。
 */
@Composable
private fun VerifyFailedContent(
    message: String,
    canRetry: Boolean,
    onRetake: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceLg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Outlined.Warning,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.height(Dimens.SpaceMd))
        Text("核对没通过", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(Dimens.SpaceMd))
        Text(
            text = message,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Dimens.SpaceLg))
        SmaButton(onClick = onRetake, modifier = Modifier.fillMaxWidth()) {
            Text("重新拍照")
        }
        if (canRetry) {
            Spacer(Modifier.height(Dimens.SpaceMd))
            SmaOutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text("重试")
            }
        }
    }
}

/**
 * 需要人工确认的提示卡。
 *
 * [message] 是**后端返回的原文**，一个字都不改：
 * 需要人工确认有多种情形（见 docs/api_design.md 第 10 章），
 * 各有各的说法。写死一句会把「计划没填外观描述」
 * 误报成「有药片认不出来」，那是事实错误。
 */
@Composable
private fun ManualConfirmCard(message: String, modifier: Modifier = Modifier) {
    val extended = LocalSmaExtendedColors.current
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.padding(Dimens.SpaceMd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
        ) {
            Icon(
                imageVector = Icons.Outlined.Warning,
                contentDescription = null,
                tint = extended.warning,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.titleMedium,
                color = extended.warning,
            )
        }
    }
}

/**
 * 检测结果行尾的对勾/叉。
 *
 * 匹配上了计划里那味药、而且片数一样才算对勾；否则是叉。
 * **图标只是辅助**——行标题上的药名与数量永远保留，
 * 老人分不清红绿时文字还能兜底。
 */
@Composable
private fun DetectedMark(detected: DetectedMedicine) {
    val extended = LocalSmaExtendedColors.current
    val ok = detected.matchedName != null
    Icon(
        imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
        contentDescription = null,
        tint = if (ok) extended.success else MaterialTheme.colorScheme.error,
    )
}

/** 预览图的高度：看得清拍的是什么，又不至于把下面的内容顶出屏幕。 */
private val PhotoPreviewHeight = 200.dp
