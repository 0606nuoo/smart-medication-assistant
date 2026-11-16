package com.smartmedication.assistant.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.model.DoseRecord
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.LocalTodayEntry
import com.smartmedication.assistant.domain.model.RecordsGroup
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.home.HomeContent
import com.smartmedication.assistant.ui.home.HomeData
import com.smartmedication.assistant.ui.reminder.ReminderContent
import com.smartmedication.assistant.ui.records.RecordsSheetContent
import com.smartmedication.assistant.ui.theme.SmaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 几个屏的界面测试。
 *
 * 只钉最要紧的几条：**三态语义**、**重试真的重试**、**按钮够大**、**小屏不溢出**、
 * **状态文案映射**、**分组行的触控目标够大**。这些是最容易回归、又最影响老人使用的。
 */
@RunWith(AndroidJUnit4::class)
class ScreensTest {

    @get:Rule
    val composeRule = createComposeRule()

    // ---------- 三态语义 ----------

    @Test
    fun 加载中不得显示今日无服药计划() {
        composeRule.setContent {
            SmaTheme {
                HomeContent(state = UiState.Loading, onRetry = {}, onOpenReminder = {})
            }
        }

        composeRule.onNodeWithText("加载中…").assertIsDisplayed()
        composeRule.onNodeWithText("今日无服药计划").assertDoesNotExist()
    }

    @Test
    fun 加载失败显示原因和重试按钮() {
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Error("网络连接失败，请检查网络后重试"),
                    onRetry = {},
                    onOpenReminder = {},
                )
            }
        }

        composeRule.onNodeWithText("加载失败").assertIsDisplayed()
        composeRule.onNodeWithText("网络连接失败，请检查网络后重试").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed()
        // 失败时更不能出现"今天没有计划"。
        composeRule.onNodeWithText("今日无服药计划").assertDoesNotExist()
    }

    @Test
    fun 真的拿到了空数据才显示今日无服药计划() {
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-11-15",
                            nextPlan = null,
                            entries = emptyList(),
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = {},
                )
            }
        }

        composeRule.onNodeWithText("今日无服药计划").assertIsDisplayed()
        composeRule.onNodeWithText("加载中…").assertDoesNotExist()
    }

    @Test
    fun 记录弹层加载中不得显示暂无记录() {
        composeRule.setContent {
            SmaTheme {
                RecordsSheetContent(state = UiState.Loading)
            }
        }

        composeRule.onNodeWithText("加载中…").assertIsDisplayed()
        composeRule.onNodeWithText("暂无记录").assertDoesNotExist()
    }

    @Test
    fun 记录弹层空数据才显示暂无记录() {
        composeRule.setContent {
            SmaTheme {
                RecordsSheetContent(state = UiState.Ready(emptyList()))
            }
        }

        composeRule.onNodeWithText("暂无记录").assertIsDisplayed()
    }

    // ---------- 重试真的重试 ----------

    @Test
    fun 点重试会重新加载() {
        var retried = 0
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Error("网络连接失败，请检查网络后重试"),
                    onRetry = { retried++ },
                    onOpenReminder = {},
                )
            }
        }

        composeRule.onNodeWithText("重试").performClick()
        composeRule.waitForIdle()

        assertEquals(1, retried)
    }

    // ---------- 内容 ----------

    @Test
    fun 首页显示下一次服药与药物清单() {
        val plan = LocalPlan(
            localId = 1L,
            title = "晚间服药",
            time = "20:00",
            medicines = listOf(
                LocalMedicine(name = "A类药物", count = 1, note = null),
                LocalMedicine(name = "B类药物", count = 2, note = null),
            ),
        )
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-11-15",
                            nextPlan = plan,
                            entries = listOf(
                                LocalTodayEntry(1L, "晚间服药", "20:00", DoseStatus.PENDING)
                            ),
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = {},
                )
            }
        }

        composeRule.onNodeWithText("2026-11-15").assertIsDisplayed()
        composeRule.onNodeWithText("下一次服药").assertIsDisplayed()
        // "20:00" 会出现在两处（下次服药卡片 + 今日计划列表），断言其一即可。
        composeRule.onAllNodesWithText("20:00").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("A类药物 × 1").assertIsDisplayed()
        composeRule.onNodeWithText("B类药物 × 2").assertIsDisplayed()
    }

    @Test
    fun 状态文案映射正确() {
        composeRule.setContent {
            SmaTheme {
                RecordsSheetContent(
                    state = UiState.Ready(
                        listOf(
                            RecordsGroup(
                                date = "2026-11-15",
                                records = listOf(
                                    DoseRecord("08:00", "早间服药", DoseStatus.COMPLETED),
                                    DoseRecord("13:00", "午间服药", DoseStatus.DELAYED),
                                    DoseRecord("20:00", "晚间服药", DoseStatus.PENDING),
                                    DoseRecord("21:00", "睡前服药", DoseStatus.UNCONFIRMED),
                                ),
                            )
                        ),
                    ),
                )
            }
        }

        composeRule.onNodeWithText("已完成").assertIsDisplayed()
        composeRule.onNodeWithText("延迟完成").assertIsDisplayed()
        // pending 与 unconfirmed 在界面上都显示「待完成」。
        composeRule.onAllNodesWithText("待完成").assertCountEquals(2)
    }

    // ---------- 按钮与尺寸 ----------

    @Test
    fun 提醒页三个按钮都不小于64dp() {
        composeRule.setContent {
            SmaTheme {
                ReminderContent(
                    plan = LocalPlan(
                        localId = 1L,
                        title = "晚间服药",
                        time = "20:00",
                        medicines = listOf(LocalMedicine("A类药物", 1, null)),
                    ),
                    snoozeMinutes = 10,
                    busy = false,
                    onConfirm = {},
                    onSnooze = {},
                    onOpenVerify = {},
                )
            }
        }

        composeRule.onNode(hasText("已服用") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
        composeRule.onNode(hasText("10分钟后提醒") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
        composeRule.onNode(hasText("拍照核对") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
    }

    /**
     * 「重试」必须够大——它是老人唯一的补救入口。
     *
     * 原来它用的是 M3 默认的 40dp，比提醒页的按钮小一大截。
     * 归档的 Flutter 版把按钮最小尺寸钉在 64×64 并写了断言，
     * 迁移时这条规则丢了一半，这里补回来。
     */
    @Test
    fun 加载失败的重试按钮不小于64dp() {
        composeRule.setContent {
            SmaTheme {
                LoadErrorView(
                    message = "网络连接失败，请检查网络后重试",
                    onRetry = {},
                )
            }
        }

        composeRule.onNode(hasText("重试") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
    }

    /** 首页「查看提醒」同样要够大。 */
    @Test
    fun 首页的查看提醒按钮不小于64dp() {
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-11-15",
                            nextPlan = LocalPlan(
                                localId = 1L,
                                title = "晚间服药",
                                time = "20:00",
                                medicines = listOf(LocalMedicine("A类药物", 1, null)),
                            ),
                            entries = emptyList(),
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = {},
                )
            }
        }

        composeRule.onNode(hasText("查看提醒") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
    }

    /** 分组行的触控目标不小于 72dp。 */
    @Test
    fun 今日计划的行不小于72dp() {
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-11-15",
                            nextPlan = null,
                            entries = listOf(
                                LocalTodayEntry(1L, "早间服药", "08:00", DoseStatus.PENDING)
                            ),
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = {},
                )
            }
        }

        // 断言的是**行**（触控目标），不是行里的那行字。
        composeRule.onNodeWithTag("plan-row-1")
            .assertHeightIsAtLeast(72.dp)
    }

    @Test
    fun 小屏上提醒页不溢出且按钮都能滚到() {
        composeRule.setContent {
            SmaTheme {
                // 320×568 是常见的小屏尺寸（Flutter 版就钉过这个尺寸）。
                Box(Modifier.size(320.dp, 568.dp)) {
                    ReminderContent(
                        plan = LocalPlan(
                            localId = 1L,
                            title = "晚间服药",
                            time = "20:00",
                            medicines = listOf(
                                LocalMedicine("A类药物", 1, null),
                                LocalMedicine("B类药物", 2, null),
                            ),
                        ),
                        snoozeMinutes = 10,
                        busy = false,
                        onConfirm = {},
                        onSnooze = {},
                        onOpenVerify = {},
                    )
                }
            }
        }

        // 三个按钮都能滚到可见——「拍照核对」是本页唯一的核药入口。
        composeRule.onNodeWithText("已服用").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("10分钟后提醒").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("拍照核对").performScrollTo().assertIsDisplayed()
    }
}
