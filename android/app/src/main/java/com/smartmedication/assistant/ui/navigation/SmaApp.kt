package com.smartmedication.assistant.ui.navigation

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.smartmedication.assistant.di.AppContainer
import com.smartmedication.assistant.di.SmaViewModelFactory
import com.smartmedication.assistant.ui.home.HomeScreen
import com.smartmedication.assistant.ui.home.HomeViewModel
import com.smartmedication.assistant.ui.records.RecordsScreen
import com.smartmedication.assistant.ui.records.RecordsViewModel
import com.smartmedication.assistant.ui.settings.SettingsScreen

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

@Composable
fun SmaApp(container: AppContainer) {
    val navController = rememberNavController()
    val factory = remember(container) { SmaViewModelFactory(container) }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    Scaffold(
        bottomBar = {
            // 只有在主 tab 上才显示底栏；push 页面（Phase 3 起）不显示。
            if (currentRoute in TopLevelDestination.entries.map { it.route }) {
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
            modifier = Modifier.padding(padding),
        ) {
            composable(TopLevelDestination.HOME.route) {
                val viewModel: HomeViewModel = viewModel(factory = factory)
                HomeScreen(viewModel = viewModel, onOpenReminder = { })
            }
            composable(TopLevelDestination.RECORDS.route) {
                val viewModel: RecordsViewModel = viewModel(factory = factory)
                RecordsScreen(viewModel = viewModel)
            }
            composable(TopLevelDestination.SETTINGS.route) {
                SettingsScreen()
            }
        }
    }
}
