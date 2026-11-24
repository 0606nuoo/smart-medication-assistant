package com.smartmedication.assistant.ui.plans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import com.smartmedication.assistant.ui.components.BackButton
import com.smartmedication.assistant.ui.components.SmaButton
import com.smartmedication.assistant.ui.components.SmaTextButton
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartmedication.assistant.domain.TimeFormat
import com.smartmedication.assistant.ui.components.LoadingView
import com.smartmedication.assistant.ui.theme.Dimens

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
    val medicines by viewModel.medicines.collectAsStateWithLifecycle()
    val formState by viewModel.formState.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()

    var showTimePicker by remember { mutableStateOf(false) }

    LaunchedEffect(planLocalId) {
        viewModel.start(planLocalId)
    }

    LaunchedEffect(formState) {
        when (val current = formState) {
            is FormState.Invalid -> {
                onNotify(current.message)
                viewModel.consumeError()
            }

            is FormState.Failed -> {
                onNotify(current.message)
                viewModel.consumeError()
            }

            is FormState.Saved -> {
                // 复位：否则旋转屏幕会让这个 effect 重跑，再 pop 一次。
                viewModel.consumeSaved()
                onSaved(current.warning)
            }

            else -> Unit
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (planLocalId == null) "新建服药计划" else "编辑服药计划") },
                navigationIcon = { BackButton(onBack) },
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
                .padding(padding)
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
            Text("药物", style = MaterialTheme.typography.titleMedium)

            medicines.forEachIndexed { index, medicine ->
                Spacer(Modifier.height(Dimens.SpaceSm))
                MedicineRow(
                    medicine = medicine,
                    onChange = { viewModel.onMedicineChange(index, it) },
                    onRemove = { viewModel.removeMedicine(index) },
                    canRemove = medicines.size > 1,
                )
            }

            Spacer(Modifier.height(Dimens.SpaceSm))
            SmaTextButton(onClick = viewModel::addMedicine) {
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

@Composable
private fun MedicineRow(
    medicine: MedicineForm,
    onChange: ((MedicineForm) -> MedicineForm) -> Unit,
    onRemove: () -> Unit,
    canRemove: Boolean,
) {
    Column {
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
        Spacer(Modifier.height(Dimens.SpaceSm))
        // 外观描述：散装药片读不出药名，拍照核对时靠这句人工标注把它和计划对上。
        OutlinedTextField(
            value = medicine.appearance,
            onValueChange = { value -> onChange { it.copy(appearance = value) } },
            label = { Text("外观描述") },
            supportingText = { Text("散装药片请写颜色、形状、刻字，例如：白色圆形片") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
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
            TextButton(onClick = {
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
