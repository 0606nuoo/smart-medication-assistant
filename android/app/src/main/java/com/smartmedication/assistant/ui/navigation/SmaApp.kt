package com.smartmedication.assistant.ui.navigation

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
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
import com.smartmedication.assistant.ui.records.RecordsScreen
import com.smartmedication.assistant.ui.records.RecordsViewModel
import com.smartmedication.assistant.ui.reminder.ReminderScreen
import com.smartmedication.assistant.ui.reminder.ReminderViewModel
import com.smartmedication.assistant.ui.settings.SettingsScreen
import com.smartmedication.assistant.ui.verify.VerifyImageScreen
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** 底部三个主 tab。 */
private enum class TopLevelDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    HOME("home", "首页", Icons.Filled.Home, Icons.Outlined.Home),
    RECORDS("records", "记录", Icons.Filled.History, Icons.Outlined.History),
    SETTINGS("settings", "设置", Icons.Filled.Settings, Icons.Outlined.Settings),
}

private const val ROUTE_REMINDER = "reminder/{planId}"
private const val ROUTE_PLANS = "plans"
private const val ROUTE_PLAN_FORM = "plan_form?planId={planId}"
private const val ROUTE_VERIFY = "verify/{planId}"

private val TOP_LEVEL_ROUTES = TopLevelDestination.entries.map { it.route }.toSet()

@Composable
fun SmaApp(
    container: AppContainer,
    openPlanId: StateFlow<Int>,
    onPlanOpened: () -> Unit,
) {
    val navController = rememberNavController()
    val factory = remember(container) { SmaViewModelFactory(container) }
    val scope = rememberCoroutineScope()

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // 字号档位。覆盖 LocalDensity 的 fontScale 是 Compose 里缩放 sp 单位的正规做法——
    // 比逐个改 Typography 的字号更稳，也不会漏掉某个样式。
    val fontScalePercent by container.settingsStore.fontScalePercentFlow()
        .collectAsStateWithLifecycle(initialValue = 100)
    val density = LocalDensity.current

    // 点通知进来：直接跳到那个计划的服药提醒页。
    // key 必须是**值**而不是 StateFlow 对象——用对象做 key 时 effect 只在首次
    // 组合时跑一次，通知进来（值变化）根本不会跳。
    val planIdToOpen by openPlanId.collectAsState()
    LaunchedEffect(planIdToOpen) {
        if (planIdToOpen > 0) {
            onPlanOpened()
            navController.navigate("reminder/$planIdToOpen")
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
            bottomBar = {
                // 只有在主 tab 上才显示底栏；push 页面不显示。
                if (currentRoute in TOP_LEVEL_ROUTES) {
                    NavigationBar {
                        TopLevelDestination.entries.forEach { destination ->
                            val selected = currentRoute == destination.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    if (!selected) {
                                        navController.navigate(destination.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) {
                                            destination.selectedIcon
                                        } else {
                                            destination.unselectedIcon
                                        },
                                        contentDescription = null,
                                    )
                                },
                                label = { Text(destination.label) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            NavHost(
                navController = navController,
                startDestination = TopLevelDestination.HOME.route,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                composable(TopLevelDestination.HOME.route) {
                    val viewModel: HomeViewModel = viewModel(factory = factory)
                    HomeScreen(
                        viewModel = viewModel,
                        onOpenReminder = { plan -> navController.navigate("reminder/${plan.id}") },
                    )
                }

                composable(TopLevelDestination.RECORDS.route) {
                    val viewModel: RecordsViewModel = viewModel(factory = factory)
                    RecordsScreen(viewModel = viewModel)
                }

                composable(TopLevelDestination.SETTINGS.route) {
                    SettingsScreen(
                        onOpenPlans = { navController.navigate(ROUTE_PLANS) },
                        onRemindersToggled = { enabled ->
                            // 开关一变，闹钟就得重排：关掉要把已排的撤掉，
                            // 打开要把它们排回来。
                            scope.launch { container.syncReminders() }
                        },
                    )
                }

                composable(
                    route = ROUTE_REMINDER,
                    arguments = listOf(navArgument("planId") { type = NavType.IntType }),
                ) { entry ->
                    val planId = entry.arguments?.getInt("planId") ?: 0
                    val viewModel: ReminderViewModel = viewModel(factory = factory)
                    ReminderScreen(
                        viewModel = viewModel,
                        planId = planId,
                        onBack = { navController.popBackStack() },
                        onFinished = { navController.popBackStack() },
                        onOpenVerify = { navController.navigate("verify/$planId") },
                        onNotify = container::notify,
                    )
                }

                composable(ROUTE_PLANS) {
                    val viewModel: PlanListViewModel = viewModel(factory = factory)
                    PlanListScreen(
                        viewModel = viewModel,
                        onBack = { navController.popBackStack() },
                        onCreate = { navController.navigate("plan_form?planId=-1") },
                        onEdit = { planId -> navController.navigate("plan_form?planId=$planId") },
                        // 提示条统一走最外层那一个，别在计划页另挂一个。
                        onNotify = container::notify,
                    )
                }

                composable(
                    route = ROUTE_PLAN_FORM,
                    arguments = listOf(
                        navArgument("planId") {
                            type = NavType.IntType
                            defaultValue = -1
                        }
                    ),
                ) { entry ->
                    val rawPlanId = entry.arguments?.getInt("planId") ?: -1
                    val planId = rawPlanId.takeIf { it > 0 }
                    val viewModel: PlanFormViewModel = viewModel(factory = factory)
                    PlanFormScreen(
                        viewModel = viewModel,
                        planId = planId,
                        onBack = { navController.popBackStack() },
                        onSaved = { warning ->
                            warning?.let(container::notify)
                            navController.popBackStack()
                        },
                        onNotify = container::notify,
                    )
                }

                composable(
                    route = ROUTE_VERIFY,
                    arguments = listOf(navArgument("planId") { type = NavType.IntType }),
                ) {
                    VerifyImageScreen(onBack = { navController.popBackStack() })
                }
            }
        }
    }
}
