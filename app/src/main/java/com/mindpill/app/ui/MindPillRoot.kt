package com.mindpill.app.ui

import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ripple
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mindpill.app.appContainer
import com.mindpill.app.ui.components.GlassBackground
import com.mindpill.app.ui.components.GlassBlur
import com.mindpill.app.ui.components.GlassLayer
import com.mindpill.app.ui.components.LocalGlassBlur
import com.mindpill.app.ui.components.LocalLockPin
import com.mindpill.app.ui.components.fluidPress
import com.mindpill.app.ui.components.glass
import com.mindpill.app.ui.components.glassSource
import com.mindpill.app.ui.components.rememberBlurAvailable
import com.mindpill.app.ui.components.transitionBlur
import dev.chrisbanes.haze.HazeState
import com.mindpill.app.ui.screens.BattleScreen
import com.mindpill.app.ui.screens.BlocksScreen
import com.mindpill.app.ui.screens.OnboardingScreen
import com.mindpill.app.ui.screens.ProgressScreen
import com.mindpill.app.ui.screens.SettingsScreen
import com.mindpill.app.ui.screens.TodayScreen
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion
import com.mindpill.app.ui.theme.MindPillTheme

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
    val systemDark = isSystemInDarkTheme()
    val dark = settings?.themeMode?.isDark(systemDark) ?: systemDark

    val blurAvailable = rememberBlurAvailable()
    val hazeState = remember { HazeState() }

    SystemBarsFor(dark)
    MindPillTheme(dark = dark) {
      CompositionLocalProvider(LocalGlassBlur provides GlassBlur(hazeState, blurAvailable)) {
        GlassBackground {
            val loaded = settings ?: return@GlassBackground
            val start = remember { if (loaded.onboardingDone) Tab.TODAY.route else ONBOARDING }
            CompositionLocalProvider(LocalLockPin provides loaded.lockPinHash) {
                AppNavigation(start)
            }
        }
      }
    }
}

/** Light or dark status/navigation bar icons to match the active theme. */
@Composable
private fun SystemBarsFor(dark: Boolean) {
    val activity = LocalContext.current as? ComponentActivity ?: return
    DisposableEffect(dark) {
        val style = if (dark) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        }
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        onDispose { }
    }
}

// Spring-driven screen transitions: tabs cross-fade with a slight depth scale, pushed screens slide.
private val tabEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    fadeIn(MindMotion.standard()) + scaleIn(MindMotion.standard(), initialScale = 0.97f)
}
private val tabExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    fadeOut(MindMotion.quick()) + scaleOut(MindMotion.quick(), targetScale = 1.02f)
}
private val pushEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    slideInHorizontally(MindMotion.offset) { it / 3 } + fadeIn(MindMotion.standard())
}
private val pushPopExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    slideOutHorizontally(MindMotion.offset) { it / 3 } + fadeOut(MindMotion.quick())
}

@Composable
private fun AppNavigation(start: String) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val openSettings = { nav.navigate(SETTINGS) { launchSingleTop = true } }

    Scaffold(
        containerColor = Color.Transparent,
        contentColor = MindColors.TextPrimary,
        bottomBar = { if (Tab.entries.any { it.route == route }) GlassNavBar(nav, route) },
    ) { padding ->
        NavHost(
            nav,
            startDestination = start,
            // Screen content is the middle blur layer: the nav bar above blurs it live.
            modifier = Modifier.padding(padding).glassSource(GlassLayer.CONTENT),
            enterTransition = tabEnter,
            exitTransition = tabExit,
            popEnterTransition = tabEnter,
            popExitTransition = tabExit,
        ) {
            composable(Tab.TODAY.route) { Box(transitionBlur()) { TodayScreen(onSettings = openSettings, onSetup = { nav.navigate(ONBOARDING) }) } }
            composable(Tab.BLOCKS.route) { Box(transitionBlur()) { BlocksScreen(onSettings = openSettings) } }
            composable(Tab.BATTLE.route) { Box(transitionBlur()) { BattleScreen(onSettings = openSettings) } }
            composable(Tab.PROGRESS.route) { Box(transitionBlur()) { ProgressScreen(onSettings = openSettings) } }
            composable(SETTINGS, enterTransition = pushEnter, popExitTransition = pushPopExit) {
                Box(transitionBlur()) { SettingsScreen(onBack = { nav.popBackStack() }, onRunWizard = { nav.navigate(ONBOARDING) }) }
            }
            composable(ONBOARDING, enterTransition = pushEnter, popExitTransition = pushPopExit) {
                Box(transitionBlur()) { OnboardingScreen(onDone = {
                    nav.navigate(Tab.TODAY.route) {
                        popUpTo(nav.graph.id) { inclusive = true }
                        launchSingleTop = true
                    }
                }) }
            }
        }
    }
}

/** Floating frosted navigation bar; the selected tab's pill springs in. */
@Composable
private fun GlassNavBar(nav: NavHostController, route: String?) {
    Row(
        Modifier
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .fillMaxWidth()
            .height(68.dp)
            .glass(RoundedCornerShape(28.dp), strong = true, elevation = 18.dp)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { tab ->
            val selected = route == tab.route
            NavItem(tab, selected, Modifier.weight(1f)) {
                nav.navigate(tab.route) {
                    popUpTo(Tab.TODAY.route) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }
        }
    }
}

@Composable
private fun NavItem(tab: Tab, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = MindColors
    val indicator by animateFloatAsState(if (selected) 1f else 0f, MindMotion.bouncy(0.001f), label = "indicator")
    val iconTint by animateColorAsState(if (selected) p.OnAmber else p.TextSecondary, MindMotion.quick(), label = "tint")
    val labelColor by animateColorAsState(if (selected) p.Accent else p.TextSecondary, MindMotion.quick(), label = "label")
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier
            .fillMaxHeight()
            .fluidPress(interaction)
            .clip(RoundedCornerShape(22.dp))
            .selectable(selected = selected, onClick = onClick, role = Role.Tab, interactionSource = interaction, indication = ripple()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(width = 56.dp, height = 30.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = indicator.coerceIn(0f, 1f)
                        scaleX = 0.6f + 0.4f * indicator
                        scaleY = 0.85f + 0.15f * indicator
                    }
                    .clip(RoundedCornerShape(15.dp))
                    .background(p.Amber),
            )
            Icon(tab.icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(22.dp))
        }
        Text(
            tab.label,
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
