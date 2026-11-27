package com.mindpill.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mindpill.app.appContainer
import com.mindpill.app.ui.screens.BattleScreen
import com.mindpill.app.ui.screens.BlocksScreen
import com.mindpill.app.ui.screens.OnboardingScreen
import com.mindpill.app.ui.screens.ProgressScreen
import com.mindpill.app.ui.screens.SettingsScreen
import com.mindpill.app.ui.screens.TodayScreen
import com.mindpill.app.ui.theme.MindColors

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    TODAY("today", "Today", Icons.Rounded.Today),
    BLOCKS("blocks", "Blocks", Icons.Rounded.Lock),
    BATTLE("battle", "Battle", Icons.Rounded.EmojiEvents),
    PROGRESS("progress", "Progress", Icons.Rounded.Insights),
}

private const val SETTINGS = "settings"
private const val ONBOARDING = "onboarding"

@Composable
fun MindPillRoot() {
    val context = LocalContext.current
    val settings by remember { context.appContainer.settings.settings }.collectAsStateWithLifecycle(initialValue = null)
    val loaded = settings
    if (loaded == null) {
        Box(Modifier.fillMaxSize().background(MindColors.Background))
        return
    }
    val start = remember { if (loaded.onboardingDone) Tab.TODAY.route else ONBOARDING }
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val openSettings = { nav.navigate(SETTINGS) { launchSingleTop = true } }

    Scaffold(
        containerColor = MindColors.Background,
        bottomBar = {
            if (Tab.entries.any { it.route == route }) BottomBar(nav, route)
        },
    ) { padding ->
        NavHost(nav, startDestination = start, modifier = Modifier.padding(padding)) {
            composable(Tab.TODAY.route) { TodayScreen(onSettings = openSettings, onSetup = { nav.navigate(ONBOARDING) }) }
            composable(Tab.BLOCKS.route) { BlocksScreen(onSettings = openSettings) }
            composable(Tab.BATTLE.route) { BattleScreen(onSettings = openSettings) }
            composable(Tab.PROGRESS.route) { ProgressScreen(onSettings = openSettings) }
            composable(SETTINGS) { SettingsScreen(onBack = { nav.popBackStack() }, onRunWizard = { nav.navigate(ONBOARDING) }) }
            composable(ONBOARDING) {
                OnboardingScreen(onDone = {
                    nav.navigate(Tab.TODAY.route) {
                        popUpTo(nav.graph.id) { inclusive = true }
                        launchSingleTop = true
                    }
                })
            }
        }
    }
}

@Composable
private fun BottomBar(nav: NavHostController, route: String?) {
    NavigationBar(containerColor = MindColors.Card, tonalElevation = androidx.compose.ui.unit.Dp(0f)) {
        Tab.entries.forEach { tab ->
            NavigationBarItem(
                selected = route == tab.route,
                onClick = {
                    nav.navigate(tab.route) {
                        popUpTo(Tab.TODAY.route) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = { Icon(tab.icon, contentDescription = null) },
                label = { Text(tab.label) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MindColors.OnAmber,
                    selectedTextColor = MindColors.Amber,
                    indicatorColor = MindColors.Amber,
                    unselectedIconColor = MindColors.TextSecondary,
                    unselectedTextColor = MindColors.TextSecondary,
                ),
            )
        }
    }
}
