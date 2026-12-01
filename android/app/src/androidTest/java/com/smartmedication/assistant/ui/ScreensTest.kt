package com.smartmedication.assistant.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assert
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
import com.smartmedication.assistant.domain.model.DetectedMedicine
import com.smartmedication.assistant.domain.model.MedicineDifference
import com.smartmedication.assistant.domain.model.VerifyResult
import com.smartmedication.assistant.ui.components.ErrorExit
import com.smartmedication.assistant.ui.components.LoadErrorView
import com.smartmedication.assistant.ui.components.UiState
import com.smartmedication.assistant.ui.home.HomeContent
import com.smartmedication.assistant.ui.home.HomeData
import com.smartmedication.assistant.ui.home.HomeGroupTags
import com.smartmedication.assistant.ui.reminder.ReminderContent
import com.smartmedication.assistant.ui.records.RecordsSheetContent
import com.smartmedication.assistant.ui.verify.VerifyContent
import com.smartmedication.assistant.ui.verify.VerifyPhase
import com.smartmedication.assistant.ui.theme.SmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime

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
    fun 加载中不得显示还没有服药计划() {
        composeRule.setContent {
            SmaTheme {
                HomeContent(state = UiState.Loading, onRetry = {}, onOpenReminder = {})
            }
        }

        composeRule.onNodeWithText("加载中…").assertIsDisplayed()
        composeRule.onNodeWithText("还没有服药计划").assertDoesNotExist()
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
        composeRule.onNodeWithText("还没有服药计划").assertDoesNotExist()
    }

    @Test
    fun 真的拿到了空数据才显示还没有服药计划() {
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

        composeRule.onNodeWithText("还没有服药计划").assertIsDisplayed()
        composeRule.onNodeWithText("加载中…").assertDoesNotExist()
    }

    /**
     * 一条计划都没有时，要给一颗**可点**的「添加服药计划」。
     *
     * 原来那行写着「在「服药计划」里添加」却**不可点**——
     * 真正的入口在下面另一张卡，第一次用的老人根本不知道要点哪里。
     */
    @Test
    fun 没有计划时给出添加服药计划的入口() {
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-11-15",
                            nextPlan = null,
                            entries = emptyList(),
                            hasPlans = false,
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = {},
                )
            }
        }

        composeRule.onNodeWithText("添加服药计划").assertIsDisplayed()
    }

    /**
     * 今天不是服药日 → 说清「今天不用吃」与**下次是几号**，
     * 但**不给**「添加计划」的入口（计划已经有了）。
     */
    @Test
    fun 今天不是服药日时说清下次是几号且不给添加入口() {
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-11-15",
                            nextPlan = null,
                            entries = emptyList(),
                            nextDoseDate = LocalDate.of(2026, 12, 2),
                            hasPlans = true,
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = {},
                )
            }
        }

        composeRule.onNodeWithText("今天不是服药日").assertIsDisplayed()
        composeRule.onNodeWithText("下一次服药：12月2日").assertIsDisplayed()
        composeRule.onNodeWithText("添加服药计划").assertDoesNotExist()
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
    fun 首页的服药记录是独立的一组() {
        var opened = 0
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
                    onOpenRecords = { opened++ },
                )
            }
        }

        // 「服药记录」是**分组里的一行**（原来那颗右上角悬浮按钮已经没了）。
        // 标题栏的去留不在这里断言——它当年挂在 HomeScreen 上，喂 HomeContent
        // 断言「标题不存在」是条不会红的假护栏；那条由 HomeScreenGuardTest 钉。
        composeRule.onNodeWithText("服药记录").assertIsDisplayed()
        composeRule.onNodeWithText("服药记录").performClick()
        composeRule.waitForIdle()
        assertEquals(1, opened)

        // **独立一组**：这一行落在自己那张卡里（不是「服药计划 / 设置」那张卡的一部分），
        // 而且那张卡排在「今日服药计划」下面。
        // 只比三个文字的纵坐标是不够的——并进同一张卡、保持顺序也能过。
        val row = composeRule.onNodeWithText("服药记录").fetchSemanticsNode().boundsInRoot
        val recordsCard =
            composeRule.onNodeWithTag(HomeGroupTags.RECORDS).fetchSemanticsNode().boundsInRoot
        val todayCard =
            composeRule.onNodeWithTag(HomeGroupTags.TODAY).fetchSemanticsNode().boundsInRoot

        assertTrue(
            "「服药记录」要落在自己那张分组卡里",
            row.left >= recordsCard.left && row.right <= recordsCard.right &&
                row.top >= recordsCard.top && row.bottom <= recordsCard.bottom,
        )
        assertTrue(
            "「服药记录」那张卡要在「今日服药计划」下面",
            todayCard.bottom <= recordsCard.top,
        )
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
        // pending 是「待完成」，unconfirmed（漏服）是「待确认」——两个不同的状态。
        composeRule.onAllNodesWithText("待完成").assertCountEquals(1)
        composeRule.onNodeWithText("待确认").assertIsDisplayed()
    }

    // ---------- 按钮与尺寸 ----------

    @Test
    fun 提醒页两个按钮都不小于64dp() {
        composeRule.setContent {
            SmaTheme {
                ReminderContent(
                    plan = LocalPlan(
                        localId = 1L,
                        title = "晚间服药",
                        time = "20:00",
                        medicines = listOf(LocalMedicine("A类药物", 1, null)),
                    ),
                    status = DoseStatus.PENDING,
                    snoozeMinutes = 10,
                    busyMessage = null,
                    onSnooze = {},
                    onTakeDose = {},
                )
            }
        }

        composeRule.onNode(hasText("已服用") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
        composeRule.onNode(hasText("10分钟后提醒") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
    }

    /**
     * 提醒页**只有两个**操作：「已服用」+「N分钟后提醒」。
     *
     * 「拍照核对」**不再是提醒页上的按钮**——老人只认「已服用」，
     * 有网时由它自动进拍照核对页（见 `ReminderViewModel.takeDose`），
     * 断网时由它直接确认。提醒页上再摆一个「拍照核对」只会让人犹豫。
     */
    @Test
    fun 提醒页只有两个按钮_已服用与稍后提醒() {
        composeRule.setContent {
            SmaTheme {
                ReminderContent(
                    plan = LocalPlan(
                        localId = 1L,
                        title = "晚间服药",
                        time = "20:00",
                        medicines = listOf(LocalMedicine("A类药物", 1, null)),
                    ),
                    status = DoseStatus.PENDING,
                    snoozeMinutes = 10,
                    busyMessage = null,
                    onSnooze = {},
                    onTakeDose = {},
                )
            }
        }

        composeRule.onNodeWithText("已服用").assertIsDisplayed()
        composeRule.onNodeWithText("10分钟后提醒").assertIsDisplayed()
        composeRule.onNodeWithText("拍照核对").assertDoesNotExist()
        composeRule.onNodeWithText("拍照核对并确认服用").assertDoesNotExist()
    }

    /**
     * 「重试」必须够大——它是老人唯一的补救入口。
     *
     * 原来它用的是 M3 默认的 40dp，比提醒页的按钮小一大截。
     * Flutter 时代的客户端把按钮最小尺寸钉在 64×64 并写了断言，
     * 迁移时这条规则丢了一半，这里补回来。
     */
    @Test
    fun 加载失败的重试按钮不小于64dp() {
        composeRule.setContent {
            SmaTheme {
                LoadErrorView(
                    message = "网络连接失败，请检查网络后重试",
                    exit = ErrorExit.Retry {},
                )
            }
        }

        composeRule.onNode(hasText("重试") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
    }

    /**
     * 首页**不再有**「查看提醒」按钮了。
     *
     * 入口改成「今日服药计划」的**行**（带时间闸门），
     * 「下一次服药」卡只负责显示。
     */
    @Test
    fun 首页不再显示查看提醒按钮() {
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

        composeRule.onNodeWithText("查看提醒").assertDoesNotExist()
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

    // ---------- 首页计划行的点击与时间闸门 ----------

    /** 窗口内点计划行 → 进提醒页（拿得到那个计划的本地 id）。 */
    @Test
    fun 窗口内点计划行进提醒页() {
        var openedId: Long? = null
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-12-01",
                            nextPlan = null,
                            entries = listOf(
                                LocalTodayEntry(7L, "早间服药", "08:00", DoseStatus.PENDING)
                            ),
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = { openedId = it },
                    now = { LocalDateTime.parse("2026-12-01T08:00") },
                )
            }
        }

        composeRule.onNodeWithTag("plan-row-7").performClick()
        assertEquals(7L, openedId)
    }

    /** 还没到时间就点 → 不进提醒页，弹一句提示。 */
    @Test
    fun 还没到时间点计划行不进去只弹提示() {
        var openedId: Long? = null
        var message: String? = null
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-12-01",
                            nextPlan = null,
                            entries = listOf(
                                LocalTodayEntry(7L, "早间服药", "08:00", DoseStatus.PENDING)
                            ),
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = { openedId = it },
                    onNotify = { message = it },
                    now = { LocalDateTime.parse("2026-12-01T07:00") },
                )
            }
        }

        composeRule.onNodeWithTag("plan-row-7").performClick()
        assertEquals(null, openedId)
        assertEquals("还没到 08:00 的服药时间", message)
    }

    /**
     * 过了时间就点 → **照样进提醒页**。
     *
     * ⚠️ **闸门没有晚侧**：「晚了」从不构成拒绝服务的理由。
     * 而且「待确认」（过了 +60 分还没确认）的唯一解药就是打开提醒页——
     * 挡在门外就是一句没人能执行的提示（状态说「待确认」、入口说「不许进」）。
     */
    @Test
    fun 过了时间点计划行照样进提醒页() {
        var openedId: Long? = null
        var message: String? = null
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-12-01",
                            nextPlan = null,
                            entries = listOf(
                                LocalTodayEntry(7L, "早间服药", "08:00", DoseStatus.PENDING)
                            ),
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = { openedId = it },
                    onNotify = { message = it },
                    now = { LocalDateTime.parse("2026-12-01T10:00") },
                )
            }
        }

        composeRule.onNodeWithTag("plan-row-7").performClick()
        assertEquals(7L, openedId)
        assertEquals(null, message)
    }

    /**
     * 过了很久（+90 分）点 → **照样进提醒页**。
     *
     * 这一条钉的是「到点之后一直进得去」这条保证的界面侧。
     */
    @Test
    fun 过了很久点计划行照样进提醒页() {
        var openedId: Long? = null
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-12-01",
                            nextPlan = null,
                            entries = listOf(
                                LocalTodayEntry(7L, "早间服药", "08:00", DoseStatus.PENDING)
                            ),
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = { openedId = it },
                    now = { LocalDateTime.parse("2026-12-01T09:30") },
                )
            }
        }

        composeRule.onNodeWithTag("plan-row-7").performClick()
        assertEquals(7L, openedId)
    }

    /**
     * 这一顿今天响过提醒 → **无视时刻一律进得去**。
     *
     * 这是「刚发了通知却点不进去」那条路的兜底：
     * 闸门要同时看「列表算出来那天」与「点击那一刻的实时时钟」，
     * 两个时钟一旦不一致（系统时间被拨过）就会误判成「还没到 xx 的服药时间」——
     * 而通知刚刚才发过。
     */
    @Test
    fun 已经响过提醒的计划行无视时刻进得去() {
        var openedId: Long? = null
        var message: String? = null
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-12-01",
                            nextPlan = null,
                            entries = listOf(
                                LocalTodayEntry(7L, "早间服药", "08:00", DoseStatus.PENDING)
                            ),
                            remindedPlanIds = setOf(7L),
                        )
                    ),
                    onRetry = {},
                    onOpenReminder = { openedId = it },
                    onNotify = { message = it },
                    // 列表的日期与真实时钟对不上（时钟被拨过）→
                    // 没有 alreadyReminded 的话这里会误判成「还没到」。
                    now = { LocalDateTime.parse("2026-12-01T07:00") },
                )
            }
        }

        composeRule.onNodeWithTag("plan-row-7").performClick()
        assertEquals(7L, openedId)
        assertEquals(null, message)
    }

    /** 计划行可点 —— 老人得知道整行能点。 */
    @Test
    fun 今日计划的行可点() {
        composeRule.setContent {
            SmaTheme {
                HomeContent(
                    state = UiState.Ready(
                        HomeData(
                            date = "2026-12-01",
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

        composeRule.onNodeWithTag("plan-row-1").assert(hasClickAction())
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
                        status = DoseStatus.PENDING,
                        snoozeMinutes = 10,
                        busyMessage = null,
                        onSnooze = {},
                        onTakeDose = {},
                    )
                }
            }
        }

        // 两个按钮都能滚到可见——「已服用」是本页唯一能记录服用的入口。
        composeRule.onNodeWithText("已服用").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("10分钟后提醒").performScrollTo().assertIsDisplayed()
    }

    // ---------- 拍照核对页 ----------

    // 拍照核对页的界面测试。
    //
    // 这一页最容易犯的错是**把"还没识别"显示成"没有识别到"**——
    // 那是替老人断言"你没吃药"，假终态比慢一拍严重得多。
    // 所以这里钉死四种状态各自的措辞。
    private val plan = LocalPlan(
        localId = 1L,
        title = "晚间服药",
        time = "20:00",
        medicines = listOf(
            LocalMedicine(
                name = "阿司匹林肠溶片",
                count = 1,
                note = null,
                appearance = "白色圆形片",
            ),
        ),
    )

    private fun content(
        phase: VerifyPhase,
        preview: ByteArray? = null,
        onRetake: () -> Unit = {},
        onRetry: () -> Unit = {},
    ) {
        composeRule.setContent {
            SmaTheme {
                VerifyContent(
                    phase = phase,
                    plan = plan,
                    preview = preview,
                    onTakePhoto = {},
                    onPickPhoto = {},
                    onRetake = onRetake,
                    onRetry = onRetry,
                    onBack = {},
                    onConfirmTaken = {},
                    onConfirmWithoutVerify = {},
                )
            }
        }
    }

    @Test
    fun 还没拍照时显示提示与拍照按钮() {
        content(phase = VerifyPhase.Idle)

        composeRule.onNodeWithText("请把本次要吃的药摆好，拍下药盒或药片").assertIsDisplayed()
        composeRule.onNodeWithText("拍照").assertIsDisplayed()
        composeRule.onNodeWithText("从相册选择").assertIsDisplayed()
        // 隐私透明告知。
        composeRule.onNodeWithText("照片会发送到服务器识别").assertIsDisplayed()
        // 没拍照就不能说"没有识别到"。
        composeRule.onNodeWithText("没有识别到药片，请重新拍照").assertDoesNotExist()
    }

    @Test
    fun 识别中不得出现没有识别到药片() {
        content(phase = VerifyPhase.Working)

        composeRule.onNodeWithText("正在识别药片，请稍候…").assertIsDisplayed()
        // **最要紧的一条**：识别中绝不能显示"没有识别到药片"。
        composeRule.onNodeWithText("没有识别到药片，请重新拍照").assertDoesNotExist()
        composeRule.onNodeWithText("未识别到任何药片").assertDoesNotExist()
    }

    @Test
    fun 失败时显示后端的原文并能重新拍照() {
        content(phase = VerifyPhase.Failed("AI 识别服务未配置"))

        // ⚠️ **不是「加载失败」**：那一页可能是「药不对」，
        // 说成加载失败，老人会以为是网络问题在那儿干等。
        composeRule.onNodeWithText("加载失败").assertDoesNotExist()
        composeRule.onNodeWithText("核对没通过").assertIsDisplayed()
        composeRule.onNodeWithText("AI 识别服务未配置").assertIsDisplayed()
        composeRule.onNodeWithText("重新拍照").assertIsDisplayed()
        // 失败也不能说"没有识别到"。
        composeRule.onNodeWithText("没有识别到药片，请重新拍照").assertDoesNotExist()
    }

    @Test
    fun 药名对不上时只给重新拍照不给重试() {
        // ⚠️ 药名对不上重传同一张照片**永远过不了** ——
        // 给「重试」就是让老人对着同一张错照片重传一万次。
        content(
            phase = VerifyPhase.Failed(
                message = "照片上的药名是「布洛芬缓释胶囊」，与计划的「阿司匹林肠溶片」不一致，请确认是否拿错了药",
                retryable = false,
            ),
            preview = byteArrayOf(1, 2, 3),
        )

        composeRule.onNodeWithText("核对没通过").assertIsDisplayed()
        composeRule.onNodeWithText("重新拍照").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertDoesNotExist()
    }

    @Test
    fun 网络失败时给重试因为照片还在() {
        content(
            phase = VerifyPhase.Failed("网络连接失败，请检查网络后重试", retryable = true),
            preview = byteArrayOf(1, 2, 3),
        )

        composeRule.onNodeWithText("重新拍照").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed()
    }

    @Test
    fun 失败时没有照片就不给重试() {
        // 没有照片 → 「重试」无从谈起（重试是拿同一张重传）。
        content(phase = VerifyPhase.Failed("照片读取失败，请重新拍照"), preview = null)

        composeRule.onNodeWithText("重新拍照").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertDoesNotExist()
    }

    @Test
    fun 结果一致时显示后端给的那句话() {
        content(
            phase = VerifyPhase.Done(
                VerifyResult(
                    matched = true,
                    detected = listOf(
                        DetectedMedicine(
                            name = "阿司匹林肠溶片",
                            count = 1,
                            confidence = 0.96,
                            source = "package",
                            appearance = null,
                            matchedName = "阿司匹林肠溶片",
                        ),
                    ),
                    differences = emptyList(),
                    resultMessage = "检测结果与当前服药计划一致",
                    needsManualConfirmation = false,
                )
            )
        )

        composeRule.onNodeWithText("检测结果与当前服药计划一致").assertIsDisplayed()
        // 「阿司匹林肠溶片 × 1」在"检测结果"和"本次计划要求"两张卡里各出现一次，
        // onNodeWithText 要求恰好命中一个，所以这里取第一个。
        composeRule.onAllNodesWithText("阿司匹林肠溶片 × 1").onFirst().assertIsDisplayed()
        // 一致时不出现"与计划不一致的地方"这张卡。
        composeRule.onNodeWithText("与计划不一致的地方").assertDoesNotExist()
        composeRule.onNodeWithText("本次计划要求").assertIsDisplayed()
    }

    @Test
    fun 数量不一致时逐条列出差在哪() {
        content(
            phase = VerifyPhase.Done(
                VerifyResult(
                    matched = false,
                    detected = emptyList(),
                    differences = listOf(
                        MedicineDifference(
                            name = "维生素C片",
                            expected = 2,
                            detected = 1,
                            reason = "count_mismatch",
                        ),
                    ),
                    resultMessage = "维生素C片数量与计划不一致，请重新核对",
                    needsManualConfirmation = false,
                )
            )
        )

        composeRule.onNodeWithText("与计划不一致的地方").assertIsDisplayed()
        composeRule.onNodeWithText("维生素C片").assertIsDisplayed()
        composeRule.onNodeWithText("应为 2，实为 1").assertIsDisplayed()
    }

    @Test
    fun 认不出时显示请人工确认() {
        content(
            phase = VerifyPhase.Done(
                VerifyResult(
                    matched = false,
                    detected = listOf(
                        DetectedMedicine(
                            name = "unknown",
                            count = 1,
                            confidence = 0.52,
                            source = null,
                            appearance = null,
                            matchedName = null,
                        ),
                    ),
                    differences = emptyList(),
                    resultMessage = "存在无法可靠识别的药片，请人工确认。",
                    needsManualConfirmation = true,
                )
            )
        )

        composeRule.onNodeWithText("存在无法可靠识别的药片，请人工确认。").assertIsDisplayed()
        // 认不出就不能说"不一致"——它根本就没被认出来。
        composeRule.onNodeWithText("与计划不一致的地方").assertDoesNotExist()
    }

    @Test
    fun 人工确认卡片显示的是后端给的那句话而不是写死的措辞() {
        // 需要人工确认有三种情形，各有各的说法：
        // ①有药片认不出来；②认得出外观但认不出药名；③药名疑似同药但规格可能不同。
        // 卡片上写死一句会把「计划没填外观描述」误报成「有药片认不出来」——
        // 那是**事实错误**。所以卡片必须显示后端返回的原文。
        content(
            phase = VerifyPhase.Done(
                VerifyResult(
                    matched = false,
                    detected = listOf(
                        DetectedMedicine(
                            name = "白色圆形片",
                            count = 2,
                            confidence = 0.9,
                            source = "appearance",
                            appearance = "白色圆形片",
                            matchedName = null,
                        ),
                    ),
                    differences = emptyList(),
                    resultMessage = "计划中的「A类药物」没有填写外观描述，无法核对散装药片，请人工确认。",
                    needsManualConfirmation = true,
                )
            )
        )

        // 后端给的那句原样显示。
        composeRule
            .onNodeWithText("计划中的「A类药物」没有填写外观描述，无法核对散装药片，请人工确认。")
            .assertIsDisplayed()
        // 低置信度那句**不该**出现——这次并不是「有药片认不出来」。
        composeRule.onNodeWithText("存在无法可靠识别的药片，请人工确认。").assertDoesNotExist()
    }

    @Test
    fun 拍照与相册按钮都不小于64dp() {
        content(phase = VerifyPhase.Idle)

        composeRule.onNode(hasText("拍照") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
        composeRule.onNode(hasText("从相册选择") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
    }

    @Test
    fun 重新拍照按钮不小于64dp() {
        content(phase = VerifyPhase.Done(emptyResult()))

        composeRule.onNode(hasText("重新拍照") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
    }

    @Test
    fun 小屏上不溢出且按钮都能滚到() {
        composeRule.setContent {
            SmaTheme {
                Box(Modifier.size(320.dp, 568.dp)) {
                    VerifyContent(
                        phase = VerifyPhase.Done(emptyResult()),
                        plan = plan,
                        preview = null,
                        onTakePhoto = {},
                        onPickPhoto = {},
                        onRetake = {},
                        onRetry = {},
                        onBack = {},
                        onConfirmTaken = {},
                        onConfirmWithoutVerify = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("重新拍照").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("返回").performScrollTo().assertIsDisplayed()
    }

    private fun emptyResult() = VerifyResult(
        matched = true,
        detected = emptyList(),
        differences = emptyList(),
        resultMessage = "检测结果与当前服药计划一致",
        needsManualConfirmation = false,
    )

    // ---------- 核对页：核对 + 完成服用 ----------

    /**
     * 核对**通过**时才有「确认已服用」——没核对清楚就不能写「已服用」这条记录。
     */
    @Test
    fun 核对通过时出现确认已服用() {
        content(phase = VerifyPhase.Done(matchedResult()))

        composeRule.onNodeWithText("确认已服用").assertIsDisplayed()
    }

    @Test
    fun 核对不通过时没有确认已服用() {
        content(phase = VerifyPhase.Done(mismatchedResult()))

        composeRule.onNodeWithText("确认已服用").assertDoesNotExist()
    }

    @Test
    fun 说不准时没有确认已服用() {
        content(phase = VerifyPhase.Done(unsureResult()))

        composeRule.onNodeWithText("确认已服用").assertDoesNotExist()
    }

    /**
     * 例外入口**任何时候都在**——摄像头坏了也得能吃药。
     *
     * 而且它要**二次确认**：点一下不等于立刻记录。
     */
    @Test
    fun 例外入口任何时候都在且有二次确认() {
        content(phase = VerifyPhase.Idle)

        composeRule.onNodeWithText("无法核对，直接标记已服用").assertIsDisplayed()
        composeRule.onNodeWithText("直接标记已服用？").assertDoesNotExist()

        composeRule.onNodeWithText("无法核对，直接标记已服用").performClick()
        composeRule.waitForIdle()

        // 二次确认对话框出来了。
        composeRule.onNodeWithText("直接标记已服用？").assertIsDisplayed()
        composeRule.onNodeWithText("确定").assertIsDisplayed()
        composeRule.onNodeWithText("取消").assertIsDisplayed()
    }

    @Test
    fun 例外入口在核对失败时也在() {
        content(phase = VerifyPhase.Failed("AI 识别服务未配置"))

        composeRule.onNodeWithText("无法核对，直接标记已服用").assertIsDisplayed()
        composeRule.onNodeWithText("确认已服用").assertDoesNotExist()
    }

    /**
     * **断网**时例外入口**仍然**在。
     *
     * 老人最需要的就是这个：没网络、摄像头坏了、AI 没配……
     * 这些时候也得能吃药——只是记录里会留一条「未核对」。
     */
    @Test
    fun 断网时例外入口仍然在() {
        content(phase = VerifyPhase.Failed("网络连接失败，请检查网络后重试"))

        composeRule.onNodeWithText("无法核对，直接标记已服用").assertIsDisplayed()
        // 失败文案照后端原文显示。
        composeRule.onNodeWithText("网络连接失败，请检查网络后重试").assertIsDisplayed()
        // 断网时**不能**有「确认已服用」——那是核对通过才有的。
        composeRule.onNodeWithText("确认已服用").assertDoesNotExist()
    }

    /** 断网时点例外入口，也要**二次确认**——点一下不等于立刻记一条记录。 */
    @Test
    fun 断网时点例外入口会弹二次确认() {
        content(phase = VerifyPhase.Failed("网络连接失败，请检查网络后重试"))

        composeRule.onNodeWithText("无法核对，直接标记已服用").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("直接标记已服用？").assertIsDisplayed()
        composeRule.onNodeWithText("确定").assertIsDisplayed()
        composeRule.onNodeWithText("取消").assertIsDisplayed()
    }

    private fun matchedResult() = VerifyResult(
        matched = true,
        detected = listOf(
            DetectedMedicine(
                name = "阿司匹林肠溶片",
                count = 1,
                confidence = 0.96,
                source = "reference",
                appearance = null,
                matchedName = "阿司匹林肠溶片",
            ),
        ),
        differences = emptyList(),
        resultMessage = "检测结果与当前服药计划一致",
        needsManualConfirmation = false,
    )

    private fun mismatchedResult() = VerifyResult(
        matched = false,
        detected = listOf(
            DetectedMedicine(
                name = "阿司匹林肠溶片",
                count = 2,
                confidence = 0.9,
                source = "reference",
                appearance = null,
                matchedName = null,
            ),
        ),
        differences = listOf(
            MedicineDifference(
                name = "阿司匹林肠溶片",
                expected = 1,
                detected = 2,
                reason = "count_mismatch",
            ),
        ),
        resultMessage = "「阿司匹林肠溶片」数量与计划不一致，请重新核对。",
        needsManualConfirmation = false,
    )

    private fun unsureResult() = VerifyResult(
        matched = false,
        detected = listOf(
            DetectedMedicine(
                name = "阿司匹林肠溶片",
                count = 1,
                confidence = 0.4,
                source = "reference",
                appearance = null,
                matchedName = null,
            ),
        ),
        differences = emptyList(),
        resultMessage = "存在无法可靠识别的药片，请人工确认。",
        needsManualConfirmation = true,
    )
}
