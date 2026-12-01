package com.smartmedication.assistant.ui.navigation

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.smartmedication.assistant.alarm.NotificationHelper
import com.smartmedication.assistant.di.AppContainer
import com.smartmedication.assistant.di.SmaViewModelFactory
import com.smartmedication.assistant.ui.home.HomeScreen
import com.smartmedication.assistant.ui.home.HomeViewModel
import com.smartmedication.assistant.ui.plans.PlanFormScreen
import com.smartmedication.assistant.ui.plans.PlanFormViewModel
import com.smartmedication.assistant.ui.plans.PlanListScreen
import com.smartmedication.assistant.ui.plans.PlanListViewModel
import com.smartmedication.assistant.ui.records.RecordsViewModel
import com.smartmedication.assistant.ui.reminder.ReminderScreen
import com.smartmedication.assistant.ui.reminder.ReminderViewModel
import com.smartmedication.assistant.ui.settings.SettingsScreen
import com.smartmedication.assistant.ui.settings.SettingsViewModel
import com.smartmedication.assistant.ui.verify.VerifyImageScreen
import com.smartmedication.assistant.ui.verify.VerifyImageViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private const val ROUTE_HOME = "home"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_PLANS = "plans"
private const val ROUTE_PLAN_FORM = "plan_form?planLocalId={planLocalId}"
private const val ROUTE_REMINDER = "reminder/{planLocalId}"
private const val ROUTE_VERIFY = "verify/{planLocalId}"

/**
 * 应用外壳。
 *
 * **没有底部导航栏**——顶层只有首页和设置两屏：
 * 记录是首页里独立一组的入口行打开的底部弹层，计划与设置是首页里的入口行。
 * 没有底栏之后，**每个 push 页面都要有返回箭头**（底栏原来承担的那部分导航职责）。
 *
 * 提示条仍然**只有这一个**：`SnackbarHost` 挂在最外层的 Scaffold 上。
 */
@Composable
fun SmaApp(
    container: AppContainer,
    openPlanLocalId: StateFlow<Long>,
    onPlanOpened: () -> Unit,
) {
    val navController = rememberNavController()
    val factory = remember(container) { SmaViewModelFactory(container) }
    val scope = rememberCoroutineScope()

    // 字号档位。覆盖 LocalDensity 的 fontScale 是 Compose 里缩放 sp 单位的正规做法——
    // 比逐个改 Typography 的字号更稳，也不会漏掉某个样式。
    val fontScalePercent by container.settingsStore.fontScalePercentFlow()
        .collectAsStateWithLifecycle(initialValue = 100)
    val density = LocalDensity.current

    // 点通知进来：直接跳到那个计划的服药提醒页。
    // key 必须是**值**而不是 StateFlow 对象——用对象做 key 时 effect 只在首次
    // 组合时跑一次，通知进来（值变化）根本不会跳。
    val planLocalIdToOpen by openPlanLocalId.collectAsState()
    LaunchedEffect(planLocalIdToOpen) {
        if (planLocalIdToOpen > 0L) {
            onPlanOpened()
            navController.navigate("reminder/$planLocalIdToOpen") {
                // ⚠️ **连点不叠页**：老人点两下（或者连点两条通知）
                // 不该在返回栈里叠两个提醒页。
                // 同一条计划重复点 → 已经在栈顶就不再压一层。
                launchSingleTop = true
            }
        }
    }

    // 首次进入就问一次通知权限：这个 App 的全部价值就在"到点提醒"，
    // 没有通知权限等于没有 App。拒绝也不影响使用（设置页里还能再开）。
    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !NotificationHelper.areNotificationsEnabled(context)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(container) {
        container.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    CompositionLocalProvider(
        LocalDensity provides Density(density.density, fontScalePercent / 100f)
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { padding ->
            NavHost(
                navController = navController,
                startDestination = ROUTE_HOME,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                composable(ROUTE_HOME) {
                    val homeViewModel: HomeViewModel = viewModel(factory = factory)
                    val recordsViewModel: RecordsViewModel = viewModel(factory = factory)
                    HomeScreen(
                        viewModel = homeViewModel,
                        recordsViewModel = recordsViewModel,
                        // 首页的入口是「今日服药计划」的**行**（带时间闸门），
                        // 这里只负责把本地 id 换成路由。
                        onOpenReminder = { planLocalId ->
                            navController.navigate("reminder/$planLocalId") {
                                // 同上：连点计划行不叠两个提醒页。
                                launchSingleTop = true
                            }
                        },
                        onOpenPlans = { navController.navigate(ROUTE_PLANS) },
                        onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                        // 提示条走**全局那一个**（见上面的 SnackbarHost）——
                        // 首页不要自己再挂一个。
                        onNotify = container::notify,
                        onSyncNow = {
                            scope.launch { container.syncEngine.syncOnce() }
                        },
                        onAutoSync = { container.syncEngine.requestSyncThrottled() },
                    )
                }

                composable(ROUTE_SETTINGS) {
                    val viewModel: SettingsViewModel = viewModel(factory = factory)
                    SettingsScreen(
                        viewModel = viewModel,
                        onRemindersToggled = { enabled ->
                            // 开关一变，闹钟就得重排：关掉要把已排的撤掉，
                            // 打开要把它们排回来。
                            scope.launch { container.rescheduleAlarms() }
                        },
                        onBack = { navController.popBackStack() },
                        onNotify = container::notify,
                    )
                }

                composable(ROUTE_PLANS) {
                    val viewModel: PlanListViewModel = viewModel(factory = factory)
                    PlanListScreen(
                        viewModel = viewModel,
                        onBack = { navController.popBackStack() },
                        onCreate = { navController.navigate("plan_form?planLocalId=-1") },
                        onEdit = { planLocalId ->
                            navController.navigate("plan_form?planLocalId=$planLocalId")
                        },
                        // 提示条统一走最外层那一个，别在计划页另挂一个。
                        onNotify = container::notify,
                    )
                }

                composable(
                    route = ROUTE_PLAN_FORM,
                    arguments = listOf(
                        navArgument("planLocalId") {
                            type = NavType.LongType
                            defaultValue = -1L
                        }
                    ),
                ) { entry ->
                    val rawPlanLocalId = entry.arguments?.getLong("planLocalId") ?: -1L
                    val planLocalId = rawPlanLocalId.takeIf { it > 0L }
                    val viewModel: PlanFormViewModel = viewModel(factory = factory)
                    PlanFormScreen(
                        viewModel = viewModel,
                        planLocalId = planLocalId,
                        onBack = { navController.popBackStack() },
                        onSaved = { warning ->
                            warning?.let(container::notify)
                            navController.popBackStack()
                        },
                        onNotify = container::notify,
                    )
                }

                composable(
                    route = ROUTE_REMINDER,
                    arguments = listOf(
                        navArgument("planLocalId") { type = NavType.LongType },
                    ),
                ) { entry ->
                    val planLocalId = entry.arguments?.getLong("planLocalId") ?: 0L
                    val viewModel: ReminderViewModel = viewModel(factory = factory)
                    ReminderScreen(
                        viewModel = viewModel,
                        planLocalId = planLocalId,
                        onBack = { navController.popBackStack() },
                        onFinished = { navController.popBackStack() },
                        onOpenVerify = { navController.navigate("verify/$planLocalId") },
                        onNotify = container::notify,
                    )
                }

                composable(
                    route = ROUTE_VERIFY,
                    arguments = listOf(
                        navArgument("planLocalId") { type = NavType.LongType },
                    ),
                ) { entry ->
                    val planLocalId = entry.arguments?.getLong("planLocalId") ?: 0L
                    val viewModel: VerifyImageViewModel = viewModel(factory = factory)
                    VerifyImageScreen(
                        viewModel = viewModel,
                        planLocalId = planLocalId,
                        onBack = { navController.popBackStack() },
                        // 这一顿已经记上了 → 退回提醒页（它会重新读本地库，显示「已完成」）。
                        onCompleted = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}
