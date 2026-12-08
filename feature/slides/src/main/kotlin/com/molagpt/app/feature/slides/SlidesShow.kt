package com.molagpt.app.feature.slides

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * 放映：黑底全屏、隐藏系统栏；普通手机自动横屏，平板、折叠屏与分屏保持当前方向按比例显示。
 * 左右滑动或点按两侧翻页，返回键结束放映。
 */
@Composable
internal fun SlidesShow(model: SlidesEditorModel, start: Int, onExit: () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    val phone = activity != null && configuration.smallestScreenWidthDp < 600 &&
        !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity.isInMultiWindowMode)
    DisposableEffect(activity) {
        val act = activity ?: return@DisposableEffect onDispose {}
        val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
        val orientation = act.requestedOrientation
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        if (phone) act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            act.requestedOrientation = orientation
        }
    }
    BackHandler(onBack = onExit)

    val pages = model.pages
    val deck = model.deck
    val pager = rememberPagerState(initialPage = start.coerceIn(0, maxOf(0, pages.size - 1))) { pages.size }
    var chrome by remember { mutableStateOf(true) }
    LaunchedEffect(chrome, pager.currentPage) {
        if (chrome) {
            delay(2_500)
            chrome = false
        }
    }
    val density = LocalDensity.current
    val px = with(density) { min(CanvasView.MAX_RENDER, maxOf(configuration.screenWidthDp, configuration.screenHeightDp).dp.roundToPx()) }

    Box(
        Modifier
            .fillMaxSize()
            .zIndex(10f)
            .background(Color.Black)
            .pointerInput(pages.size) {
                detectTapGestures { offset ->
                    val target = if (offset.x < size.width / 3f) pager.currentPage - 1 else pager.currentPage + 1
                    if (target in 0 until pages.size) scope.launch { pager.animateScrollToPage(target) } else chrome = true
                }
            },
    ) {
        HorizontalPager(state = pager, beyondViewportPageCount = 1, modifier = Modifier.fillMaxSize()) { i ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val slide = pages.getOrNull(i) ?: return@Box
                val image = rememberSlideBitmap(model, deck, slide, px, model.doc.revision, thumbnail = false)
                if (image != null) Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }
        if (chrome) {
            Row(Modifier.fillMaxWidth().padding(8.dp).align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onExit) { Icon(Icons.Filled.Close, contentDescription = "结束放映", tint = Color.White) }
                Text("${pager.currentPage + 1} / ${pages.size}", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
