package com.molagpt.app.nav

import android.os.SystemClock
import androidx.activity.BackEventCompat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.navigation.NavBackStackEntry
import com.molagpt.app.core.render.CrossActivityBack
import com.molagpt.app.core.render.MolaMotion
import com.molagpt.app.core.render.applyBackFrame
import com.molagpt.app.core.render.displayCornerRadius
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

internal class PageBackMotion(
    val closing: NavBackStackEntry,
    val entering: NavBackStackEntry,
    firstEvent: BackEventCompat,
) {
    private val startY = firstEvent.touchY
    private val fromRight = firstEvent.swipeEdge == BackEventCompat.EDGE_RIGHT
    private var event by mutableStateOf(firstEvent)
    var committed by mutableStateOf(false)
        private set
    private val settle = Animatable(0f)
    // 松手时按手势速度让两页再缩一点后弹回（系统的 FLING_BOUNCE），手势的势头不会在松手瞬间断掉。
    private val fling = Animatable(1f)
    private val velocity = VelocityTracker1D(isDataDifferential = false)

    fun update(event: BackEventCompat) {
        this.event = event
        val time = if (event.frameTimeMillis > 0) event.frameTimeMillis else SystemClock.uptimeMillis()
        velocity.addDataPoint(time, MolaMotion.BackGesture.transform(event.progress))
    }

    suspend fun finish(commit: Boolean) {
        committed = commit
        if (!commit) {
            settle.animateTo(1f, tween(CancelMillis, easing = LinearEasing))
            return
        }
        coroutineScope {
            val bounce = launch { fling.animateTo(1f, FlingSpring, initialVelocity = -flingVelocity()) }
            settle.animateTo(1f, tween(CrossActivityBack.SettleMillis, easing = LinearEasing))
            bounce.cancel()
        }
    }

    /** 系统 `CrossActivityBackAnimation.onGestureCommitted` 的换算，单位换成缩放倍数每秒。 */
    private fun flingVelocity(): Float {
        val v = velocity.calculateVelocity() * (1f - CrossActivityBack.MaxScale) * 2f
        return (if (progress < 0.1f) max(v, 1.2f) else v).coerceIn(0f, 10f)
    }

    private val returnFraction: Float
        get() = 1f - MolaMotion.Standard.transform(settle.value)

    private val progress: Float
        get() = MolaMotion.BackGesture.transform(event.progress) * if (committed) 1f else returnFraction

    fun frame(isClosing: Boolean, width: Float, height: Float, metrics: CrossActivityBack.Metrics): CrossActivityBack.Frame {
        val dy = (event.touchY - startY) * if (committed) 1f else returnFraction
        val frame = if (isClosing) {
            CrossActivityBack.closing(progress, fromRight, dy, width, height, metrics)
        } else {
            CrossActivityBack.entering(progress, dy, width, height, metrics)
        }
        if (!committed) return frame
        val settled = if (isClosing) {
            CrossActivityBack.closingSettle(frame, settle.value, metrics)
        } else {
            CrossActivityBack.enteringSettle(frame, settle.value)
        }
        return CrossActivityBack.scaleCentered(settled, min(fling.value, 1f), width, height)
    }

    /** 收尾时退场页在前 90ms 内线性淡出（系统写法是 `1 - 5t`）。 */
    fun alpha(isClosing: Boolean): Float {
        if (!committed || !isClosing) return 1f
        return (1f - settle.value * CrossActivityBack.SettleMillis / CrossActivityBack.ClosingFadeMillis).coerceAtLeast(0f)
    }

    /** 拖动时遮罩保持满值，松手后随收尾线性褪去。 */
    fun scrim(dark: Boolean): Float =
        CrossActivityBack.scrim(dark) * if (committed) 1f - settle.value else 1f

    private companion object {
        const val CancelMillis = 170
        val FlingSpring = spring(Spring.DampingRatioLowBouncy, Spring.StiffnessLow, visibilityThreshold = 0.001f)
    }
}

@Composable
internal fun BackMotionPage(motion: PageBackMotion?, isClosing: Boolean, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val metrics = remember(density) { CrossActivityBack.Metrics(density) }
    val cornerRadius = LocalView.current.displayCornerRadius()
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val motionModifier = if (motion == null) Modifier else {
        val scrim = if (isClosing) Modifier else Modifier.drawWithContent {
            drawContent()
            val alpha = motion.scrim(dark)
            if (alpha > 0f) drawRect(Color.Black.copy(alpha = alpha))
        }
        // 收尾期间退场页已经看不见，触摸不能再落到它的按钮上。
        val block = if (isClosing && motion.committed) {
            Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        } else {
            Modifier
        }
        scrim.then(block).graphicsLayer {
            applyBackFrame(
                motion.frame(isClosing, size.width, size.height, metrics),
                cornerRadius,
                motion.alpha(isClosing),
            )
        }
    }
    Box(Modifier.fillMaxSize().then(motionModifier)) {
        content()
    }
}
