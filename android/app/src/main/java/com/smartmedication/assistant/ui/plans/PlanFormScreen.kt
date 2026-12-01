package com.smartmedication.assistant.ui.plans

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.data.media.decodePreviewImage
import com.smartmedication.assistant.domain.TimeFormat
import com.smartmedication.assistant.ui.components.BackButton
import com.smartmedication.assistant.ui.components.SmaButton
import com.smartmedication.assistant.ui.components.SmaOutlinedButton
import com.smartmedication.assistant.ui.components.SmaDialogButton
import com.smartmedication.assistant.ui.components.SmaTextButton
import com.smartmedication.assistant.ui.components.LoadingView
import com.smartmedication.assistant.ui.components.RepeatPicker
import com.smartmedication.assistant.ui.theme.Dimens
import com.smartmedication.assistant.ui.verify.PhotoCapture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 服药计划表单（新建 / 编辑）。
 *
 * **每味药都要拍一张参考照片**——它就是以后核对的基准。
 * 「+ 添加药物」打开「识别药物」子流程（底部弹层）：
 * 拍照 → AI 识别回填药名与外观 → 用户确认或手改 → 加入列表。
 *
 * ⚠️ **必填的是「照片」，不是「AI 识别成功」**：
 * AI 挂了、拍糊了，用户自己手打药名照样能把这一味药加进计划。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanFormScreen(
    viewModel: PlanFormViewModel,
    onBack: () -> Unit,
    planLocalId: Long?,
    onSaved: (String?) -> Unit,
    onNotify: (String) -> Unit,
) {
    val title by viewModel.title.collectAsStateWithLifecycle()
    val time by viewModel.time.collectAsStateWithLifecycle()
    val repeat by viewModel.repeat.collectAsStateWithLifecycle()
    val medicines by viewModel.medicines.collectAsStateWithLifecycle()
    val formState by viewModel.formState.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val identifySheetOpen by viewModel.identifySheetOpen.collectAsStateWithLifecycle()
    val identifyPhase by viewModel.identifyPhase.collectAsStateWithLifecycle()
    val identifyDraft by viewModel.identifyDraft.collectAsStateWithLifecycle()
    val identifyTargetIndex by viewModel.identifyTargetIndex.collectAsStateWithLifecycle()
    val hasUnsavedChanges by viewModel.hasUnsavedChanges.collectAsStateWithLifecycle()

    var showTimePicker by remember { mutableStateOf(false) }
    // ⚠️ **有未保存改动时，返回要先问一句**：
    // 老人填了一半被系统返回手势弄没了，他会以为 App 坏了。
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // 相机拍的照片先落到 cache/verify/ 下，再把 Uri 交给相机 App。
    // ⚠️ 那是**临时**的拍照落点；真正长期保存的是压缩后的字节（MedicinePhotoStore，
    // 存在 filesDir 下——系统会清 cacheDir）。两者别搞混。
    var captureFile by remember { mutableStateOf<File?>(null) }
    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = captureFile
        captureFile = null
        if (success && file != null) {
            viewModel.onIdentifyPhoto(PhotoCapture.uriFor(context, file))
        }
    }
    // 相册：走系统 Photo Picker，**不需要** READ_MEDIA_IMAGES 权限（系统代选）。
    val pickMediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let { viewModel.onIdentifyPhoto(it) }
    }

    LaunchedEffect(planLocalId) {
        viewModel.start(planLocalId)
    }

    LaunchedEffect(formState) {
        when (val current = formState) {
            // ⚠️ **错误不再「只」用提示条**：原来那条 4 秒的提示一闪就没了，
            // 老人还没看清说的是什么，只剩下一个"没反应"的表单。
            // 现在错误**常驻**在表单顶部（见 FormErrorBanner），
            // 用户一改字段它就退场（见 PlanFormViewModel.clearErrorOnEdit）。
            //
            // 提示条仍然给一条：它出现在**老人手边的下方**，
            // 告诉他"刚才那一下有动静"，常驻区负责说清楚是什么事。
            //
            // ⚠️ **不 consumeError**：消费掉就等于把错误擦掉了。
            is FormState.Invalid -> onNotify(current.message)

            is FormState.Failed -> onNotify(current.message)

            is FormState.Saved -> {
                // 复位：否则旋转屏幕会让这个 effect 重跑，再 pop 一次。
                viewModel.consumeSaved()
                onSaved(current.warning)
            }

            else -> Unit
        }
    }

    val identifySheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // ⚠️ **系统返回手势/按键也要拦**：顶栏那颗返回箭头拦住了，
    // 系统的返回手势照样会把表单一扔——两条路都得问。
    BackHandler(enabled = hasUnsavedChanges) {
        showDiscardConfirm = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (planLocalId == null) "新建服药计划" else "编辑服药计划") },
                navigationIcon = {
                    BackButton(
                        onBack = {
                            if (hasUnsavedChanges) showDiscardConfirm = true else onBack()
                        },
                    )
                },
            )
        },
    ) { padding ->
        // 计划详情还在路上时不让编辑：否则用户先填的东西会被加载回来的值冲掉。
        if (loading) {
            LoadingView(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
            )
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // ⚠️ **错误区在滚动区外面**：老人可能正滚在下面，
            // 错误提示在表单最顶上就看不见了 —— 那就等于没有提示。
            val formError = (formState as? FormState.Invalid)?.message
                ?: (formState as? FormState.Failed)?.message
            if (formError != null) {
                FormErrorBanner(
                    message = formError,
                    modifier = Modifier.padding(
                        start = Dimens.FormPadding,
                        end = Dimens.FormPadding,
                        top = Dimens.SpaceSm,
                    ),
                )
            }

            Column(
                modifier = Modifier
                    // ⚠️ **用 weight 而不是 fillMaxSize**：外层还有一个错误区，
                    // fillMaxSize 会把这一列撑到满屏，把错误区顶出可视范围。
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(Dimens.FormPadding),
            ) {
            OutlinedTextField(
                value = title,
                onValueChange = viewModel::onTitleChange,
                label = { Text("计划名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(Dimens.SpaceMd))

            OutlinedTextField(
                value = time,
                onValueChange = viewModel::onTimeChange,
                label = { Text("服药时间") },
                supportingText = { Text("24 小时制，格式 HH:mm") },
                singleLine = true,
                readOnly = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(Dimens.SpaceSm))
            // 页面级的主动作也要够大：原来 TextButton 默认才 40dp。
            SmaTextButton(onClick = { showTimePicker = true }) {
                Text("选择时间")
            }

            Spacer(Modifier.height(Dimens.SpaceMd))
            RepeatPicker(
                rule = repeat,
                onRuleChange = viewModel::onRepeatChange,
            )

            Spacer(Modifier.height(Dimens.SpaceMd))
            Text("药物", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "每种药都要拍一张参考照片——它是以后拍照核对的基准",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            medicines.forEachIndexed { index, medicine ->
                Spacer(Modifier.height(Dimens.SpaceSm))
                MedicineRow(
                    medicine = medicine,
                    onChange = { viewModel.onMedicineChange(index, it) },
                    onRemove = { viewModel.removeMedicine(index) },
                    onIdentify = { viewModel.openIdentify(index) },
                    canRemove = medicines.size > 1,
                    loadPhoto = viewModel::photoBytes,
                )
            }

            Spacer(Modifier.height(Dimens.SpaceSm))
            SmaTextButton(onClick = { viewModel.openIdentify(null) }) {
                Icon(Icons.Outlined.Add, contentDescription = null)
                Spacer(Modifier.width(Dimens.SpaceSm))
                Text("添加药物")
            }

            Spacer(Modifier.height(Dimens.SpaceLg))
            SmaButton(
                onClick = viewModel::save,
                enabled = formState != FormState.Saving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("保存计划")
            }
            Spacer(Modifier.height(Dimens.SpaceLg))
            }
        }
    }

    // ⚠️ **离开前问一句**：老人填了一半被返回手势弄没了，
    // 他会以为 App 坏了 —— 而不是"我没保存"。
    if (showDiscardConfirm) {
        AlertDialog(
            onDismissRequest = { showDiscardConfirm = false },
            title = { Text(discardConfirmTitle()) },
            text = { Text(discardConfirmMessage()) },
            confirmButton = {
                SmaDialogButton(onClick = {
                    showDiscardConfirm = false
                    onBack()
                }) {
                    Text(discardConfirmAction())
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardConfirm = false }) {
                    Text("继续填写")
                }
            },
        )
    }

    if (identifySheetOpen) {
        ModalBottomSheet(
            onDismissRequest = viewModel::dismissIdentify,
            sheetState = identifySheetState,
        ) {
            IdentifySheet(
                phase = identifyPhase,
                draft = identifyDraft,
                editing = identifyTargetIndex != null,
                // ⚠️ **表单级的错误也要在弹层里说一遍**：
                // 「加入计划」被拒（没照片 / 药名对不上）时弹层是盖着的，
                // 错误只在表单顶上 = 老人**根本看不见**。
                formError = (formState as? FormState.Invalid)?.message,
                onNameChange = viewModel::onIdentifyNameChange,
                onCountChange = viewModel::onIdentifyCountChange,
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
                onRetry = viewModel::retryIdentify,
                onConfirm = viewModel::confirmIdentify,
                loadPhoto = viewModel::photoBytes,
            )
        }
    }

    if (showTimePicker) {
        TimePickerSheet(
            initialTime = time,
            onDismiss = { showTimePicker = false },
            onConfirm = {
                viewModel.onTimeChange(it)
                showTimePicker = false
            },
        )
    }
}

/**
 * 表单顶部的**常驻**错误区。
 *
 * ⚠️ 原来只有一条 4 秒的提示条：老人点完「保存计划」，
 * 提示一闪就没了 —— 他还没看清说的是什么，只剩下一个"没反应"的表单。
 * 提示条是给"好消息"用的（保存成功）；错误要**留在那儿**，直到用户改了东西。
 */
@Composable
private fun FormErrorBanner(message: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.SpaceMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.width(Dimens.SpaceSm))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

/**
 * 药物列表里的一行：缩略图 + 药名 + 数量 + 备注。
 *
 * **外观描述不在这里展示**——它仍保留在数据里用于同步和核对，但不在界面上显示。
 */
@Composable
private fun MedicineRow(
    medicine: MedicineForm,
    onChange: ((MedicineForm) -> MedicineForm) -> Unit,
    onRemove: () -> Unit,
    onIdentify: () -> Unit,
    canRemove: Boolean,
    loadPhoto: suspend (String) -> ByteArray?,
) {
    val photoBytes by produceState<ByteArray?>(initialValue = null, medicine.photoPath) {
        value = medicine.photoPath?.let { loadPhoto(it) }
    }
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth(),
    ) {
        PhotoThumbnail(
            bytes = photoBytes,
            hasPhoto = medicine.photoPath != null,
            onClick = onIdentify,
        )
        Spacer(Modifier.width(Dimens.SpaceSm))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedTextField(
                    value = medicine.name,
                    onValueChange = { value -> onChange { it.copy(name = value) } },
                    label = { Text("药物名称") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Dimens.SpaceSm))
                OutlinedTextField(
                    value = medicine.count,
                    onValueChange = { value ->
                        onChange { it.copy(count = value.filter(Char::isDigit).take(3)) }
                    },
                    label = { Text("数量") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(96.dp),
                )
                if (canRemove) {
                    IconButton(onClick = onRemove) {
                        Icon(
                            Icons.Outlined.Delete,
                            contentDescription = "删除该药物",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            Spacer(Modifier.height(Dimens.SpaceSm))
            OutlinedTextField(
                value = medicine.note,
                onValueChange = { value -> onChange { it.copy(note = value) } },
                label = { Text("备注（如：饭后）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SmaTextButton(onClick = onIdentify) {
                Icon(Icons.Outlined.PhotoCamera, contentDescription = null)
                Spacer(Modifier.width(Dimens.SpaceSm))
                Text(if (medicine.photoPath == null) "拍照识别" else "重新识别")
            }
            // ⚠️ **改了药名但没重拍照片** → 照片上读到的名字与现在的药名对不上。
            // 保存时会被拦住（见 PlanFormViewModel.save），但**当场就要说**——
            // 否则老人一路填完，点「保存计划」才被拦，得回头找是哪一味药。
            val mismatch = drugNameMismatch(medicine.name, medicine.readName)
            if (mismatch != null) {
                Text(
                    text = mismatch,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/**
 * 参考照片的缩略图；没照片时是一个「拍照」占位。
 *
 * 点它就打开「识别药物」子流程。
 */
@Composable
private fun PhotoThumbnail(
    bytes: ByteArray?,
    hasPhoto: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, bytes) {
        value = if (bytes == null) null else withContext(Dispatchers.IO) { decodePreviewImage(bytes) }
    }
    val current = bitmap
    Box(
        modifier = modifier
            .size(ThumbnailSize)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "拍照识别", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (current != null) {
            Image(
                bitmap = current,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = Icons.Outlined.PhotoCamera,
                contentDescription = if (hasPhoto) null else "拍照识别",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 「识别药物」子流程（底部弹层）。
 *
 * 四种状态必须分得开：「还没选图」「正在识别」「有结果」「失败」。
 * **失败时照片还在**——用户可以「手动填写」照样把这一味药加进计划。
 *
 * ⚠️ **药名输入框在所有状态下都在**（在状态分发**之前**）：
 * 药名是**用户手输**的 —— 老人照着药盒先把名字打上，再拍照让 AI 验证。
 * 要是把药名框藏在「有结果」态里，老人就得**先拍照**才能填名字 ——
 * 顺序反了：他手上有药盒，药名就在眼前，为什么要等 AI 拍完才能写。
 */
@Composable
private fun IdentifySheet(
    phase: IdentifyPhase,
    draft: IdentifyDraft,
    editing: Boolean,
    /** 表单级的校验错误（弹层盖着表单，得在这里再说一遍）。 */
    formError: String? = null,
    onNameChange: (String) -> Unit,
    onCountChange: (String) -> Unit,
    onTakePhoto: () -> Unit,
    onPickPhoto: () -> Unit,
    onRetry: () -> Unit,
    onConfirm: () -> Unit,
    loadPhoto: suspend (String) -> ByteArray?,
) {
    val photoBytes by produceState<ByteArray?>(initialValue = null, draft.photoPath) {
        value = draft.photoPath?.let { loadPhoto(it) }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.FormPadding),
    ) {
        Text(
            text = if (editing) "重新识别药物" else "识别药物",
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(Dimens.SpaceMd))

        // ⚠️ **弹层盖着表单**：表单顶上的错误区他看不见，
        // 所以这里必须再说一遍——「加入计划」被拒的原因就在眼前。
        if (formError != null) {
            Text(
                text = formError,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(Dimens.SpaceMd))
        }

        // ⚠️ **药名框常驻**：药名是用户手输的，随时都能改。
        IdentifyNameField(
            draft = draft,
            onNameChange = onNameChange,
        )
        Spacer(Modifier.height(Dimens.SpaceMd))

        if (photoBytes != null) {
            PhotoThumbnail(bytes = photoBytes, hasPhoto = true, onClick = onTakePhoto)
            Spacer(Modifier.height(Dimens.SpaceMd))
        }

        when (phase) {
            is IdentifyPhase.Idle -> {
                Text(
                    text = "把药盒或药板拍清楚，让显示药名的部分露出来",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(Dimens.SpaceSm))
                Text(
                    text = "这样系统才能认准药名",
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

            is IdentifyPhase.Working -> {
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
                        text = "正在识别药物，请稍候…",
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            is IdentifyPhase.Done -> {
                ReadNameHint(draft = draft)
                Spacer(Modifier.height(Dimens.SpaceSm))
                CountField(
                    draft = draft,
                    onCountChange = onCountChange,
                )
                Spacer(Modifier.height(Dimens.SpaceLg))
                SmaButton(
                    onClick = onConfirm,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (editing) "保存修改" else "加入计划")
                }
                Spacer(Modifier.height(Dimens.SpaceSm))
                SmaTextButton(
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("重新识别")
                }
            }

            is IdentifyPhase.Failed -> {
                // 失败提示用后端返回的中文原文，不要自己编。
                Text(
                    text = phase.message,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(Dimens.SpaceSm))
                if (draft.photoPath != null) {
                    // **照片没丢**：用户可以自己打药名，一样能把这一味药加进计划。
                    // ⚠️ 识别失败 → 没读到药名 → **不比对**（readName 是 null），
                    // 「手动填写并加入计划」这条路仍然通。
                    Text(
                        text = "照片已经存好了，可以直接手写药名",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(Dimens.SpaceSm))
                    CountField(
                        draft = draft,
                        onCountChange = onCountChange,
                    )
                    Spacer(Modifier.height(Dimens.SpaceLg))
                    SmaButton(
                        onClick = onConfirm,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (editing) "保存修改" else "手动填写并加入计划")
                    }
                    Spacer(Modifier.height(Dimens.SpaceSm))
                }
                SmaOutlinedButton(
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("重试")
                }
            }
        }
    }
}

/**
 * 药名输入框（**常驻**在识别弹层里）。
 *
 * ⚠️ **药名是用户手输的** —— AI 不再回填它。
 * 老人照着药盒把名字打上，AI 从照片上读出的名字只用来**比对**。
 */
@Composable
private fun IdentifyNameField(
    draft: IdentifyDraft,
    onNameChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = draft.name,
        onValueChange = onNameChange,
        label = { Text("药物名称") },
        // 药名不是 AI 给的 —— 提示要说清**从哪儿抄**：
        // 药盒或药板上印着的名字。
        supportingText = { Text("请填写药盒或药板上写的药名") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 数量。 */
@Composable
private fun CountField(
    draft: IdentifyDraft,
    onCountChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = draft.count,
        onValueChange = onCountChange,
        label = { Text("数量") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(96.dp),
    )
}

/**
 * AI 从照片上读到的药名，以及它与手输值是否对得上。
 *
 * ⚠️ **只显示读到的名字，不显示置信度** —— 老人看不懂那个百分比，
 * 看了反而慌。「对不对得上」才是他能行动的信息。
 */
@Composable
private fun ReadNameHint(draft: IdentifyDraft, modifier: Modifier = Modifier) {
    val read = draft.readName
    // 没跑识别 → 没什么可显示的。
    if (read == null) return

    val mismatch = drugNameMismatch(draft.name, read)
    val text: String
    val color: Color
    when {
        mismatch != null -> {
            text = mismatch
            color = MaterialTheme.colorScheme.error
        }

        else -> {
            text = "照片上的药名是「$read」，与您填的一致"
            color = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = modifier.fillMaxWidth(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerSheet(
    initialTime: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val normalized = TimeFormat.normalize(initialTime)
    val initialHour = normalized?.substring(0, 2)?.toIntOrNull() ?: 8
    val initialMinute = normalized?.substring(3, 5)?.toIntOrNull() ?: 0
    val state = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = true,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择服药时间") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                TimePicker(state = state)
            }
        },
        confirmButton = {
            // ⚠️ **确认键用 SmaDialogButton**（56dp）：M3 默认的 40dp
            // 老人点不准，而这颗「确定」是选时间的唯一出口。
            SmaDialogButton(onClick = {
                onConfirm("%02d:%02d".format(state.hour, state.minute))
            }) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 缩略图边长：够看清是哪个药盒就行。 */
private val ThumbnailSize = 56.dp

