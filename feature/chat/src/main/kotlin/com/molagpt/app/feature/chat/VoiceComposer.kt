package com.molagpt.app.feature.chat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.molagpt.app.core.model.VoiceRoute
import com.molagpt.app.core.network.VOICE_OFFICIAL_PRIVACY
import com.molagpt.app.core.network.VoiceLinks
import com.molagpt.app.core.network.voiceAllowanceText
import com.molagpt.app.core.network.voiceErrorText
import com.molagpt.app.core.render.MolaMotion
import com.molagpt.app.core.render.ToolChip
import com.molagpt.app.core.render.molaGlass
import kotlin.math.max

internal enum class VoiceSource { FIELD, MIC, BAR }

private enum class VoiceHaptic { START, CANCEL_ENTER, TICK, CONFIRM }

private fun View.voiceHaptic(cue: VoiceHaptic) {
    val constant = when (cue) {
        VoiceHaptic.START -> HapticFeedbackConstants.LONG_PRESS
        VoiceHaptic.CANCEL_ENTER -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        VoiceHaptic.TICK -> when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 -> HapticFeedbackConstants.TEXT_HANDLE_MOVE
            else -> HapticFeedbackConstants.CLOCK_TICK
        }
        VoiceHaptic.CONFIRM -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.GESTURE_END
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
    }
    performHapticFeedback(constant)
}

/** [begin] 返回 null 表示这次按压没有开始录音；[grant] 是「授权」按钮的动作。 */
internal class VoiceStarter(
    val begin: (VoiceSource, Boolean) -> Recording?,
    val grant: () -> Unit,
)

@Composable
internal fun rememberVoiceStarter(
    voice: VoiceInputController,
    enabled: Boolean,
    empty: Boolean,
    appendEdit: (String) -> Unit,
): VoiceStarter {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val view = LocalView.current
    val permission = Manifest.permission.RECORD_AUDIO
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            voice.clearNotice()
        } else {
            voice.voiceMode = true
            voice.notify(voiceErrorText("permission_denied"), permission = true)
        }
    }
    BackHandler(enabled = voice.voiceMode || voice.recording != null || voice.setupOpen) {
        when {
            voice.recording != null -> voice.cancel()
            voice.setupOpen -> voice.setupOpen = false
            else -> {
                voice.clearNotice()
                voice.voiceMode = false
            }
        }
    }
    return VoiceStarter(
        begin = begin@{ source, handsFree ->
            if (!enabled || voice.recording != null) return@begin null
            if (!voice.ready()) {
                // 未配置时长按输入框保留系统的粘贴菜单。
                if (source != VoiceSource.FIELD) voice.openSetup()
                return@begin null
            }
            if (ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) {
                request.launch(permission)
                return@begin null
            }
            focus.clearFocus()
            voice.start(handsFree, empty, appendEdit)?.also { view.voiceHaptic(VoiceHaptic.START) }
        },
        grant = {
            if (activity?.shouldShowRequestPermissionRationale(permission) == true) {
                request.launch(permission)
            } else {
                voice.clearNotice()
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)),
                )
            }
        },
    )
}

/** 输入框、按住说话条和麦克风在窗口中的位置，用来判断按压从哪里开始。 */
internal class VoiceRegions {
    var origin = Offset.Zero
    var field: Rect? = null
    var bar: Rect? = null
    var mic: Rect? = null
}

/**
 * 手势挂在整张输入卡片上：录音开始后输入框和底部按钮会换成录音界面，挂在它们自己身上的手势会随之中断。
 * 纵向位移用窗口坐标计算，收起键盘或转写换行不会被当成上滑。
 */
internal fun Modifier.voiceGestures(
    voice: VoiceInputController?,
    starter: VoiceStarter?,
    regions: VoiceRegions,
    fieldEmpty: Boolean,
): Modifier = if (voice == null || starter == null) this else composed {
    val begin by rememberUpdatedState(starter.begin)
    val empty by rememberUpdatedState(fieldEmpty)
    val view = LocalView.current
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    this.onGloballyPositioned { regions.origin = it.positionInWindow() }.pointerInput(voice) {
        val lift = 52.dp.toPx()
        val back = 38.dp.toPx()
        val margin = 10.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (voice.recording != null) return@awaitEachGesture
            val at = regions.origin + down.position
            // 键盘打开时长按会立即收起输入法；扣除输入法抬高量，避免浮层留在屏幕顶部。
            val imeLift = (imeInsets.getBottom(density) - navInsets.getBottom(density)).coerceAtLeast(0)
            val source = when {
                regions.mic?.contains(at) == true -> VoiceSource.MIC.takeIf { !voice.voiceMode }
                voice.voiceMode -> VoiceSource.BAR.takeIf {
                    regions.bar?.contains(at) == true && voice.notice?.permission != true
                }
                else -> VoiceSource.FIELD.takeIf { empty && regions.field?.contains(at) == true }
            } ?: return@awaitEachGesture
            if (source == VoiceSource.BAR) down.consume()
            val ended = withTimeoutOrNull(220L) {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val p = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                    if (p.isConsumed || event.changes.size != 1 ||
                        (p.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull true
                    if (!p.pressed) {
                        if (source == VoiceSource.BAR) {
                            p.consume()
                            begin(source, true)
                        }
                        return@withTimeoutOrNull true
                    }
                } while (true)
            }
            if (ended != null) return@awaitEachGesture
            val run = begin(source, false) ?: return@awaitEachGesture
            run.downWindowY = at.y + imeLift
            var released = false
            try {
                while (voice.recording === run) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val p = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (event.changes.size != 1 || p.isConsumed) break
                    p.consume()
                    if (!run.finishing && run.failure == null) {
                        val dy = at.y - (regions.origin.y + p.position.y)
                        val dx = p.position.x - size.width / 2f
                        // 回滑和跨中线时留出缓冲，避免边界附近反复切换。
                        val threshold = if (run.zone == run.defaultZone) lift else back
                        val zone = when {
                            dy <= threshold -> run.defaultZone
                            !run.target.plain -> VoiceZone.CANCEL
                            run.zone == VoiceZone.CANCEL && dx <= margin -> VoiceZone.CANCEL
                            run.zone == VoiceZone.EDIT && dx >= -margin -> VoiceZone.EDIT
                            dx < 0 -> VoiceZone.CANCEL
                            else -> VoiceZone.EDIT
                        }
                        if (run.zone != zone) {
                            run.zone = zone
                            view.voiceHaptic(if (zone == VoiceZone.CANCEL) VoiceHaptic.CANCEL_ENTER else VoiceHaptic.TICK)
                        }
                    }
                    if (!p.pressed) {
                        released = true
                        if (!run.finishing && run.failure == null && run.zone != VoiceZone.CANCEL) {
                            view.voiceHaptic(VoiceHaptic.CONFIRM)
                        }
                        voice.finish(run)
                        break
                    }
                }
            } finally {
                if (!released && voice.recording === run && run.failure == null && !run.finishing) voice.cancel()
            }
        }
    }
}

/** 语音模式下替换输入框的按住说话条；有提示时显示在条内。 */
@Composable
internal fun VoiceBar(
    voice: VoiceInputController,
    enabled: Boolean,
    starter: VoiceStarter,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val notice = voice.notice
    Row(
        modifier
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(if (notice != null) colors.surfaceVariant.copy(alpha = 0.72f) else colors.primary.copy(alpha = 0.10f))
            .semantics {
                role = Role.Button
                if (!enabled) disabled()
                else if (notice?.permission != true) onClick("免按住录音") { starter.begin(VoiceSource.BAR, true); true }
            }
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (notice == null) {
            Text(
                "按住说话",
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.5f),
            )
        } else {
            Text(
                notice.text,
                Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = if (notice.error) colors.error else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (notice.permission) {
                Spacer(Modifier.width(10.dp))
                Text(
                    "授权",
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(colors.primary.copy(alpha = 0.14f))
                        .clickable(role = Role.Button, onClick = starter.grant)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                )
            }
        }
    }
}

/** 输入卡片内的免按住操作、识别进度与失败处理。 */
@Composable
internal fun VoiceTopRow(voice: VoiceInputController, run: Recording, appendEdit: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val failure = run.failure
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            failure != null -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(16.dp), tint = colors.error)
                Spacer(Modifier.width(6.dp))
                Text(
                    voiceErrorText(failure),
                    live.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ToolChip("舍弃", checked = false, enabled = true, onClick = voice::cancel, role = Role.Button)
                Spacer(Modifier.width(8.dp))
                ToolChip("保留文字", checked = true, enabled = true, onClick = { voice.keep(run, appendEdit) }, role = Role.Button)
            }
            run.finishing -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text("正在识别", live, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            run.handsFree -> {
                ToolChip(
                    "取消", checked = false, enabled = true, onClick = voice::cancel,
                    modifier = Modifier.align(Alignment.CenterStart), leadingIcon = Icons.Filled.Close, role = Role.Button,
                )
                ToolChip(
                    "完成", checked = true, enabled = true,
                    onClick = {
                        view.voiceHaptic(VoiceHaptic.CONFIRM)
                        voice.finish(run)
                    },
                    modifier = Modifier.align(Alignment.CenterEnd), leadingIcon = Icons.Filled.Check, role = Role.Button,
                )
            }
        }
    }
}

class VoiceHold internal constructor(
    val active: Boolean,
    val fade: State<Float>,
    private val motion: State<Float>,
    private val run: Recording?,
) {
    @Composable
    fun Overlay() {
        val current = run ?: return
        var top by remember { mutableFloatStateOf(0f) }
        Box(Modifier.fillMaxSize().onGloballyPositioned { top = it.positionInWindow().y }) {
            VoiceHoldOverlay(current, current.downWindowY - top, { fade.value }, { motion.value })
        }
    }
}

@Composable
fun rememberVoiceHold(voice: VoiceInputController): VoiceHold {
    val hold = voice.recording?.takeIf { it.holding }
    val transition = updateTransition(hold, label = "voiceHold")
    val fade = transition.animateFloat({ MolaMotion.effects() }, label = "voiceHoldFade") { if (it == null) 0f else 1f }
    val motion = transition.animateFloat({ MolaMotion.spatialSettle() }, label = "voiceHoldMotion") { if (it == null) 0f else 1f }
    // 松手立即处理录音，退场期间仅保留上一轮的画面。
    return VoiceHold(hold != null, fade, motion, hold ?: transition.currentState)
}

@Composable
private fun VoiceHoldOverlay(
    run: Recording,
    downY: Float,
    fade: () -> Float,
    motion: () -> Float,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val zone = run.zone
    val cancel = zone == VoiceZone.CANCEL
    val edit = zone == VoiceZone.EDIT
    val away = cancel || edit
    val accent by animateColorAsState(
        if (cancel) colors.error else colors.primary, MolaMotion.effects(), label = "holdAccent",
    )
    val neutral = animateFloatAsState(if (away) 0f else 1f, MolaMotion.effects(), label = "holdMic")
    val micTint by animateColorAsState(
        if (away) colors.onSurfaceVariant.copy(alpha = 0.55f) else colors.primary,
        MolaMotion.effects(), label = "holdMicTint",
    )
    val outline = colors.outline.copy(alpha = if (dark) 0.9f else 0.42f)
    val cardBorder = animateColorAsState(
        when {
            cancel -> colors.error.copy(alpha = 0.42f)
            edit -> colors.primary.copy(alpha = 0.48f)
            else -> outline
        },
        MolaMotion.effects(), label = "holdBorder",
    )
    val cardBg = colors.surface
    val cardShape = RoundedCornerShape(22.dp)
    val anchorActiveBg = lerp(colors.surface, colors.primary, if (dark) 0.16f else 0.10f)
    val anchorAwayBg = colors.surfaceContainerLow
    val anchorActiveBorder = colors.primary.copy(alpha = 0.30f)
    val anchorAwayBorder = colors.outline.copy(alpha = if (dark) 0.72f else 0.34f)
    val bg = colors.background
    val shade = Brush.verticalGradient(
        0f to bg.copy(alpha = if (dark) 0.56f else 0.52f),
        0.42f to bg.copy(alpha = if (dark) 0.88f else 0.86f),
        1f to bg.copy(alpha = if (dark) 0.94f else 0.92f),
    )
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = fade().coerceIn(0f, 1f) }
            .background(shade)
            .then(if (run.holding) Modifier.pointerInput(Unit) { } else Modifier.clearAndSetSemantics { })
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 12.dp),
    ) {
        val density = LocalDensity.current
        val short = maxHeight <= 620.dp
        val navBottom = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
        val fromBottom = (maxHeight - with(density) { downY.toDp() }).coerceAtLeast(0.dp)
        val reserve = if (short) 296.dp else 340.dp
        val pad = (fromBottom + 129.dp)
            .coerceAtLeast(navBottom + 168.dp)
            .coerceAtMost(navBottom + 220.dp)
            .coerceAtMost((maxHeight - reserve).coerceAtLeast(120.dp))
        val anchor = navBottom + 8.dp
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = pad)
                .graphicsLayer {
                    val m = motion()
                    translationY = (1f - m) * 18.dp.toPx()
                    val s = 0.97f + 0.03f * m
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(0.5f, 1f)
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .clip(cardShape)
                    .drawBehind {
                        val r = 22.dp.toPx()
                        val strokePx = 1.dp.toPx()
                        val inset = strokePx / 2f
                        drawRoundRect(color = cardBg, cornerRadius = CornerRadius(r, r))
                        drawRoundRect(
                            color = cardBorder.value,
                            topLeft = Offset(inset, inset),
                            size = Size(size.width - strokePx, size.height - strokePx),
                            cornerRadius = CornerRadius(r - inset, r - inset),
                            style = Stroke(strokePx),
                        )
                    }
                    .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp),
            ) {
                Box(Modifier.weight(1f, fill = false)) {
                    VoiceTranscript(run, if (short) 92.dp else 120.dp, compact = true)
                }
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = colors.outline.copy(alpha = 0.12f))
                Spacer(Modifier.height(6.dp))
                VoiceListenArea(run, compact = true)
            }
            Spacer(Modifier.height(if (short) 10.dp else 14.dp))
            AnimatedContent(
                targetState = zone,
                transitionSpec = {
                    (fadeIn(MolaMotion.effects()) togetherWith fadeOut(MolaMotion.effects()))
                        .using(SizeTransform(clip = false))
                },
                label = "holdStatus",
            ) { current ->
                Text(
                    when (current) {
                        VoiceZone.SEND -> "松手发送"
                        VoiceZone.FILL -> "松手填入"
                        VoiceZone.CANCEL -> "松手取消"
                        VoiceZone.EDIT -> "松手编辑"
                    },
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleSmall,
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(if (short) 8.dp else 10.dp))
            Row(Modifier.fillMaxWidth().height(if (short) 48.dp else 54.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HoldTarget("取消", Icons.Filled.Close, cancel, edit, colors.error, Modifier.weight(1f))
                if (run.target.plain) HoldTarget("编辑", Icons.Outlined.Edit, edit, cancel, colors.primary, Modifier.weight(1f))
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = anchor)
                .fillMaxWidth()
                .height(56.dp)
                .graphicsLayer { alpha = 0.62f + 0.38f * neutral.value }
                .clip(cardShape)
                .drawBehind {
                    val n = neutral.value
                    val r = 22.dp.toPx()
                    val strokePx = 1.dp.toPx()
                    val inset = strokePx / 2f
                    drawRoundRect(
                        color = lerp(anchorAwayBg, anchorActiveBg, n),
                        cornerRadius = CornerRadius(r, r),
                    )
                    drawRoundRect(
                        color = lerp(anchorAwayBorder, anchorActiveBorder, n),
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = CornerRadius(r - inset, r - inset),
                        style = Stroke(strokePx),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Mic, null, Modifier.size(18.dp), tint = micTint)
        }
    }
}

@Composable
private fun HoldTarget(
    label: String, icon: ImageVector, selected: Boolean, dim: Boolean, accent: Color, modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val highlight = animateFloatAsState(if (selected) 1f else 0f, MolaMotion.effects(), label = "holdTarget")
    val opacity = animateFloatAsState(if (dim) 0.40f else 1f, MolaMotion.effects(), label = "holdDim")
    val scale = animateFloatAsState(
        when {
            selected -> 1.015f
            dim -> 0.985f
            else -> 1f
        },
        MolaMotion.spatialSettle(),
        label = "holdScale",
    )
    val tint by animateColorAsState(
        if (selected) accent else colors.onSurfaceVariant,
        MolaMotion.effects(),
        label = "holdTargetTint",
    )
    val idleBg = lerp(colors.surface, colors.surfaceVariant, if (dark) 0.55f else 0.45f)
    val activeBg = lerp(colors.surface, accent, if (dark) 0.22f else 0.14f)
    val idleBorder = colors.outline.copy(alpha = if (dark) 0.85f else 0.48f)
    Row(
        modifier = modifier
            .fillMaxHeight()
            .graphicsLayer {
                alpha = opacity.value
                val s = scale.value
                scaleX = s
                scaleY = s
            }
            .drawBehind {
                val h = highlight.value
                val r = size.height / 2f
                val strokePx = (1.dp + 0.5.dp * h).toPx()
                val inset = strokePx / 2f
                drawRoundRect(
                    color = lerp(idleBg, activeBg, h),
                    cornerRadius = CornerRadius(r, r),
                )
                drawRoundRect(
                    color = lerp(idleBorder, accent, h),
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - strokePx, size.height - strokePx),
                    cornerRadius = CornerRadius(r - inset, r - inset),
                    style = Stroke(strokePx),
                )
            },
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = tint)
        Text(label, color = tint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 录音时替换输入框，显示实时转写。 */
@Composable
internal fun VoiceTranscript(run: Recording, maxHeight: Dp = 96.dp, compact: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val text by run.transcript.collectAsState()
    val listening = compact || (!run.finishing && run.failure == null)
    val opacity = animateFloatAsState(
        if (listening && run.zone == VoiceZone.CANCEL) 0.38f else 1f, MolaMotion.effects(), label = "transcriptAlpha",
    )
    val scroll = rememberScrollState()
    LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Text(
        text.ifBlank { if (listening) "正在聆听…" else "" },
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .animateContentSize(MolaMotion.spatialSettle(), alignment = Alignment.BottomStart)
            .heightIn(min = if (compact) 36.dp else 0.dp, max = maxHeight)
            .verticalScroll(scroll)
            .graphicsLayer { alpha = opacity.value },
        style = MaterialTheme.typography.bodyLarge,
        color = if (text.isBlank()) colors.onSurfaceVariant.copy(alpha = 0.68f) else colors.onSurface,
    )
}

/** 录音时替换底部按钮行：计时、波形和接近上限时的剩余秒数。 */
@Composable
internal fun VoiceListenArea(run: Recording, compact: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val seconds by run.elapsedSeconds.collectAsState()
    val away = run.zone == VoiceZone.CANCEL
    val busy = !compact && run.finishing
    val waveActive = !run.finishing && run.failure == null
    val accent = animateColorAsState(if (away) colors.onSurfaceVariant else colors.primary, MolaMotion.effects(), label = "listenAccent")
    val area = if (compact) {
        Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 2.dp)
    } else {
        var grown by remember { mutableStateOf(run.finishing) }
        LaunchedEffect(Unit) { grown = true }
        val height by animateDpAsState(if (grown) 64.dp else 40.dp, MolaMotion.spatialSettle(), label = "listenHeight")
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(20.dp))
            .background(colors.primary.copy(alpha = 0.10f)).padding(horizontal = 16.dp)
    }
    val pulse = rememberInfiniteTransition(label = "listenDot").animateFloat(
        1f, if (compact) 0.4f else 0.6f,
        infiniteRepeatable(tween(if (compact) 900 else 600, easing = MolaMotion.Standard), RepeatMode.Reverse),
        label = "listenDotPulse",
    )
    Row(
        area,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(if (compact) 7.dp else 8.dp)
                .graphicsLayer {
                    val p = pulse.value
                    if (compact) {
                        alpha = if (away) 0.45f else p
                    } else {
                        val s = if (busy) 1f else p
                        scaleX = s
                        scaleY = s
                        alpha = if (busy) 0.4f else 1f
                    }
                }
                .drawBehind { drawCircle(accent.value) },
        )
        Text(
            "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}",
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = if (compact) colors.onSurfaceVariant else accent.value,
        )
        VoiceWaveform(
            run = run,
            accent = { accent.value },
            active = waveActive,
            compact = compact,
            modifier = Modifier
                .weight(1f)
                .height(if (compact) 28.dp else 36.dp)
                .alpha(if (busy) 0.4f else 1f),
        )
        val maxSeconds = (run.capture.maxMs + 999) / 1000
        val left = (maxSeconds - seconds).coerceAtLeast(0)
        if (!busy && left <= 10) {
            Text("剩余 $left 秒", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = accent.value)
        }
    }
}

private const val WAVEFORM_SAMPLE_SEC = 0.05f

/** 绘制阶段单调平滑横移波形，避免高频音量更新触发外层重组。 */
@Composable
private fun VoiceWaveform(
    run: Recording,
    accent: () -> Color,
    active: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val samples = remember(run) { FloatArray(96) }
    val frameTick = remember(run) { mutableLongStateOf(0L) }
    val scroll = remember(run) {
        object {
            var initialized = false
            var renderedSeq = 0L
            var phase = 0f
            var lastNanos = 0L
            var latestSeq = 0L
        }
    }
    LaunchedEffect(run, active) {
        if (!active) return@LaunchedEffect
        scroll.lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                val latest = run.waveform.snapshot(samples)
                scroll.latestSeq = latest
                if (!scroll.initialized) {
                    scroll.initialized = true
                    scroll.renderedSeq = latest
                    scroll.phase = 0f
                } else if (scroll.lastNanos != 0L) {
                    val dt = ((now - scroll.lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val backlog = (latest - scroll.renderedSeq).toInt().coerceAtLeast(0)
                    if (backlog > 0) {
                        val speed = 1f + 0.35f * (backlog - 1).coerceAtMost(3)
                        scroll.phase += (dt / WAVEFORM_SAMPLE_SEC) * speed
                        while (scroll.phase >= 1f && scroll.renderedSeq < latest) {
                            scroll.phase -= 1f
                            scroll.renderedSeq++
                        }
                        if (scroll.renderedSeq == latest) {
                            scroll.phase = 0f
                        }
                    }
                }
                scroll.lastNanos = now
                frameTick.longValue = now
            }
        }
    }
    Canvas(modifier) {
        frameTick.longValue
        val color = accent()
        val step = 6.dp.toPx()
        val stroke = 3.dp.toPx()
        val minHalf = 1.5.dp.toPx()
        val verticalInset = if (compact) 1.5.dp.toPx() else 2.dp.toPx()
        val maxHalf = max(minHalf, size.height / 2f - verticalInset - stroke / 2f)
        val visible = (size.width / step).toInt() + 2
        val latest = if (scroll.initialized) scroll.latestSeq else run.waveform.snapshot(samples)
        val anchor = if (scroll.initialized) scroll.renderedSeq else latest
        val phase = if (scroll.initialized) scroll.phase else 0f
        val leftFadeWidth = step * 2.5f
        clipRect {
            for (slot in -1 until visible) {
                val sampleSeq = anchor - slot
                val offsetFromLatest = (latest - sampleSeq).toInt()
                val idx = samples.size - 1 - offsetFromLatest
                val level = if (idx in samples.indices) samples[idx] else 0f
                val x = size.width - (slot + phase + 0.5f) * step
                if (x < -stroke || x > size.width + stroke) continue
                val enter = if (slot < 0) phase.coerceIn(0f, 1f) else 1f
                val leftFade = (x / leftFadeWidth).coerceIn(0f, 1f)
                val half = minHalf + (maxHalf - minHalf) * level * enter
                val alpha = (0.42f + 0.58f * level) * enter * leftFade
                drawLine(
                    color = color.copy(alpha = alpha),
                    start = Offset(x, center.y - half),
                    end = Offset(x, center.y + half),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** 未配置时点麦克风弹出：选择识别服务并确认数据去向。 */
@Composable
internal fun VoiceSetupCard(voice: VoiceInputController) {
    val colors = MaterialTheme.colorScheme
    val prefs by voice.settings.collectAsState()
    val status by voice.account.status.collectAsState()
    val allowance = status?.voice
    val loggedIn = voice.isLoggedIn
    val officialOk = loggedIn && allowance?.available == true
    val hasKey = remember { voice.hasKey() }
    var choice by remember(officialOk) {
        mutableStateOf(if (prefs?.voiceRoute == VoiceRoute.CUSTOM || !officialOk) VoiceRoute.CUSTOM else VoiceRoute.OFFICIAL)
    }
    val link = TextLinkStyles(SpanStyle(color = colors.primary))
    val shape = RoundedCornerShape(22.dp)
    Surface(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp)
            .molaGlass(shape)
            .semantics { paneTitle = "选择识别服务" },
        shape = shape,
        color = Color.Transparent,
    ) {
        Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 10.dp)) {
            Text("选择识别服务", Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium)
            SetupOption(
                selected = choice == VoiceRoute.OFFICIAL,
                enabled = officialOk,
                title = "MolaGPT 语音识别",
                subtitle = voiceAllowanceText(loggedIn, allowance),
                onClick = { choice = VoiceRoute.OFFICIAL },
            ) {
                if (!loggedIn) {
                    TextButton(onClick = { voice.setupOpen = false; voice.openLogin() }) { Text("登录") }
                } else if (allowance?.reason == "not_eligible") {
                    TextButton(onClick = { voice.setupOpen = false; voice.openSupport() }) { Text("成为支持者") }
                }
            }
            SetupOption(
                selected = choice == VoiceRoute.CUSTOM,
                enabled = true,
                title = "自备 API Key",
                subtitle = if (hasKey) "豆包语音 · 已验证" else "豆包语音 · 需在设置中配置",
                onClick = { choice = VoiceRoute.CUSTOM },
            )
            Text(
                if (choice == VoiceRoute.OFFICIAL) buildAnnotatedString {
                    append(VOICE_OFFICIAL_PRIVACY)
                    append("详见")
                    withLink(LinkAnnotation.Url(VoiceLinks.VOLC_PRIVACY, link)) { append("《火山引擎隐私政策》") }
                    append("。")
                } else buildAnnotatedString {
                    append("录音将直接发送至火山引擎，不经过 MolaGPT 服务器，费用由你的火山引擎账号结算。")
                },
                Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            ) {
                TextButton(onClick = { voice.setupOpen = false }) { Text("取消") }
                when {
                    choice == VoiceRoute.OFFICIAL -> Button(onClick = voice::acceptOfficial) {
                        Text(if (prefs?.voiceOfficialConsent == true) "开启" else "同意并开启")
                    }
                    hasKey -> Button(onClick = { voice.useCustom(configure = false) }) { Text("使用自备 API Key") }
                    else -> Button(onClick = { voice.useCustom(configure = true) }) { Text("前往设置") }
                }
            }
        }
    }
}

@Composable
private fun SetupOption(
    selected: Boolean,
    enabled: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.primary.copy(alpha = 0.10f) else Color.Transparent)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
            )
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        trailing()
    }
}
