package com.mindpill.app.ui

import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.appContainer
import com.mindpill.app.ui.components.GlassBackground
import com.mindpill.app.ui.components.GlassBlur
import com.mindpill.app.ui.components.LocalBottomChrome
import com.mindpill.app.ui.components.LocalGlassBlur
import com.mindpill.app.ui.components.BackdropHaze
import com.mindpill.app.ui.components.LocalBackdropHaze
import com.mindpill.app.ui.components.LocalBlurPaused
import com.mindpill.app.ui.components.LocalScreenHaze
import com.mindpill.app.ui.components.LocalGlassLevel
import com.mindpill.app.ui.components.GlassTuning
import com.mindpill.app.data.settings.AppSettings
import com.mindpill.app.ui.components.LocalLockPin
import com.mindpill.app.ui.components.LocalPageVisible
import com.mindpill.app.ui.components.fluidPress
import com.mindpill.app.ui.components.glass
import com.mindpill.app.ui.components.rememberBlurAvailable
import com.mindpill.app.ui.screens.AlarmSettingsScreen
import com.mindpill.app.ui.screens.BattleScreen
import com.mindpill.app.ui.screens.BlocksScreen
import com.mindpill.app.ui.screens.CalmScreen
import com.mindpill.app.ui.screens.ClockScreen
import com.mindpill.app.ui.screens.OnboardingScreen
import com.mindpill.app.ui.screens.ProgressScreen
import com.mindpill.app.ui.screens.SettingsScreen
import com.mindpill.app.ui.screens.TodayScreen
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion
import com.mindpill.app.ui.theme.MindPillTheme
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch

private enum class Tab(val label: String, val icon: ImageVector) {
    TODAY("Today", Icons.Rounded.Today),
    BLOCKS("Blocks", Icons.Rounded.Lock),
    BATTLE("Battle", Icons.Rounded.EmojiEvents),
    PROGRESS("Progress", Icons.Rounded.Insights),
    CLOCK("Clock", Icons.Rounded.Alarm),
    CALM("Calm", Icons.Rounded.Spa),
}

/** Full-screen pages pushed over the tabs. */
private enum class Screen { SETTINGS, ALARM_SETTINGS, ONBOARDING }

@Composable
fun MindPillRoot(openClockRequest: Int = 0, openCalmRequest: Int = 0) {
    val context = LocalContext.current
    val settings by remember { context.appContainer.settings.settings }.collectAsStateWithLifecycle(initialValue = null)
    val systemDark = isSystemInDarkTheme()
    val dark = settings?.themeMode?.isDark(systemDark) ?: systemDark

    val blurAvailable = rememberBlurAvailable()
    val backdropHaze = remember { BackdropHaze() }

    SystemBarsFor(dark)
    MindPillTheme(dark = dark) {
      // Glass translucency: the live slider preview while dragging, otherwise the saved value.
      val livePreview by GlassTuning.live.collectAsStateWithLifecycle()
      val savedGlass = settings?.glassTranslucency ?: AppSettings.DEFAULT_GLASS
      LaunchedEffect(savedGlass) { GlassTuning.onSaved(savedGlass) }
      val glassLevel = livePreview ?: GlassTuning.quantize(savedGlass)
      CompositionLocalProvider(
          LocalGlassBlur provides GlassBlur(blurAvailable),
          LocalBackdropHaze provides backdropHaze,
          LocalGlassLevel provides glassLevel,
      ) {
        GlassBackground {
            val loaded = settings ?: return@GlassBackground
            val firstRun = remember { !loaded.onboardingDone }
            CompositionLocalProvider(LocalLockPin provides loaded.lockPinHash) {
                AppNavigation(firstRun, openClockRequest, openCalmRequest)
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

private fun stackSaver() = listSaver<SnapshotStateList<Screen>, String>(
    save = { stack -> stack.map { it.name } },
    restore = { names -> names.map(Screen::valueOf).toMutableStateList() },
)

/**
 * Navigation without fades: only the tab on screen is composed (its state is saved while away),
 * and pushed pages slide in over the tabs edge to edge. Pages are transparent over the shared
 * backdrop, so nothing ever dims or flashes the background.
 */
@Composable
private fun AppNavigation(firstRun: Boolean, openClockRequest: Int, openCalmRequest: Int) {
    val scope = rememberCoroutineScope()
    val tabs = rememberTabsState()
    val stack = rememberSaveable(saver = stackSaver()) {
        mutableStateListOf<Screen>().apply { if (firstRun) add(Screen.ONBOARDING) }
    }
    // The tabs are only built once the first-run wizard is finished.
    var tabsReady by rememberSaveable { mutableStateOf(!firstRun) }

    fun push(screen: Screen) {
        if (stack.lastOrNull() != screen) stack.add(screen)
    }
    val pop: () -> Unit = { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }

    // Opened from a clock notification (alarm reminder, timer, missed alarm): jump to the Clock tab.
    LaunchedEffect(openClockRequest) {
        if (openClockRequest > 0 && tabsReady) {
            stack.clear()
            tabs.select(Tab.CLOCK.ordinal, animate = false)
        }
    }
    // Opened from the Focus & Calm notification: the Calm tab, beside Clock.
    LaunchedEffect(openCalmRequest) {
        if (openCalmRequest > 0 && tabsReady) {
            stack.clear()
            tabs.select(Tab.CALM.ordinal, animate = false)
        }
    }

    val transition = updateTransition(stack.toList(), label = "stack")
    // 0 = tabs on screen, 1 = tabs slid fully off to the left under a pushed page.
    val covered by transition.animateFloat({ MindMotion.screen(0.001f) }, label = "covered") { if (it.isEmpty()) 0f else 1f }

    // Live blur pauses while a page slides in or out: the slide is pure GPU translation.
    CompositionLocalProvider(LocalBlurPaused provides transition.isRunning) {
    Box(Modifier.fillMaxSize()) {
        if (tabsReady) {
            MainTabs(
                tabs = tabs,
                visible = stack.isEmpty(),
                onSettings = { push(Screen.SETTINGS) },
                onSetup = { push(Screen.ONBOARDING) },
                onOpenCalm = { scope.launch { tabs.select(Tab.CALM.ordinal) } },
                onAlarmSettings = { push(Screen.ALARM_SETTINGS) },
                modifier = Modifier
                    .graphicsLayer {
                        translationX = -covered * size.width
                        // Fully covered: skip drawing it at all (no mid-transition fade).
                        alpha = if (covered >= 0.999f) 0f else 1f
                    }
                    .then(if (stack.isEmpty()) Modifier else Modifier.clearAndSetSemantics { }),
            )
        }

        val saved = rememberSaveableStateHolder()
        transition.AnimatedContent(
            transitionSpec = { stackSlide() },
            contentKey = { it.lastOrNull() },
        ) { target ->
            when (val top = target.lastOrNull()) {
                null -> Box(Modifier.fillMaxSize())
                else -> saved.SaveableStateProvider(top.name) {
                    PushedScreen(
                        screen = top,
                        onBack = pop,
                        onRunWizard = { push(Screen.ONBOARDING) },
                        onAlarmSettings = { push(Screen.ALARM_SETTINGS) },
                        onOnboardingDone = {
                            tabsReady = true
                            stack.clear()
                            scope.launch { tabs.select(Tab.TODAY.ordinal, animate = false) }
                        },
                    )
                }
            }
        }
        // Forget a page's scroll position etc. once it is popped (like a back stack would).
        LaunchedEffect(transition.currentState, transition.targetState) {
            if (!transition.isRunning) {
                Screen.entries.filter { it !in stack }.forEach { saved.removeState(it.name) }
            }
        }
    }

    }

    // Back: pop a pushed page; never pop the first-run wizard off an empty app.
    BackHandler(enabled = stack.isNotEmpty() && (tabsReady || stack.size > 1)) { pop() }
}

/** Push = new page in from the right while the old one leaves left; pop is the mirror image. */
private fun AnimatedContentTransitionScope<List<Screen>>.stackSlide(): ContentTransform {
    val forward = targetState.size >= initialState.size
    val enter: EnterTransition = slideInHorizontally(MindMotion.screenOffset) { w -> if (forward) w else -w }
    val exit: ExitTransition = slideOutHorizontally(MindMotion.screenOffset) { w -> if (forward) -w else w }
    return enter togetherWith exit
}

@Composable
private fun PushedScreen(
    screen: Screen,
    onBack: () -> Unit,
    onRunWizard: () -> Unit,
    onAlarmSettings: () -> Unit,
    onOnboardingDone: () -> Unit,
) {
    when (screen) {
        Screen.SETTINGS -> SettingsScreen(onBack = onBack, onRunWizard = onRunWizard)
        Screen.ALARM_SETTINGS -> AlarmSettingsScreen(onBack = onBack)
        Screen.ONBOARDING -> OnboardingScreen(onDone = onOnboardingDone)
    }
}

/**
 * The selected tab and the slide between tabs. A switch is one directional slide between the two
 * pages involved, even for distant tabs; the slide is read in the graphics layer only, so the
 * pages themselves don't recompose while it runs.
 */
@Stable
private class TabsState(initial: Int) {
    var current by mutableIntStateOf(initial)
        private set
    var previous by mutableIntStateOf(initial)
        private set
    val progress = Animatable(1f)

    suspend fun select(index: Int, animate: Boolean = true) {
        if (index == current) return
        // Interrupted mid-slide: continue from whichever page is mostly on screen.
        previous = if (progress.value < 0.5f) previous else current
        current = index
        if (animate) {
            progress.snapTo(0f)
            progress.animateTo(1f, MindMotion.screen(0.001f))
        } else {
            progress.snapTo(1f)
        }
    }

    companion object {
        val Saver: Saver<TabsState, Int> = Saver(save = { it.current }, restore = { TabsState(it) })
    }
}

@Composable
private fun rememberTabsState(): TabsState = rememberSaveable(saver = TabsState.Saver) { TabsState(Tab.TODAY.ordinal) }

@Composable
private fun MainTabs(
    tabs: TabsState,
    visible: Boolean,
    onSettings: () -> Unit,
    onSetup: () -> Unit,
    onOpenCalm: () -> Unit,
    onAlarmSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val select: (Tab) -> Unit = { tab -> scope.launch { tabs.select(tab.ordinal) } }
    // Only the tab on screen is composed (plus the outgoing one while it slides away). Each tab's
    // state (scroll position, sections) lives in the saveable holder, and view models are kept,
    // so coming back is instant without hidden tabs costing any layout, draw or blur work.
    val saved = rememberSaveableStateHolder()
    // One small blur state per tab: a tab's list feeds only its own top bar and the tab bar.
    val tabHaze = remember { Tab.entries.associateWith { HazeState() } }
    val sliding = tabs.progress.isRunning
    // Pages run edge to edge and scroll under the floating tab bar, which live-blurs them.
    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalBottomChrome provides NavBarSpace,
            LocalBlurPaused provides (LocalBlurPaused.current || sliding),
        ) {
            Tab.entries.forEach { tab ->
                val index = tab.ordinal
                val shown = index == tabs.current
                if (!shown && !(sliding && index == tabs.previous)) return@forEach
                key(tab) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = tabs.progress.value
                                val dir = if (tabs.current >= tabs.previous) 1f else -1f
                                translationX = if (index == tabs.current) dir * (1f - p) * size.width else -dir * p * size.width
                            }
                            .then(if (shown) Modifier else Modifier.clearAndSetSemantics { }),
                    ) {
                        saved.SaveableStateProvider(tab.name) {
                            CompositionLocalProvider(
                                LocalPageVisible provides (visible && shown),
                                LocalScreenHaze provides tabHaze.getValue(tab),
                            ) {
                                when (tab) {
                                    Tab.TODAY -> TodayScreen(onSettings = onSettings, onSetup = onSetup, onOpenCalm = onOpenCalm)
                                    Tab.BLOCKS -> BlocksScreen(onSettings = onSettings)
                                    Tab.BATTLE -> BattleScreen(onSettings = onSettings)
                                    Tab.PROGRESS -> ProgressScreen(onSettings = onSettings)
                                    Tab.CLOCK -> ClockScreen(onSettings = onSettings, onAlarmSettings = onAlarmSettings)
                                    Tab.CALM -> CalmScreen(onSettings = onSettings)
                                }
                            }
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalScreenHaze provides tabHaze.getValue(Tab.entries[tabs.current])) {
                GlassNavBar(tabs.current, select, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
    // Back from another tab returns to Today first, as before (only while no page covers the tabs).
    BackHandler(enabled = visible && tabs.current != Tab.TODAY.ordinal) { select(Tab.TODAY) }
}

/** Bar height plus its margins: the space each page keeps clear at the bottom of its list. */
private val NavBarSpace = 62.dp + 8.dp + 8.dp

/**
 * Floating Liquid Glass tab bar: a compact six-item pill that live-blurs the page scrolling under
 * it (half-resolution GPU blur, sampled from the page's list).
 */
@Composable
private fun GlassNavBar(selected: Int, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxWidth()
            .height(62.dp)
            .glass(RoundedCornerShape(31.dp), strong = true, elevation = 10.dp, live = true)
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { tab ->
            NavItem(tab, selected == tab.ordinal, Modifier.weight(1f)) { onSelect(tab) }
        }
    }
}

@Composable
private fun NavItem(tab: Tab, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = MindColors
    // One spring drives the pill, the icon tint and the label colour together.
    val indicator by animateFloatAsState(if (selected) 1f else 0f, MindMotion.bouncy(0.001f), label = "indicator")
    val interaction = remember { MutableInteractionSource() }
    val t = indicator.coerceIn(0f, 1f)
    Column(
        modifier
            .fillMaxHeight()
            .fluidPress(interaction)
            .clip(RoundedCornerShape(20.dp))
            .selectable(selected = selected, onClick = onClick, role = Role.Tab, interactionSource = interaction, indication = ripple()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(width = 44.dp, height = 28.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = indicator.coerceIn(0f, 1f)
                        scaleX = 0.6f + 0.4f * indicator
                        scaleY = 0.85f + 0.15f * indicator
                    }
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.Amber),
            )
            Icon(tab.icon, contentDescription = null, tint = lerp(p.TextSecondary, p.OnAmber, t), modifier = Modifier.size(20.dp))
        }
        Text(
            tab.label,
            style = NavLabelStyle,
            color = lerp(p.TextSecondary, p.Accent, t),
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}

private val NavLabelStyle = androidx.compose.ui.text.TextStyle(fontSize = 10.5.sp, lineHeight = 13.sp, letterSpacing = 0.sp)
