package com.molagpt.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import com.molagpt.app.core.render.MolaScaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import com.molagpt.app.core.render.MolaTopBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.molagpt.app.core.model.ByokProvider
import com.molagpt.app.core.model.ByokPurpose
import com.molagpt.app.core.model.ByokImageFormat
import com.molagpt.app.core.model.ByokProviderType
import coil3.compose.AsyncImage
import java.util.UUID

/**
 * BYOK 提供商列表页（独立子页面，从设置页进入）。
 * 卡片展示每个自定义服务，点击进详情；FAB 打开预设选择底部弹层，选中即落库并跳详情。
 * 列表与详情分层管理，设计语言沿用 MolaGPT（玫瑰粉、圆角卡片、M3）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ByokProvidersScreen(
    viewModel: SettingsViewModel,
    onOpenDetail: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    purpose: ByokPurpose? = null,
) {
    val allProviders by viewModel.byokProviderList.collectAsStateWithLifecycle()
    val providers = remember(allProviders, purpose) {
        allProviders.filter { purpose == null || it.purpose == purpose }
    }
    val imageOnly = purpose == ByokPurpose.IMAGE
    val status by viewModel.byokStatus.collectAsStateWithLifecycle()
    val molaApiAvailable by viewModel.molaApiAvailable.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showPresetSheet by remember { mutableStateOf(false) }
    val chevronPainter = rememberVectorPainter(Icons.AutoMirrored.Filled.KeyboardArrowRight)
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedTrackColor = MaterialTheme.colorScheme.primary,
        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
        uncheckedBorderColor = MaterialTheme.colorScheme.outline,
    )

    LaunchedEffect(status) {
        status?.let {
            snackbar.showSnackbar(it)
            viewModel.clearByokStatus()
        }
    }

    MolaScaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {
            MolaTopBar(
                title = { Text(if (imageOnly) "图像服务" else "BYOK 模型配置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showPresetSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.navigationBarsPadding(),
            ) {
                Icon(Icons.Filled.Add, contentDescription = if (imageOnly) "添加图像服务" else "添加服务")
            }
        },
    ) { inner ->
        val layoutDirection = LocalLayoutDirection.current
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = inner.calculateStartPadding(layoutDirection) + 14.dp,
                end = inner.calculateEndPadding(layoutDirection) + 14.dp,
                top = inner.calculateTopPadding(),
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!imageOnly) {
                item(key = "pricing_actions", contentType = "pricing") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ByokPricingActions(viewModel, snackbar)
                    }
                }
            }
            item(key = "section_providers", contentType = "section") {
                SectionTitle("已添加的服务")
            }
            if (providers.isEmpty()) {
                item(key = "empty_hint", contentType = "empty") {
                    EmptyProvidersHint(imageOnly)
                }
            } else {
                items(providers, key = { it.id }, contentType = { "provider" }) { provider ->
                    ProviderCard(
                        provider = provider,
                        chevronPainter = chevronPainter,
                        switchColors = switchColors,
                        onClick = { onOpenDetail(provider.id) },
                        onToggle = { enabled ->
                            viewModel.setByokProviderEnabled(provider.id, enabled)
                        },
                    )
                }
            }

            if (!imageOnly) {
                item(key = "section_info", contentType = "section") {
                    SectionTitle("说明")
                }
                item(key = "info_card", contentType = "info") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                    ) {
                        Text(
                            "支持任意 OpenAI 兼容接口（DeepSeek、Qwen、Moonshot、OneAPI 等）以及 Anthropic、" +
                                "Google Gemini 原生格式。添加并启用后，可在对话界面的模型选择器中切换使用，密钥仅保存在本机。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }
        }
    }

    if (showPresetSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPresetSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            // 自带 inset 置 0，底部留白只由内容的 navigationBarsPadding 处理一次（否则全屏展开时底部多一条白条把内容顶出屏幕）。
            contentWindowInsets = { WindowInsets(0) },
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(if (imageOnly) "添加图像服务" else "添加服务", style = MaterialTheme.typography.titleLarge)
                Text(
                    "选择一个预设快速开始，或选「自定义」从空白创建。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                )
                val presets = viewModel.byokPresets.filter { purpose == null || it.purpose == purpose }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (molaApiAvailable && !imageOnly) {
                        Text(
                            "MolaGPT",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                        )
                        val molaPreset = com.molagpt.app.core.model.ByokProviderPresets.molagptApi
                        PresetRow(molaPreset, subtitle = "用 MolaGPT 账号接入") {
                            showPresetSheet = false
                            val id = "byok-${molaPreset.id}-" + UUID.randomUUID().toString().replace("-", "").take(6)
                            viewModel.saveByokProvider(molaPreset.copy(id = id))
                            onOpenDetail(id)
                        }
                    }
                    PresetGroup("OpenAI 格式 API", presets.filter {
                        it.purpose == com.molagpt.app.core.model.ByokPurpose.CHAT &&
                            (it.type == ByokProviderType.OPENAI_COMPAT || it.type == ByokProviderType.OPENAI_RESPONSE)
                    }) { preset ->
                        showPresetSheet = false
                        val id = "byok-${preset.id}-" + UUID.randomUUID().toString().replace("-", "").take(6)
                        viewModel.saveByokProvider(preset.copy(id = id))
                        onOpenDetail(id)
                    }
                    PresetGroup("Claude", presets.filter { it.type == ByokProviderType.ANTHROPIC }) { preset ->
                        showPresetSheet = false
                        val id = "byok-${preset.id}-" + UUID.randomUUID().toString().replace("-", "").take(6)
                        viewModel.saveByokProvider(preset.copy(id = id))
                        onOpenDetail(id)
                    }
                    PresetGroup("Gemini", presets.filter {
                        it.purpose == com.molagpt.app.core.model.ByokPurpose.CHAT && it.type == ByokProviderType.GEMINI
                    }) { preset ->
                        showPresetSheet = false
                        val id = "byok-${preset.id}-" + UUID.randomUUID().toString().replace("-", "").take(6)
                        viewModel.saveByokProvider(preset.copy(id = id))
                        onOpenDetail(id)
                    }
                    PresetGroup("图像服务", presets.filter {
                        it.purpose == com.molagpt.app.core.model.ByokPurpose.IMAGE
                    }) { preset ->
                        showPresetSheet = false
                        val id = "byok-${preset.id}-" + UUID.randomUUID().toString().replace("-", "").take(6)
                        viewModel.saveByokProvider(preset.copy(id = id))
                        onOpenDetail(id)
                    }
                    Text(
                        "自定义",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                    )
                    PresetRow(
                        ByokProvider(
                            id = "custom",
                            name = "自定义",
                            type = ByokProviderType.OPENAI_COMPAT,
                            baseUrl = "",
                        ),
                        subtitle = if (imageOnly) "OpenAI 兼容接口或中转站" else null,
                    ) {
                        showPresetSheet = false
                        val id = "byok-custom-" + UUID.randomUUID().toString().replace("-", "").take(8)
                        viewModel.saveByokProvider(
                            ByokProvider(
                                id = id,
                                name = if (imageOnly) "新图像服务" else "新服务",
                                type = ByokProviderType.OPENAI_COMPAT,
                                baseUrl = "",
                                purpose = purpose ?: ByokPurpose.CHAT,
                                imageEditPath = if (imageOnly) "v1/images/edits" else "",
                            ),
                        )
                        onOpenDetail(id)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderCard(
    provider: ByokProvider,
    chevronPainter: Painter,
    switchColors: SwitchColors,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val summary = remember(provider.purpose, provider.type, provider.imageFormat, provider.models) {
        providerSummary(provider)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ProviderCardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), ProviderCardShape)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProviderAvatar(provider)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    provider.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Box(
                    modifier = Modifier
                        .padding(start = 7.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            if (provider.enabled) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        ),
                )
            }
            Text(
                "${provider.models.size} 个模型 · $summary",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Switch(
            checked = provider.enabled,
            onCheckedChange = onToggle,
            colors = switchColors,
        )
        ForwardChevron(modifier = Modifier.padding(start = 4.dp), painter = chevronPainter)
    }
}

@Composable
private fun PresetGroup(
    title: String,
    presets: List<ByokProvider>,
    onSelect: (ByokProvider) -> Unit,
) {
    if (presets.isEmpty()) return
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
    )
    presets.forEach { preset -> PresetRow(preset) { onSelect(preset) } }
}

@Composable
private fun PresetRow(preset: ByokProvider, subtitle: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProviderAvatar(preset)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(preset.name, style = MaterialTheme.typography.titleMedium)
            Text(
                subtitle ?: preset.baseUrl.ifBlank { "从空白配置创建" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        ForwardChevron()
    }
}

@Composable
private fun ProviderAvatar(provider: ByokProvider) {
    val icon = when (provider.baseUrl.trim().trimEnd('/').lowercase()) {
        "https://openrouter.ai/api" -> R.raw.provider_openrouter
        "https://api.openai.com" -> R.raw.provider_openai
        "https://api.deepseek.com" -> R.raw.provider_deepseek
        "https://api.moonshot.cn" -> R.raw.provider_kimi
        "https://api.siliconflow.cn" -> R.raw.provider_siliconflow
        "https://dashscope.aliyuncs.com/compatible-mode" -> R.raw.provider_bailian
        "https://open.bigmodel.cn/api/paas" -> R.raw.provider_zhipu
        "https://api.groq.com/openai" -> R.raw.provider_groq
        "https://api.x.ai" -> R.raw.provider_xai
        "https://api.together.xyz" -> R.raw.provider_together
        "https://api.anthropic.com" -> R.raw.provider_anthropic
        "https://chatgpt.wljay.cn" -> R.drawable.molagpt_logo
        "https://generativelanguage.googleapis.com/v1beta" -> R.raw.provider_gemini
        else -> null
    }
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(ProviderAvatarShape)
            .background(if (icon == null) protocolColor(provider.type) else ProviderAvatarDarkBg),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            val monochrome = icon == R.raw.provider_openai || icon == R.raw.provider_groq ||
                icon == R.raw.provider_xai || icon == R.raw.provider_anthropic
            AsyncImage(
                model = icon,
                contentDescription = null,
                modifier = Modifier.size(25.dp),
                colorFilter = if (monochrome) MonochromeIconFilter else null,
            )
        } else {
            Text(
                provider.name.firstOrNull()?.uppercase() ?: "?",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun EmptyProvidersHint(imageOnly: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(if (imageOnly) "还没有图像服务" else "还没有自定义服务", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            if (imageOnly) "点击右下角 + 添加" else "点击右下角 + 接入你自己的 API",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        )
    }
}

internal fun protocolLabel(type: ByokProviderType): String = when (type) {
    ByokProviderType.OPENAI_COMPAT -> "OpenAI 兼容"
    ByokProviderType.OPENAI_RESPONSE -> "OpenAI Responses"
    ByokProviderType.ANTHROPIC -> "Anthropic"
    ByokProviderType.GEMINI -> "Gemini"
}

internal fun imageFormatLabel(format: ByokImageFormat): String = when (format) {
    ByokImageFormat.OPENAI_IMAGES -> "图像接口"
    ByokImageFormat.OPENAI_CHAT_IMAGE -> "对话接口"
}

internal fun imageFormatDescription(format: ByokImageFormat): String = when (format) {
    ByokImageFormat.OPENAI_IMAGES -> "适用于 gpt-image、Seedream、Qwen-Image 等图像模型"
    ByokImageFormat.OPENAI_CHAT_IMAGE -> "适用于 Nano Banana 等可输出图像的多模态模型"
}

/** 服务卡片上的协议说明；图像服务列出模型实际用到的接口。 */
private fun providerSummary(provider: ByokProvider): String {
    if (provider.purpose != ByokPurpose.IMAGE) {
        return protocolLabel(provider.type)
    }
    if (provider.type == ByokProviderType.GEMINI) return "Gemini · 对话接口"
    val formats = provider.models.map { provider.imageFormatFor(it.id) }.toSet().ifEmpty { setOf(provider.imageFormat) }
    return ByokImageFormat.entries.filter { it in formats }.joinToString(" / ") { imageFormatLabel(it) }
}

internal fun protocolColor(type: ByokProviderType): Color = when (type) {
    ByokProviderType.OPENAI_COMPAT -> Color(0xFF10A37F)
    ByokProviderType.OPENAI_RESPONSE -> Color(0xFF10A37F)
    ByokProviderType.ANTHROPIC -> Color(0xFFD4763B)
    ByokProviderType.GEMINI -> Color(0xFF4285F4)
}

private val ProviderCardShape = RoundedCornerShape(18.dp)
private val ProviderAvatarShape = RoundedCornerShape(11.dp)
private val ProviderAvatarDarkBg = Color(0xFF1C2030)
private val MonochromeIconFilter = ColorFilter.tint(Color.White)
