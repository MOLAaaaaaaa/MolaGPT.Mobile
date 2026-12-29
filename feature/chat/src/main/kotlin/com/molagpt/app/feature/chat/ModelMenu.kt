package com.molagpt.app.feature.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.ProviderModel
import com.molagpt.app.core.model.RemoteModelChoice
import com.molagpt.app.core.model.RemoteModelGroup
import com.molagpt.app.core.render.CreditSymbol
import com.molagpt.app.core.render.ImeDismissBackHandler
import com.molagpt.app.core.render.InlineBadge
import com.molagpt.app.core.render.MolaMotion
import com.molagpt.app.core.render.MolaSearchField
import com.molagpt.app.core.render.MolaTopBarHeight
import com.molagpt.app.core.render.SegmentedTabs
import com.molagpt.app.core.render.rememberPageTransitions
import com.molagpt.app.core.render.rememberSearchHighlighted
import kotlinx.coroutines.launch

/** 面板底色：与输入框、底部弹层统一使用 surface，靠细描边与柔和扩散阴影浮在页面上。 */
@Composable
@ReadOnlyComposable
private fun panelColor() = MaterialTheme.colorScheme.surface

private val PanelShape = RoundedCornerShape(22.dp)

/**
 * 模型选择面板：左锚定在顶栏模型入口下方的轻量弹出菜单，不加全屏灰遮罩，保留页面通透感。
 * 外壳圆角、细描边与柔影沿用 ComposerSurface / molaGlass 同一套材质；点面板外任何地方收起。
 * 高度固定（408dp，键盘弹出时让到键盘上方）：翻页、换标签、模型读到之前之后，面板都不伸缩。
 */
@Composable
fun ModelPickerPanel(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    BackHandler(enabled = expanded, onBack = onDismissRequest)
    // 搜索框弹起键盘时返回先收键盘，再收起面板（注册在本面板 BackHandler 之后）。
    ImeDismissBackHandler(enabled = expanded)
    val dismiss by rememberUpdatedState(onDismissRequest)
    val cs = MaterialTheme.colorScheme
    val isDark = cs.background.luminance() < 0.5f
    val borderAlpha = if (isDark) 0.55f else 0.24f
    val ambientAlpha = if (isDark) 0.36f else 0.08f
    val spotAlpha = if (isDark) 0.60f else 0.16f
    AnimatedVisibility(
        visible = expanded,
        enter = fadeIn(MolaMotion.standard(150)),
        exit = fadeOut(MolaMotion.standard(120)),
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { dismiss() } }
                    .semantics { onClick(label = "关闭模型列表") { dismiss(); true } },
            )
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = MolaTopBarHeight + 2.dp, bottom = 12.dp),
            ) {
                // 窄幅左锚定在顶栏标题（约 48dp）下方：留出右侧呼吸感，窄屏自动让位不溢出。
                val panelWidth = (maxWidth - 24.dp).coerceAtMost(308.dp)
                val startPadding = (maxWidth - panelWidth - 12.dp).coerceIn(12.dp, 48.dp)
                Surface(
                    modifier = Modifier
                        .padding(start = startPadding)
                        .width(panelWidth)
                        .height(408.dp)
                        .animateEnterExit(
                            enter = scaleIn(
                                MolaMotion.emphasized(MolaMotion.Short),
                                initialScale = 0.94f,
                                transformOrigin = TransformOrigin(0.08f, 0f),
                            ),
                            exit = scaleOut(
                                MolaMotion.standard(120),
                                targetScale = 0.97f,
                                transformOrigin = TransformOrigin(0.08f, 0f),
                            ),
                        )
                        .shadow(
                            elevation = 16.dp,
                            shape = PanelShape,
                            clip = false,
                            ambientColor = Color.Black.copy(alpha = ambientAlpha),
                            spotColor = Color.Black.copy(alpha = spotAlpha),
                        )
                        .semantics { paneTitle = "选择模型" },
                    shape = PanelShape,
                    color = panelColor(),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = BorderStroke(1.dp, cs.outline.copy(alpha = borderAlpha)),
                ) { content() }
            }
        }
    }
}

/** 列表底部还有内容可滚动时叠一层极短渐隐，避免最后一行被卡片底边生硬截半。 */
@Composable
private fun BoxScope.PickerBottomFade(listState: LazyListState) {
    val canScrollForward by remember(listState) { derivedStateOf { listState.canScrollForward } }
    val fadeAlpha by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = MolaMotion.standard(140),
        label = "pickerBottomFade",
    )
    if (fadeAlpha > 0f) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(18.dp)
                .graphicsLayer { alpha = fadeAlpha }
                .background(Brush.verticalGradient(listOf(Color.Transparent, panelColor()))),
        )
    }
}

/** 二级页的顶行：返回和标题。 */
@Composable
fun ModelPickerBackBar(title: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = 4.dp)
                .height(46.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(4.dp))
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    }
}

/** 分组标题：小号灰字，与行内文字左对齐。[onManage] 非空时右侧给「管理」。 */
@Composable
fun ModelPickerSectionHeader(title: String, onManage: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 2.dp)
            .heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onManage != null) {
            Text(
                text = "管理",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onManage)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/** 面板里一行的外形：左右内缩、圆角，按下和选中的底色都落在这个圆角里。 */
private fun Modifier.pickerItem(): Modifier =
    fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp))

/**
 * 面板里的一个模型。选中态沿用侧边栏会话行（primary 12% 底色、主色字与右侧对勾）；
 * [trailing] 放在名称与对勾之间，[note] 是名称下方的一行说明。
 * [reserveCheckSlot] 为 true 时为对勾预留固定列宽，让同页档位符号纵向对齐；
 * 本页没有任何选中项时传 false，避免右侧空出多余留白。
 */
@Composable
fun ModelPickerRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    query: String = "",
    reserveCheckSlot: Boolean = true,
    trailing: @Composable RowScope.() -> Unit = {},
    note: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .pickerItem()
            .then(if (selected) Modifier.background(cs.primary.copy(alpha = 0.12f)) else Modifier)
            .selectable(selected = selected, enabled = enabled, onClick = onClick)
            .heightIn(min = 42.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = rememberSearchHighlighted(label, query),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = when {
                    selected -> cs.primary
                    enabled -> cs.onSurface
                    else -> cs.onSurface.copy(alpha = 0.38f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            note?.invoke()
        }
        trailing()
        if (reserveCheckSlot || selected) {
            Box(Modifier.padding(start = 8.dp).size(16.dp), contentAlignment = Alignment.Center) {
                if (selected) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = cs.primary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** 列表里的一行提示（读取中、出错、空）。传入 [onClick] 时可点，如重试。 */
@Composable
fun ModelPickerMessage(text: String, onClick: (() -> Unit)? = null) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .pickerItem()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    )
}

/** 首页模型菜单「电脑」页里的一台电脑。 */
data class DesktopRunTarget(
    val machineId: String,
    val name: String,
    val online: Boolean,
    /** 未配对的点开时先用账号配对。 */
    val paired: Boolean,
)

/** 首页模型菜单里点开的那台电脑：它的模型，或读取中、读取失败。 */
data class DesktopModelsState(
    val machineId: String,
    val loading: Boolean = false,
    val groups: List<RemoteModelGroup> = emptyList(),
    val error: String? = null,
)

/** 「电脑」页的一行：电脑名、在线状态，点进去选模型。离线不可点。 */
@Composable
fun DesktopTargetRow(
    target: DesktopRunTarget,
    query: String = "",
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .pickerItem()
            .clickable(enabled = target.online, onClick = onClick)
            .heightIn(min = 50.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AgentMonitorIcon(if (target.online) cs.primary else cs.onSurfaceVariant, Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = rememberSearchHighlighted(target.name, query),
                style = MaterialTheme.typography.bodyMedium,
                color = if (target.online) cs.onSurface else cs.onSurface.copy(alpha = 0.38f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    !target.online -> "离线"
                    !target.paired -> "在线（未配对）"
                    else -> "在线"
                },
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 打开时的首个可见行：当前项往前两行，上方还能看到一点上下文。 */
private fun initialIndexFor(selectedIndex: Int): Int = (selectedIndex - 2).coerceAtLeast(0)

/** 电脑模型列表打开时的首个可见行：按 [remoteModelItems] 的排法（分组标题各占一行）找到当前模型。 */
fun remoteInitialIndex(
    groups: List<RemoteModelGroup>,
    isSelected: (RemoteModelGroup, RemoteModelChoice) -> Boolean,
): Int {
    val (agents, providers) = groups.partition { it.isAgent }
    var index = 0
    if (agents.isNotEmpty()) {
        index += 1
        val i = agents.indexOfFirst { agent -> agent.models.any { isSelected(agent, it) } }
        if (i >= 0) return initialIndexFor(index + i)
        index += agents.size
    }
    providers.forEach { group ->
        index += 1
        val i = group.models.indexOfFirst { isSelected(group, it) }
        if (i >= 0) return initialIndexFor(index + i)
        index += group.models.size
    }
    return 0
}

/** 电脑上的外部 Agent 与 Work / BYOK 模型。Agent 单独一组排在最前，每个只占一行；模型按服务商分组。 */
fun LazyListScope.remoteModelItems(
    groups: List<RemoteModelGroup>,
    isSelected: (RemoteModelGroup, RemoteModelChoice) -> Boolean,
    enabled: Boolean,
    onPick: (RemoteModelGroup, RemoteModelChoice) -> Unit,
) {
    val hasSelected = groups.any { group -> group.models.any { isSelected(group, it) } }
    val (agents, providers) = groups.partition { it.isAgent }
    if (agents.isNotEmpty()) {
        item { ModelPickerSectionHeader("Agent") }
        items(agents) { agent ->
            val current = agent.models.firstOrNull { isSelected(agent, it) }
            AgentPickerRow(
                name = agent.provider,
                selected = current != null,
                locked = agent.models.isEmpty(),
                enabled = enabled && agent.models.isNotEmpty(),
                onClick = { (current ?: agent.models.firstOrNull())?.let { onPick(agent, it) } },
            )
        }
    }
    if (providers.isNotEmpty()) item { ModelPickerSectionHeader("MolaGPT") }
    providers.forEach { group ->
        items(group.models) { model ->
            ModelPickerRow(
                label = model.label,
                trailing = {
                    if (group.family != "work") Text(
                        group.provider, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 100.dp),
                    )
                },
                selected = isSelected(group, model),
                enabled = enabled,
                reserveCheckSlot = hasSelected,
                onClick = { onPick(group, model) },
            )
        }
    }
}

/** 外部 Agent 的一行：带图标底块，比模型行高，与模型区分开。它内部的模型在输入区选。 */
@Composable
private fun AgentPickerRow(name: String, selected: Boolean, locked: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val alpha = if (enabled) 1f else 0.38f
    Row(
        modifier = Modifier
            .pickerItem()
            .then(if (selected) Modifier.background(cs.primary.copy(alpha = 0.12f)) else Modifier)
            .selectable(selected = selected, enabled = enabled, onClick = onClick)
            .heightIn(min = 50.dp)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(cs.primary.copy(alpha = 0.10f * alpha)),
            contentAlignment = Alignment.Center,
        ) {
            if (com.molagpt.app.core.render.remoteAgentIcon(name) != null)
                com.molagpt.app.core.render.RemoteAgentIcon(name, Modifier.size(23.dp))
            else Icon(Icons.Filled.Terminal, contentDescription = null, tint = cs.primary.copy(alpha = alpha), modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) cs.primary else cs.onSurface.copy(alpha = alpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (locked) Text("需在电脑端授权", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = cs.primary, modifier = Modifier.size(16.dp))
    }
}

/** 点开一台电脑后的一页：返回行，然后是它的 Agent 与 Work / BYOK 模型。盖在首页上，自身不让触摸漏下去。 */
@Composable
fun DesktopModelMenuPage(
    target: DesktopRunTarget,
    state: DesktopModelsState?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPick: (RemoteModelGroup, RemoteModelChoice) -> Unit,
    selected: (RemoteModelGroup, RemoteModelChoice) -> Boolean = { _, _ -> false },
) {
    val groups = state?.groups.orEmpty()
    val listState = rememberLazyListState(remoteInitialIndex(groups, selected))
    Column(Modifier.fillMaxSize().background(panelColor()).pointerInput(Unit) {}) {
        ModelPickerBackBar(target.name, onBack)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 12.dp),
            ) {
                when {
                    state == null || state.loading -> item { ModelPickerMessage("正在读取电脑上的模型…") }
                    state.error != null -> item { ModelPickerMessage("${state.error} · 点此重试", onRetry) }
                    groups.isEmpty() -> item { ModelPickerMessage("电脑上没有可用的模型或 Agent") }
                    else -> remoteModelItems(groups, selected, enabled = true, onPick = onPick)
                }
            }
            PickerBottomFade(listState)
        }
    }
}

/** 首页的标签页。MolaGPT 与自定义 API 分属两个阵营，选另一阵营的模型会新建对话。 */
private enum class PickerTab(val title: String, val kind: ProviderKind?) {
    Mola("MolaGPT", ProviderKind.MOLAGPT),
    Byok("自定义 API", ProviderKind.BYOK),
    Desktops("电脑", null),
}

/**
 * 模型面板的内容。首页按标签分成 MolaGPT、自定义 API、电脑三页（只有一页时不显示标签），
 * 点开一台电脑后是它的模型页。首页与电脑上的新对话共用这一份。[desktopPage] 为 null 时显示首页。
 */
@Composable
fun ModelMenuContent(
    state: ChatUiState,
    desktopPage: String?,
    onDesktopPageChange: (String?) -> Unit,
    desktopTargets: List<DesktopRunTarget>,
    /** 点开的那台电脑的模型。传函数：只有电脑页读它，读取状态变化不牵动外面的页面。 */
    desktopModels: () -> DesktopModelsState?,
    onOpenDesktopModels: (machineId: String) -> Unit,
    onPickDesktopModel: (DesktopRunTarget, RemoteModelGroup, RemoteModelChoice) -> Unit,
    onPickModel: (ProviderModel) -> Unit,
    onRefreshModels: () -> Unit,
    /** 点 BYOK 分组的「管理」，进入该提供商的管理页。 */
    onOpenProvider: (providerId: String) -> Unit = {},
    /** 本机模型是否标出当前选中项；在电脑对话里打开时不标。 */
    showSelection: Boolean = true,
    /** 当前对话已有内容：另一阵营那一页顶上说明选择会新建对话。 */
    campSwitchStartsNewChat: Boolean = false,
    isDesktopModelSelected: (machineId: String, providerId: String, modelId: String) -> Boolean = { _, _, _ -> false },
    /** PPT 制作模式下允许的模型配置键集合；非 null 时其余模型在菜单中禁用并说明。 */
    slidesAllowedModelKeys: Set<String>? = null,
) {
    val openDesktop = desktopPage?.let { id -> desktopTargets.firstOrNull { it.machineId == id } }
    BackHandler(enabled = openDesktop != null) { onDesktopPageChange(null) }
    val initialTab = remember {
        when {
            desktopPage != null -> PickerTab.Desktops
            showSelection && state.providerKind == ProviderKind.BYOK -> PickerTab.Byok
            else -> PickerTab.Mola
        }
    }
    // 电脑页盖在首页上滑入，首页一直留着：返回时停在离开时的位置，也不用重新组合。
    // 首页同时左移让位，与系统 Activity 转场一致（见 PageTransitions）。
    val transitions = rememberPageTransitions()
    val shiftPx = with(LocalDensity.current) { 96.dp.toPx() }
    val homeShift by animateFloatAsState(
        targetValue = if (openDesktop != null) -shiftPx else 0f,
        animationSpec = tween(450, easing = MolaMotion.FastOutExtraSlowIn),
        label = "modelMenuHomeShift",
    )
    val focusManager = LocalFocusManager.current
    Box(Modifier.fillMaxSize()) {
        ModelMenuHome(
            modifier = Modifier
                .graphicsLayer { translationX = homeShift }
                .then(if (openDesktop != null) Modifier.clearAndSetSemantics {} else Modifier),
            state = state,
            initialTab = initialTab,
            desktopTargets = desktopTargets,
            onOpenDesktop = { target ->
                focusManager.clearFocus()
                onDesktopPageChange(target.machineId)
                onOpenDesktopModels(target.machineId)
            },
            onPickModel = onPickModel,
            onRefreshModels = onRefreshModels,
            onOpenProvider = onOpenProvider,
            showSelection = showSelection,
            campSwitchStartsNewChat = campSwitchStartsNewChat,
            slidesAllowedModelKeys = slidesAllowedModelKeys,
        )
        AnimatedContent(
            targetState = openDesktop,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                if (targetState != null) {
                    ContentTransform(transitions.openEnter, ExitTransition.None, sizeTransform = null)
                } else {
                    ContentTransform(EnterTransition.None, transitions.closeExit, sizeTransform = null)
                }
            },
            contentKey = { it?.machineId },
            label = "modelMenuDesktopPage",
        ) { desktop ->
            if (desktop != null) {
                DesktopModelMenuPage(
                    target = desktop,
                    state = desktopModels()?.takeIf { it.machineId == desktop.machineId },
                    onBack = { onDesktopPageChange(null) },
                    onRetry = { onOpenDesktopModels(desktop.machineId) },
                    selected = { group, model -> isDesktopModelSelected(desktop.machineId, group.providerId, model.id) },
                    onPick = { group, model -> onPickDesktopModel(desktop, group, model) },
                )
            }
        }
    }
}

@Composable
private fun ModelMenuHome(
    modifier: Modifier,
    state: ChatUiState,
    initialTab: PickerTab,
    desktopTargets: List<DesktopRunTarget>,
    onOpenDesktop: (DesktopRunTarget) -> Unit,
    onPickModel: (ProviderModel) -> Unit,
    onRefreshModels: () -> Unit,
    onOpenProvider: (providerId: String) -> Unit,
    showSelection: Boolean,
    campSwitchStartsNewChat: Boolean,
    slidesAllowedModelKeys: Set<String>?,
) {
    val cs = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    val q = query.trim()
    val groups = remember(state.modelGroups, q) {
        if (q.isEmpty()) {
            state.modelGroups
        } else {
            state.modelGroups.mapNotNull { group ->
                group.models
                    .filter { it.displayName.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true) }
                    .takeIf { it.isNotEmpty() }
                    ?.let { group.copy(models = it) }
            }
        }
    }
    val molaModels = groups.filter { it.kind == ProviderKind.MOLAGPT }.flatMap { it.models }
    val byokGroups = groups.filter { it.kind == ProviderKind.BYOK }
    val desktops = if (q.isEmpty()) desktopTargets else desktopTargets.filter { it.name.contains(q, ignoreCase = true) }
    val hasMola = state.modelGroups.any { it.kind == ProviderKind.MOLAGPT }
    val tabs = buildList {
        add(PickerTab.Mola)
        if (state.modelGroups.any { it.kind == ProviderKind.BYOK }) add(PickerTab.Byok)
        if (desktopTargets.isNotEmpty()) add(PickerTab.Desktops)
    }
    fun count(tab: PickerTab) = when (tab) {
        PickerTab.Mola -> molaModels.size
        PickerTab.Byok -> byokGroups.sumOf { it.models.size }
        PickerTab.Desktops -> desktops.size
    }
    fun showsNotice(tab: PickerTab) = campSwitchStartsNewChat && tab.kind != null && tab.kind != state.providerKind

    val selected = state.selectedModel?.takeIf { showSelection }
    fun isSelected(model: ProviderModel) =
        selected != null && model.id == selected.id && model.providerId == selected.providerId
    val noticeRows = { tab: PickerTab -> if (showsNotice(tab)) 1 else 0 }
    val molaList = rememberLazyListState(
        initialIndexFor(molaModels.indexOfFirst(::isSelected).let { if (it < 0) -1 else it + noticeRows(PickerTab.Mola) }),
    )
    val byokList = rememberLazyListState(
        initialIndexFor(
            run {
                var index = noticeRows(PickerTab.Byok)
                byokGroups.forEach { group ->
                    index += 1
                    val i = group.models.indexOfFirst(::isSelected)
                    if (i >= 0) return@run index + i
                    index += group.models.size
                }
                -1
            },
        ),
    )
    val desktopList = rememberLazyListState()
    LaunchedEffect(q) {
        if (q.isNotEmpty()) {
            molaList.scrollToItem(0)
            byokList.scrollToItem(0)
            desktopList.scrollToItem(0)
        }
    }
    val pagerState = rememberPagerState(initialPage = remember { tabs.indexOf(initialTab).coerceAtLeast(0) }) { tabs.size }
    val currentPage = pagerState.currentPage.coerceIn(0, tabs.lastIndex)
    val activeTab = tabs[currentPage]
    val scope = rememberCoroutineScope()

    val molaHasSelected = molaModels.any(::isSelected)
    val byokHasSelected = byokGroups.any { g -> g.models.any(::isSelected) }

    Column(modifier.fillMaxSize().background(panelColor())) {
        // 头部布局与侧边栏保持同一套顺序与控件：搜索框在上（MolaSearchField），来源分段栏在下（SegmentedTabs）。
        MolaSearchField(
            query = query,
            onQueryChange = { query = it },
            placeholder = if (activeTab == PickerTab.Desktops) "搜索电脑" else "搜索模型",
            modifier = Modifier.padding(
                start = 10.dp,
                end = 10.dp,
                top = 10.dp,
                bottom = if (tabs.size > 1) 8.dp else 10.dp,
            ),
            trailing = if (activeTab == PickerTab.Mola) {
                {
                    if (state.isModelRefreshing) {
                        CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 1.8.dp)
                    } else {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClick = onRefreshModels),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = if (state.isMolaModelConfigLoaded) "刷新 MolaGPT 模型列表" else "加载 MolaGPT 模型",
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            } else {
                null
            },
        )
        if (tabs.size > 1) {
            SegmentedTabs(
                labels = tabs.map { tab -> if (q.isEmpty()) tab.title else "${tab.title} ${count(tab)}" },
                selectedIndex = currentPage,
                pagerPosition = pagerState.currentPage + pagerState.currentPageOffsetFraction,
                onSelect = { index -> scope.launch { pagerState.animateScrollToPage(index) } },
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
            )
        }
        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f),
            key = { tabs[it].name },
            verticalAlignment = Alignment.Top,
        ) { page ->
            val tab = tabs[page]
            val listState: LazyListState = when (tab) {
                PickerTab.Mola -> molaList
                PickerTab.Byok -> byokList
                PickerTab.Desktops -> desktopList
            }
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 12.dp),
                ) {
                if (showsNotice(tab) && count(tab) > 0) item { CampSwitchNotice() }
                when (tab) {
                    PickerTab.Mola -> {
                        itemsIndexed(molaModels) { idx, model ->
                            ModelOptionRow(
                                model = model,
                                selected = isSelected(model),
                                query = q,
                                reserveCheckSlot = molaHasSelected,
                                slidesAllowedModelKeys = slidesAllowedModelKeys,
                                onClick = { onPickModel(model) },
                            )
                            // 首项为无定价路由入口（如 MolaGPT Routes）时，用极淡横线与具体计费模型隔开。
                            if (idx == 0 && model.creditSymbol == null && molaModels.size > 1) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp),
                                    color = cs.outlineVariant.copy(alpha = 0.55f),
                                )
                            }
                        }
                        when {
                            !hasMola -> item {
                                ModelPickerMessage(
                                    text = when {
                                        state.isModelRefreshing -> "正在获取 MolaGPT 模型..."
                                        state.isMolaModelConfigLoaded -> "暂无可用 MolaGPT 模型 · 点此刷新"
                                        else -> "未获取到 MolaGPT 模型 · 点此重试"
                                    },
                                    onClick = onRefreshModels.takeIf { !state.isModelRefreshing },
                                )
                            }
                            molaModels.isEmpty() -> item { ModelPickerMessage("没有匹配的模型") }
                        }
                    }
                    PickerTab.Byok -> {
                        byokGroups.forEach { group ->
                            item {
                                ModelPickerSectionHeader(
                                    group.models.firstOrNull()?.providerName ?: group.title,
                                    onManage = group.providerId?.let { id -> { onOpenProvider(id) } },
                                )
                            }
                            items(group.models) { model ->
                                ModelOptionRow(
                                    model = model,
                                    selected = isSelected(model),
                                    query = q,
                                    reserveCheckSlot = byokHasSelected,
                                    slidesAllowedModelKeys = slidesAllowedModelKeys,
                                    onClick = { onPickModel(model) },
                                )
                            }
                        }
                        if (byokGroups.isEmpty()) item { ModelPickerMessage("没有匹配的模型") }
                    }
                    PickerTab.Desktops -> {
                        items(desktops) { target ->
                            DesktopTargetRow(target = target, query = q) { onOpenDesktop(target) }
                        }
                        if (desktops.isEmpty()) item { ModelPickerMessage("没有匹配的电脑") }
                    }
                }
            }
            PickerBottomFade(listState)
            }
        }
    }
}

/** 另一阵营那一页顶上的说明。 */
@Composable
private fun CampSwitchNotice() {
    Text(
        "选择下方模型将新建对话",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** 本机模型的一行：点数档位、峰谷时段，以及挡住它的原因。 */
@Composable
private fun ModelOptionRow(
    model: ProviderModel,
    selected: Boolean,
    query: String,
    reserveCheckSlot: Boolean,
    slidesAllowedModelKeys: Set<String>?,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val slidesIncompatible = slidesAllowedModelKeys != null &&
        (model.providerKind != ProviderKind.MOLAGPT || model.molaGptModelKey !in slidesAllowedModelKeys)
    val quotaNote = model.quotaMessage
        ?.lineSequence()
        ?.firstOrNull { it.isNotBlank() }
    val noteText = quotaNote ?: if (slidesIncompatible) "暂不支持制作 PPT" else null
    val noteIsError = quotaNote != null && !model.loginRequired
    ModelPickerRow(
        label = model.displayName,
        selected = selected,
        query = query,
        reserveCheckSlot = reserveCheckSlot,
        trailing = {
            // 点数档位复用账户页 CreditSymbol（含限免、等宽与分级着色）。
            if (model.creditSymbol != null) {
                Spacer(Modifier.width(8.dp))
                CreditSymbol(model.creditSymbol)
            }
            // 峰谷时段复用统一 InlineBadge，严格使用主题令牌。
            model.pricingPeriodLabel?.let { period ->
                Spacer(Modifier.width(6.dp))
                InlineBadge(
                    text = period,
                    color = if (model.pricingPeriod == "peak") cs.primary else cs.onSurfaceVariant,
                )
            }
        },
        // 挡住的原因直接用服务端文案。首行是标题（如「今日点数已用完」），这里只放这一行。
        note = noteText?.let { msg ->
            {
                Text(
                    msg,
                    style = MaterialTheme.typography.labelSmall,
                    // 「请登录后使用」「暂不支持制作 PPT」不是故障，不用错误色
                    color = if (noteIsError) cs.error else cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        // 额度/风控挡住的模型留在列表里但不可选（与 Web 一致）。
        // 直接从列表删掉会让「点数用完」表现为模型凭空消失。
        // 需要登录的例外：点了直接去登录页。
        enabled = !slidesIncompatible && (!model.quotaBlocked || model.loginRequired),
        onClick = onClick,
    )
}
