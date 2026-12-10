package com.molagpt.app.core.render

import android.os.Build
import android.view.RoundedCorner
import android.view.View
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 系统跨 Activity 返回动画（WMShell `DefaultCrossActivityBackAnimation`）的几何与时长。
 *
 * 拖动时：当前页缩到 0.9，从左边缘返回时贴向右侧（留 8dp），随手指上下浮动；上一页在左侧 96dp 处
 * 同步缩小，被一层黑色遮罩压暗。松手后 450ms 收尾：当前页回到原尺寸并右移 96dp，前 90ms 内淡出；
 * 上一页放大回满屏，遮罩线性褪去；两页同时按松手速度再缩一点后弹回。两页都按屏幕圆角裁切。
 */
object CrossActivityBack {
    const val MaxScale = 0.9f
    const val SettleMillis = 450
    /** 收尾里当前页淡出用的时长（系统写法是 `1 - 5t`）。 */
    const val ClosingFadeMillis = 90
    const val ScrimLight = 0.2f
    const val ScrimDark = 0.8f

    /** 页面画在屏幕上的位置：以左上角为原点缩放 [scale]，再平移到 ([left], [top])。 */
    class Frame(val left: Float, val top: Float, val scale: Float)

    class Metrics(density: Density) {
        val marginPx = with(density) { 8.dp.toPx() }
        val enteringOffsetPx = with(density) { 96.dp.toPx() }
    }

    /** [progress] 是已经过 [MolaMotion.BackGesture] 的进度；[dy] 是手指相对起点的纵向位移。 */
    fun closing(progress: Float, fromRightEdge: Boolean, dy: Float, width: Float, height: Float, m: Metrics): Frame {
        val scale = 1f - (1f - MaxScale) * progress
        val shiftX = if (fromRightEdge) 0f else (width - width * MaxScale) / 2f - m.marginPx
        return Frame(
            left = (width - width * scale) / 2f + shiftX * progress,
            top = (height - height * scale) / 2f + shiftY(scale, dy, height, m),
            scale = scale,
        )
    }

    fun entering(progress: Float, dy: Float, width: Float, height: Float, m: Metrics): Frame {
        val scale = 1f - (1f - MaxScale) * progress
        return Frame(
            left = -m.enteringOffsetPx + (width - width * scale) / 2f,
            top = (height - height * scale) / 2f + shiftY(scale, dy, height, m),
            scale = scale,
        )
    }

    /** 收尾：当前页从 [from] 回到原尺寸并右移 96dp。[t] 是线性时间进度。 */
    fun closingSettle(from: Frame, t: Float, m: Metrics): Frame =
        lerp(from, Frame(from.left + m.enteringOffsetPx, 0f, 1f), MolaMotion.FastOutExtraSlowIn.transform(t))

    /** 收尾：上一页从 [from] 放大回满屏。 */
    fun enteringSettle(from: Frame, t: Float): Frame =
        lerp(from, Frame(0f, 0f, 1f), MolaMotion.FastOutExtraSlowIn.transform(t))

    /** 以页面当前中心为轴再缩放 [factor]，用于松手甩动的回弹。 */
    fun scaleCentered(from: Frame, factor: Float, width: Float, height: Float) = Frame(
        left = from.left + width * from.scale * (1f - factor) / 2f,
        top = from.top + height * from.scale * (1f - factor) / 2f,
        scale = from.scale * factor,
    )

    fun scrim(dark: Boolean): Float = if (dark) ScrimDark else ScrimLight

    /** 纵向跟手：位移按半屏高度归一、减速插值，最多移到离屏幕边缘 8dp。 */
    private fun shiftY(scale: Float, dy: Float, height: Float, m: Metrics): Float {
        val half = height / 2f
        val ratio = min(half, abs(dy)) / half
        val eased = 1f - (1f - ratio) * (1f - ratio)
        val room = max(0f, (height - height * scale) / 2f - m.marginPx)
        return room * eased * (if (dy < 0f) -1f else 1f)
    }

    private fun lerp(a: Frame, b: Frame, f: Float) = Frame(
        left = a.left + (b.left - a.left) * f,
        top = a.top + (b.top - a.top) * f,
        scale = a.scale + (b.scale - a.scale) * f,
    )
}

/**
 * 把 [frame] 应用到图层；null 时复位。
 * 动画期间页面渲染到离屏层，之后每帧只改变换，不重画页面内容（系统动画移动的也是已经画好的窗口）。
 */
fun GraphicsLayerScope.applyBackFrame(frame: CrossActivityBack.Frame?, cornerRadiusPx: Float, alpha: Float = 1f) {
    if (frame == null) {
        compositingStrategy = CompositingStrategy.Auto
        scaleX = 1f
        scaleY = 1f
        translationX = 0f
        translationY = 0f
        this.alpha = 1f
        clip = false
        shape = RectangleShape
        return
    }
    compositingStrategy = CompositingStrategy.Offscreen
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = frame.scale
    scaleY = frame.scale
    translationX = frame.left
    translationY = frame.top
    this.alpha = alpha
    shape = RoundedCornerShape(cornerRadiusPx)
    clip = true
}

/** 屏幕圆角半径（px）；系统返回动画按它裁切窗口。 */
fun View.displayCornerRadius(): Float =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
    } else {
        0f
    }
