package com.smartmedication.assistant.ui.navigation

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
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
fun SmaApp(container: AppContainer) {
    val navController = rememberNavController()
    val factory = remember(container) { SmaViewModelFactory(container) }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(container) {
        container.messages.collect { snackbarHostState.showSnackbar(it) }
    }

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
                                    imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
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
                    onBack = { navController.popBackStack() },
                    planId = planId,
                    onSaved = { navController.popBackStack() },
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
