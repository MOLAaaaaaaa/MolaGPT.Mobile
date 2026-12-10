package com.molagpt.app.nav

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavOptions
import androidx.navigation.Navigator
import androidx.navigation.compose.LocalOwnersProvider
import androidx.navigation.createGraph
import com.molagpt.app.core.render.PageTransitions
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

// 沿用 Compose 目的地的名字，保留已有的导航栈恢复格式。
@Navigator.Name("composable")
internal class PageNavigator : Navigator<PageNavigator.Destination>() {
    val backStack get() = state.backStack
    var isPop = false
        private set

    override fun createDestination() = Destination(this) {}

    override fun navigate(entries: List<NavBackStackEntry>, navOptions: NavOptions?, navigatorExtras: Extras?) {
        isPop = false
        entries.forEach(state::pushWithTransition)
    }

    override fun popBackStack(popUpTo: NavBackStackEntry, savedState: Boolean) {
        isPop = true
        state.popWithTransition(popUpTo, savedState)
    }

    fun prepare(entry: NavBackStackEntry) = state.prepareForTransition(entry)

    fun completeTransitions() {
        state.transitionsInProgress.value.forEach(state::markTransitionComplete)
    }

    class Destination(navigator: PageNavigator, val content: @Composable (NavBackStackEntry) -> Unit) :
        NavDestination(navigator)
}

internal fun NavGraphBuilder.page(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) {
    val navigator = provider.getNavigator<PageNavigator>("composable")
    addDestination(PageNavigator.Destination(navigator, content).apply {
        this.route = route
        arguments.forEach { addArgument(it.name, it.argument) }
    })
}

@Composable
internal fun PageNavHost(
    navController: NavHostController,
    navigator: PageNavigator,
    startDestination: String,
    pageTransitions: PageTransitions,
    modifier: Modifier = Modifier,
    builder: NavGraphBuilder.() -> Unit,
) {
    val storeOwner = checkNotNull(LocalViewModelStoreOwner.current)
    val lifecycleOwner = LocalLifecycleOwner.current
    navController.setViewModelStore(storeOwner.viewModelStore)
    navController.graph = remember(navController, startDestination, builder) {
        navController.createGraph(startDestination, builder = builder)
    }
    DisposableEffect(navController, lifecycleOwner) {
        navController.setLifecycleOwner(lifecycleOwner)
        onDispose { navigator.completeTransitions() }
    }

    val stack by navigator.backStack.collectAsState()
    val current = stack.lastOrNull() ?: return
    val visibleEntries by navController.visibleEntries.collectAsState()
    val savedStates = rememberSaveableStateHolder()
    val transitionState = remember { SeekableTransitionState(current) }
    val transition = rememberTransition(transitionState, label = "page")
    val scope = rememberCoroutineScope()
    var backMotion by remember { mutableStateOf<PageBackMotion?>(null) }
    var settling by remember { mutableStateOf<Job?>(null) }

    // 页面内容可以在 AnimatedContent 和下方的保留位之间搬动，搬动不会重新组合。
    val pages = remember { mutableMapOf<String, @Composable () -> Unit>() }
    fun pageContent(entry: NavBackStackEntry) = pages.getOrPut(entry.id) {
        movableContentOf {
            val destination = entry.destination as PageNavigator.Destination
            entry.LocalOwnersProvider(savedStates) { destination.content(entry) }
        }
    }
    LaunchedEffect(stack, visibleEntries) {
        val alive = (stack + visibleEntries).mapTo(HashSet()) { it.id }
        pages.keys.retainAll(alive)
    }

    fun settleBack(motion: PageBackMotion, commit: Boolean) {
        settling = scope.launch {
            motion.finish(commit)
            if (backMotion !== motion || navigator.backStack.value.lastOrNull() != motion.closing) return@launch

            // 退场页已经透明，入场页已经归位，可以结束预览并切换栈顶。
            transitionState.snapTo(if (commit) motion.entering else motion.closing)
            if (backMotion !== motion || navigator.backStack.value.lastOrNull() != motion.closing) return@launch

            if (commit) navController.popBackStack()
            navigator.completeTransitions()
            backMotion = null
        }
    }

    PredictiveBackHandler(enabled = stack.size > 1) { events ->
        settling?.join()
        val entries = navigator.backStack.value
        val entering = entries.getOrNull(entries.lastIndex - 1)
        if (entering == null) {
            // 上一次返回收尾时又发起的手势：栈里已无可返回的页面，但事件流必须收完。
            events.collect {}
            return@PredictiveBackHandler
        }
        val closing = entries.last()
        var motion: PageBackMotion? = null
        try {
            events.collect { event ->
                if (event.swipeEdge == BackEventCompat.EDGE_NONE || navigator.backStack.value.lastOrNull() != closing) {
                    return@collect
                }
                val active = motion ?: PageBackMotion(closing, entering, event).also {
                    if (transitionState.currentState != closing || transitionState.targetState != closing) {
                        transitionState.snapTo(closing)
                    }
                    navigator.prepare(closing)
                    navigator.prepare(entering)
                    // 上一页已经在下方保留位里组合好，设置 backMotion 后直接显示，转场本身停在当前页。
                    motion = it
                    backMotion = it
                }
                active.update(event)
            }
        } catch (e: CancellationException) {
            motion?.let { settleBack(it, commit = false) }
            throw e
        }
        if (navigator.backStack.value.lastOrNull() == closing) {
            val active = motion
            if (active == null) navController.popBackStack() else settleBack(active, commit = true)
        }
    }

    LaunchedEffect(current, backMotion) {
        val motion = backMotion
        if (motion != null) {
            if (current == motion.closing) return@LaunchedEffect
            settling?.cancel()
            backMotion = null
            return@LaunchedEffect
        }
        transitionState.animateTo(current)
        if (navigator.backStack.value.lastOrNull() == current && backMotion == null) {
            navigator.completeTransitions()
        }
    }

    val zIndices = remember { mutableMapOf<String, Float>() }
    LaunchedEffect(transition.currentState, transition.targetState) {
        if (transition.currentState == transition.targetState) {
            zIndices.keys.retainAll(setOf(transition.currentState.id))
        }
    }
    Box(modifier) {
        // 栈顶下面那一页保持组合、不放置，返回手势开始时直接显示，不用当场组合整页。
        // 只在转场静止时保留：这时 AnimatedContent 只组合当前页，同一页不会同时出现在两处，
        // 两边在同一帧里交接，内容整体搬动。
        val below = remember(transition.currentState) {
            stack.getOrNull(stack.indexOf(transition.currentState) - 1)
        }
        if (transition.currentState == transition.targetState && below != null && below in stack) {
            val preview = backMotion?.takeIf { it.entering == below }
            KeptPage(visible = preview != null) {
                BackMotionPage(preview, isClosing = false) { pageContent(below)() }
            }
        }
        transition.AnimatedContent(
            modifier = Modifier.fillMaxSize(),
            contentKey = { it.id },
            transitionSpec = {
                val preview = backMotion
                val predictive = initialState == preview?.closing && targetState == preview.entering
                val initialZ = zIndices.getOrPut(initialState.id) { 0f }
                val isPop = predictive || navigator.isPop
                val targetZ = when {
                    targetState.id == initialState.id -> initialZ
                    isPop -> initialZ - 1f
                    else -> initialZ + 1f
                }
                zIndices[targetState.id] = targetZ
                val transform = when {
                    predictive || initialState !in visibleEntries -> EnterTransition.None togetherWith ExitTransition.None
                    isPop -> pageTransitions.closeEnter togetherWith pageTransitions.closeExit
                    else -> pageTransitions.openEnter togetherWith pageTransitions.openExit
                }
                transform.apply { targetContentZIndex = targetZ }
            },
        ) { entry ->
            val motion = backMotion
            val isClosing = entry == motion?.closing
            val isPreview = isClosing || entry == motion?.entering
            if (entry == current || entry in visibleEntries || isPreview) {
                BackMotionPage(motion.takeIf { isPreview }, isClosing) { pageContent(entry)() }
            }
        }
    }
}

/** 组合并测量 [content]，只在 [visible] 时放置；不放置的内容不绘制，也不接收触摸。 */
@Composable
private fun KeptPage(visible: Boolean, content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        val fixed = Constraints.fixed(constraints.maxWidth, constraints.maxHeight)
        val placeables = measurables.map { it.measure(fixed) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (visible) placeables.forEach { it.place(0, 0) }
        }
    }
}
