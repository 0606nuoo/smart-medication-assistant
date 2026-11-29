package com.smartmedication.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import com.smartmedication.assistant.ui.theme.Dimens
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 可复用的重复规则选择器。
 *
 * - 三种规则用 [SmaGroupRow] 选，行高仍然是老人点得中的 72dp；
 * - 星期用 **56dp 圆形** chip，读屏标签是「周一」而不是数字；
 * - 开始日期始终可见——「每 N 天」的相位就是从这一天算起的。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RepeatPicker(
    rule: RepeatRule,
    onRuleChange: (RepeatRule) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showStartPicker by remember { mutableStateOf(false) }
    var showEndPicker by remember { mutableStateOf(false) }

    SmaGroupCard(modifier = modifier, header = "重复") {
        SmaGroupRow(
            title = "每天",
            divider = true,
            onClick = {
                onRuleChange(
                    rule.copy(type = RepeatType.DAILY).normalized(),
                )
            },
            trailing = {
                RadioButton(
                    selected = rule.type == RepeatType.DAILY,
                    onClick = {
                        onRuleChange(
                            rule.copy(type = RepeatType.DAILY).normalized(),
                        )
                    },
                )
            },
        )

        SmaGroupRow(
            title = "每周",
            divider = true,
            onClick = {
                onRuleChange(
                    rule.copy(type = RepeatType.WEEKLY).normalized(),
                )
            },
            trailing = {
                RadioButton(
                    selected = rule.type == RepeatType.WEEKLY,
                    onClick = {
                        onRuleChange(
                            rule.copy(type = RepeatType.WEEKLY).normalized(),
                        )
                    },
                )
            },
        )

        if (rule.type == RepeatType.WEEKLY) {
            WeekdayPicker(
                selectedDays = rule.daysOfWeek,
                onDayToggle = { day ->
                    val days = rule.daysOfWeek.toMutableSet()
                    if (!days.add(day)) days.remove(day)
                    onRuleChange(rule.copy(daysOfWeek = days).normalized())
                },
            )
        }

        SmaGroupRow(
            title = "每 N 天",
            divider = rule.type != RepeatType.INTERVAL,
            onClick = {
                onRuleChange(
                    rule.copy(
                        type = RepeatType.INTERVAL,
                        intervalDays = if (rule.type == RepeatType.INTERVAL) {
                            rule.intervalDays
                        } else {
                            2
                        },
                    ).normalized(),
                )
            },
            trailing = {
                RadioButton(
                    selected = rule.type == RepeatType.INTERVAL,
                    onClick = {
                        onRuleChange(
                            rule.copy(
                                type = RepeatType.INTERVAL,
                                intervalDays = if (rule.type == RepeatType.INTERVAL) {
                                    rule.intervalDays
                                } else {
                                    2
                                },
                            ).normalized(),
                        )
                    },
                )
            },
        )

        if (rule.type == RepeatType.INTERVAL) {
            IntervalPicker(
                intervalDays = rule.intervalDays,
                onIntervalDaysChange = { days ->
                    onRuleChange(rule.copy(intervalDays = days).normalized())
                },
            )
        }

        HorizontalDivider(modifier = Modifier.padding(start = Dimens.SpaceMd))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.SpaceMd, vertical = Dimens.SpaceSm),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            OutlinedTextField(
                value = rule.startDate.displayDateOr("未设置"),
                onValueChange = {},
                label = { Text("开始日期") },
                supportingText = { Text("每 N 天从这一天开始计算") },
                singleLine = true,
                readOnly = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusable()
                    .clickable { showStartPicker = true },
            )

            OutlinedTextField(
                value = rule.endDate.displayDateOr("不结束，一直吃"),
                onValueChange = {},
                label = { Text("结束日期") },
                supportingText = { Text("清空后一直吃到停用计划") },
                singleLine = true,
                readOnly = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusable()
                    .clickable { showEndPicker = true },
            )

            if (rule.endDate != null) {
                SmaTextButton(
                    onClick = { onRuleChange(rule.copy(endDate = null).normalized()) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("清空结束日期")
                }
            }

            Text(
                text = rule.describe(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showStartPicker) {
        RepeatDatePickerDialog(
            title = "选择开始日期",
            initialDate = rule.startDate?.toLocalDateOrNull(),
            onDismiss = { showStartPicker = false },
            onConfirm = { date ->
                onRuleChange(rule.copy(startDate = date.toString()).normalized())
                showStartPicker = false
            },
        )
    }

    if (showEndPicker) {
        RepeatDatePickerDialog(
            title = "选择结束日期",
            initialDate = rule.endDate?.toLocalDateOrNull(),
            onDismiss = { showEndPicker = false },
            onConfirm = { date ->
                val startDate = rule.startDate?.toLocalDateOrNull()
                if (startDate != null && date.isBefore(startDate)) {
                    onRuleChange(rule.copy(endDate = startDate.toString()).normalized())
                } else {
                    onRuleChange(rule.copy(endDate = date.toString()).normalized())
                }
                showEndPicker = false
            },
        )
    }
}

@Composable
private fun WeekdayPicker(
    selectedDays: Set<Int>,
    onDayToggle: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.SpaceMd, vertical = Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        Text(
            text = "选择服药星期",
            style = MaterialTheme.typography.titleMedium,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            repeat(7) { index ->
                val day = index + 1
                WeekdayChip(
                    day = day,
                    selected = day in selectedDays,
                    onClick = { onDayToggle(day) },
                )
            }
        }
    }
}

@Composable
private fun WeekdayChip(
    day: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val label = WEEKDAY_LABELS[day - 1]
    val background = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val foreground = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(background)
            .border(
                width = 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = CircleShape,
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                contentDescription = label
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.removePrefix("周"),
            style = MaterialTheme.typography.titleMedium,
            color = foreground,
        )
    }
}

@Composable
private fun IntervalPicker(
    intervalDays: Int,
    onIntervalDaysChange: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.SpaceMd, vertical = Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        OutlinedTextField(
            value = if (intervalDays > 0) intervalDays.toString() else "",
            onValueChange = { value ->
                onIntervalDaysChange(value.filter(Char::isDigit).take(3).toIntOrNull() ?: 0)
            },
            label = { Text("每隔几天") },
            supportingText = { Text("可以填 2 到 365 天") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            listOf(2, 3, 4).forEach { days ->
                FilterChip(
                    selected = intervalDays == days,
                    onClick = { onIntervalDaysChange(days) },
                    label = { Text("$days 天") },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepeatDatePickerDialog(
    title: String,
    initialDate: LocalDate?,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = (initialDate ?: LocalDate.now()).toUtcMillis(),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            DatePicker(state = state)
        },
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { millis ->
                        onConfirm(millis.toLocalDate())
                    }
                },
            ) {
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

private fun String?.displayDateOr(fallback: String): String =
    this?.toLocalDateOrNull()?.toDisplayDate() ?: fallback

private fun String.toLocalDateOrNull(): LocalDate? =
    runCatching { LocalDate.parse(this) }.getOrNull()

private fun LocalDate.toDisplayDate(): String = "$year 年 $monthValue 月 $dayOfMonth 日"

private fun LocalDate.toUtcMillis(): Long =
    atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toLocalDate(): LocalDate =
    Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

private val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
