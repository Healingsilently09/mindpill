package com.mindpill.app.ui

import com.mindpill.app.ui.components.glow
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.core.tween
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.delay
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
import androidx.compose.material.icons.automirrored.rounded.MenuBook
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
import com.mindpill.app.ui.components.MotionTracker
import com.mindpill.app.ui.components.LocalBlurGate
import com.mindpill.app.ui.components.LocalMotionTracker
import com.mindpill.app.ui.components.rememberBlurGate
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
import com.mindpill.app.ui.screens.StudyModeScreen
import com.mindpill.app.ui.screens.LoginScreen
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion
import com.mindpill.app.ui.theme.MindPillTheme
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch

/** The tabs, in bar order. */
private enum class Tab(val label: String, val icon: ImageVector) {
    TODAY("Today", Icons.Rounded.Today),
    STUDY("Study", Icons.AutoMirrored.Rounded.MenuBook),
    BLOCK("Block", Icons.Rounded.Lock),
    CLOCK("Clock", Icons.Rounded.Alarm),
    CALM("Calm", Icons.Rounded.Spa),
    BATTLE("Battle", Icons.Rounded.EmojiEvents),
    PROGRESS("Progress", Icons.Rounded.Insights),
    ;

    companion object {
        val items: List<NavTab> = entries.map { NavTab(it.label, it.icon) }
    }
}

/** Full-screen pages pushed over the tabs. */
private enum class Screen { SETTINGS, ALARM_SETTINGS, ONBOARDING, ACCOUNT }

@Composable
fun MindPillRoot(openClockRequest: Int = 0, openCalmRequest: Int = 0, openStudyRequest: Int = 0) {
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
        Box(Modifier.fillMaxSize()) {
            GlassBackground {
                val loaded = settings ?: return@GlassBackground
                val firstRun = remember { !loaded.onboardingDone }
                CompositionLocalProvider(LocalLockPin provides loaded.lockPinHash) {
                    AppNavigation(firstRun, openClockRequest, openCalmRequest, openStudyRequest)
                }
            }
            // The app builds underneath while the splash shows, so it's ready when it lifts.
            LaunchSplash()
        }
      }
    }
}

/** How long the MindPill splash stays on screen at launch (then it fades out quickly). */
private const val SPLASH_MS = 1_600L

/**
 * The MindPill splash: shown for [SPLASH_MS] when the app starts, then it fades away to what's
 * underneath: on the very first launch that's setup, which opens with the optional Google
 * sign-in; afterwards, the tabs. Shown once per launch (not again on rotation), and it takes no
 * touches through to the screen below while visible.
 */
@Composable
private fun LaunchSplash() {
    var shown by rememberSaveable { mutableStateOf(true) }
    if (!shown) return
    var leaving by remember { mutableStateOf(false) }
    var entered by remember { mutableStateOf(false) }
    // Every motion here is a graphicsLayer transform or a cached glow's alpha, read in the draw
    // phase: the splash never recomposes or re-lays out while it animates.
    val alpha = animateFloatAsState(if (leaving) 0f else 1f, tween(260), label = "splash", finishedListener = { if (leaving) shown = false })
    val logo = animateFloatAsState(if (entered) 1f else 0.82f, MindMotion.bouncy(), label = "logo")
    val rise = animateFloatAsState(if (entered) 0f else 1f, tween(520, delayMillis = 120, easing = FastOutSlowInEasing), label = "rise")
    val pulse = rememberInfiniteTransition(label = "glow").animateFloat(
        initialValue = 0.55f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse",
    )
    LaunchedEffect(Unit) {
        entered = true
        delay(SPLASH_MS)
        leaving = true
    }
    val p = MindColors
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha.value }
            .background(p.Background)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .semantics { contentDescription = "MindPill" },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center) {
                // Coral halo breathing behind the brain (cached gradient, alpha-only per frame).
                Spacer(Modifier.size(220.dp).glow(radiusScale = 0.5f, intensity = { pulse.value * logo.value.coerceAtMost(1f) }))
                Image(
                    painter = painterResource(com.mindpill.app.R.drawable.brain_happy),
                    contentDescription = null,
                    modifier = Modifier.size(128.dp).graphicsLayer {
                        scaleX = logo.value
                        scaleY = logo.value
                    },
                )
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    translationY = rise.value * 24.dp.toPx()
                    this.alpha = 1f - rise.value
                },
            ) {
                Text("MindPill", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = p.TextPrimary)
                Spacer(Modifier.height(6.dp))
                Text("Scroll on purpose.", style = MaterialTheme.typography.bodyLarge, color = p.Accent)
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
private fun AppNavigation(firstRun: Boolean, openClockRequest: Int, openCalmRequest: Int, openStudyRequest: Int) {
    val scope = rememberCoroutineScope()
    // The selected tab survives rotation and process death (rememberSaveable inside).
    val pager = rememberPagerState { Tab.entries.size }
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
            pager.scrollToPage(Tab.CLOCK.ordinal)
        }
    }
    // Opened from the Focus & Calm notification: the Calm tab, beside Clock.
    LaunchedEffect(openCalmRequest) {
        if (openCalmRequest > 0 && tabsReady) {
            stack.clear()
            pager.scrollToPage(Tab.CALM.ordinal)
        }
    }
    // Opened from a study session's notification or the Dynamic Island.
    LaunchedEffect(openStudyRequest) {
        if (openStudyRequest > 0 && tabsReady) {
            stack.clear()
            pager.scrollToPage(Tab.STUDY.ordinal)
        }
    }

    // Which screen is showing, for the per-screen smoothness numbers in Settings → Diagnostics.
    LaunchedEffect(pager, stack) {
        snapshotFlow { stack.lastOrNull()?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: Tab.entries[pager.settledPage].label }
            .collect { com.mindpill.app.diagnostics.FrameStats.screen = it }
    }

    val transition = updateTransition(stack.toList(), label = "stack")
    // 0 = tabs on screen, 1 = tabs slid fully off to the left under a pushed page.
    val covered by transition.animateFloat({ MindMotion.screen(0.001f) }, label = "covered") { if (it.isEmpty()) 0f else 1f }

    // Live blur pauses while a page slides in or out, anything scrolls or is dragged, or the
    // mascot moves: those frames are pure
    // GPU translation. The gate is read in the draw phase, so pausing never recomposes anything.
    val motion = remember { MotionTracker() }
    val blurGate = rememberBlurGate { transition.isRunning || motion.moving }
    CompositionLocalProvider(LocalBlurGate provides blurGate, LocalMotionTracker provides motion) {
    Box(Modifier.fillMaxSize()) {
        if (tabsReady) {
            MainTabs(
                pager = pager,
                visible = stack.isEmpty(),
                onSettings = { push(Screen.SETTINGS) },
                onSetup = { push(Screen.ONBOARDING) },
                onOpenCalm = { scope.launch { pager.glideTo(Tab.CALM.ordinal) } },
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
                        // Before the tabs exist this is the very first launch: the wizard then
                        // opens with the optional Google sign-in (re-runs from Settings skip it).
                        firstRun = !tabsReady,
                        onBack = pop,
                        onRunWizard = { push(Screen.ONBOARDING) },
                        onAccount = { push(Screen.ACCOUNT) },
                        onAlarmSettings = { push(Screen.ALARM_SETTINGS) },
                        onOnboardingDone = {
                            tabsReady = true
                            stack.clear()
                            scope.launch { pager.scrollToPage(Tab.TODAY.ordinal) }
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
    firstRun: Boolean,
    onBack: () -> Unit,
    onRunWizard: () -> Unit,
    onAlarmSettings: () -> Unit,
    onOnboardingDone: () -> Unit,
    onAccount: () -> Unit,
) {
    when (screen) {
        Screen.SETTINGS -> SettingsScreen(onBack = onBack, onRunWizard = onRunWizard, onAccount = onAccount)
        Screen.ACCOUNT -> LoginScreen(onBack = onBack)
        Screen.ALARM_SETTINGS -> AlarmSettingsScreen(onBack = onBack)
        Screen.ONBOARDING -> OnboardingScreen(onDone = onOnboardingDone, offerSignIn = firstRun)
    }
}

/**
 * The tabs as one swipeable pager: swipe the content, tap a tab, or drag along the tab bar.
 * All tabs stay composed, so switching (swipe, tap or scrub) never builds a screen mid-gesture;
 * only the visible one runs its idle animations.
 * Live blur pauses while the pager moves, so a swipe is pure GPU translation.
 */
@Composable
private fun MainTabs(
    pager: PagerState,
    visible: Boolean,
    onSettings: () -> Unit,
    onSetup: () -> Unit,
    onOpenCalm: () -> Unit,
    onAlarmSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val select: (Int) -> Unit = { index -> scope.launch { pager.glideTo(index) } }
    // One small blur state per tab: a tab's list feeds only its own top bar and the tab bar.
    val tabHaze = remember { Tab.entries.associateWith { HazeState() } }
    // Paused while the pager is dragged or settling (read in the draw phase: no recomposition).
    val pagerGate = rememberBlurGate { pager.isScrollInProgress }
    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalBottomChrome provides NavBarSpace,
            LocalBlurGate provides pagerGate,
        ) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                // Every tab stays composed (7 tabs: the visible one + 6). Measured on a Realme P1 at
                // 60 Hz, building a tab on the first frame of a swipe or a tab-bar jump made 3-4
                // frames miss their deadline on every change; pre-built, any switch only moves
                // pixels. Hidden tabs' idle loops stop (LocalPageVisible) and they draw nothing.
                beyondViewportPageCount = Tab.entries.size - 1,
                key = { Tab.entries[it].name },
            ) { page ->
                val tab = Tab.entries[page]
                // Derived per page: only the page that becomes (or stops being) the settled one
                // recomposes, not every page on every settle.
                val settledHere by remember(page) { derivedStateOf { pager.settledPage == page } }
                CompositionLocalProvider(
                    LocalPageVisible provides (visible && settledHere),
                    LocalScreenHaze provides tabHaze.getValue(tab),
                ) {
                    when (tab) {
                        Tab.TODAY -> TodayScreen(onSettings = onSettings, onSetup = onSetup, onOpenCalm = onOpenCalm)
                        Tab.STUDY -> StudyModeScreen(onSettings = onSettings)
                        Tab.BLOCK -> BlocksScreen(onSettings = onSettings, onOpenStudy = { select(Tab.STUDY.ordinal) })
                        Tab.CLOCK -> ClockScreen(onSettings = onSettings, onAlarmSettings = onAlarmSettings)
                        Tab.CALM -> CalmScreen(onSettings = onSettings)
                        Tab.BATTLE -> BattleScreen(onSettings = onSettings)
                        Tab.PROGRESS -> ProgressScreen(onSettings = onSettings)
                    }
                }
            }
            TabBar(pager, tabHaze, select, Modifier.align(Alignment.BottomCenter))
        }
    }
    // Back from another tab returns to Today first (only while no page covers the tabs).
    // Derived: MainTabs (and the pager in it) no longer recomposes on every page change mid-swipe.
    val awayFromToday by remember { derivedStateOf { pager.currentPage != Tab.TODAY.ordinal } }
    BackHandler(enabled = visible && awayFromToday) { select(Tab.TODAY.ordinal) }
}

/**
 * The tab bar blurs the page under it. Reading the current page here (not in [MainTabs]) keeps
 * the mid-swipe page change from recomposing the pager and every page with it.
 */
@Composable
private fun TabBar(pager: PagerState, tabHaze: Map<Tab, HazeState>, select: (Int) -> Unit, modifier: Modifier) {
    val haze by remember(tabHaze) { derivedStateOf { tabHaze.getValue(Tab.entries[pager.currentPage]) } }
    CompositionLocalProvider(LocalScreenHaze provides haze) {
        BottomNavBar(Tab.items, pager, select, modifier)
    }
}

/** Bar height plus its margins: the space each page keeps clear at the bottom of its list. */
private val NavBarSpace = BottomNavBarHeight + 8.dp + 8.dp
