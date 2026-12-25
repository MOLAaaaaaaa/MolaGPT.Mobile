package com.molagpt.app.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.RadioButton
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import com.molagpt.app.core.render.MolaScaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.molagpt.app.core.render.MolaTopBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.molagpt.app.core.model.ByokImageFormat
import com.molagpt.app.core.model.ByokProvider
import com.molagpt.app.core.model.ByokProviderType
import com.molagpt.app.core.network.inferByokImageFormat
import com.molagpt.app.core.model.CustomBodyParam
import com.molagpt.app.core.model.ModelContextWindows
import com.molagpt.app.core.model.ModelPricing
import com.molagpt.app.core.model.ModelsDevPrice
import com.molagpt.app.core.model.ModelsDevPricing
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.ProviderModel
import com.molagpt.app.core.model.ThinkingBehavior
import com.molagpt.app.core.model.ThinkingConfig
import com.molagpt.app.core.model.ThinkingDetectSource
import com.molagpt.app.core.model.ThinkingKinds
import com.molagpt.app.core.model.ThinkingParamKind
import com.molagpt.app.core.model.defaultGeminiImagePath
import com.molagpt.app.core.render.ImeDismissBackHandler
import com.molagpt.app.core.render.SegmentedControl
import kotlinx.coroutines.launch

/**
 * BYOK 提供商详情页：配置 / 模型 两个分区（胶囊分段控件切换）。
 * 配置区编辑协议、地址、密钥、路径并保存/删除；模型区列出模型、自动获取、手动增删改（底部弹层编辑），
 * 以及已添加模型的多选 / 全选 / 批量删除。
 * 表单态以 [ByokProvider] 为单一来源，编辑直接 copy 后调 saveByokProvider 落库。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ByokProviderDetailScreen(
    providerId: String,
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** 非空时进入页面即打开该模型的编辑弹层（推理参数设置深链）。 */
    initialEditModelId: String? = null,
    showPurpose: Boolean = true,
    /** MolaGPT 账号接入的服务：非支持者去支持页，「管理 API」打开网页控制台。 */
    onOpenSupport: () -> Unit = {},
    onOpenApiKeys: () -> Unit = {},
) {
    val providers by viewModel.byokProviderList.collectAsStateWithLifecycle()
    val account by viewModel.status.collectAsStateWithLifecycle()
    val molaConnecting by viewModel.molaApiConnecting.collectAsStateWithLifecycle()
    val status by viewModel.byokStatus.collectAsStateWithLifecycle()
    val provider = providers.firstOrNull { it.id == providerId }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var editingModel by remember { mutableStateOf<ModelDraft?>(null) }
    // 自动获取：拉取后进入选择 sheet，用户勾选再添加（不再全量自动添加）。
    var fetching by remember { mutableStateOf(false) }
    var fetchResult by remember { mutableStateOf<List<com.molagpt.app.core.model.ProviderModel>?>(null) }
    // 模型多选态提到页面级，才能挂 Scaffold FAB（与提供商列表加号同位置）。
    var selectingModels by remember(providerId) { mutableStateOf(false) }
    var selectedModelIds by remember(providerId) { mutableStateOf(emptySet<String>()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var consumedInitialEdit by remember(providerId, initialEditModelId) { mutableStateOf(false) }

    // 键盘弹着时返回先收键盘，不退页面（三星等未启用预测式返回的机型会穿透到 NavHost）。
    ImeDismissBackHandler()

    LaunchedEffect(status) {
        status?.let {
            snackbar.showSnackbar(it)
            viewModel.clearByokStatus()
        }
    }
    // 深链：provider 就绪后切到「模型」Tab 并打开对应模型编辑弹层。
    LaunchedEffect(provider, initialEditModelId, consumedInitialEdit) {
        if (consumedInitialEdit) return@LaunchedEffect
        val targetId = initialEditModelId?.trim().orEmpty()
        if (targetId.isEmpty() || provider == null) return@LaunchedEffect
        val model = provider.models.firstOrNull { it.id == targetId } ?: return@LaunchedEffect
        tab = 1
        editingModel = ModelDraft.from(model, provider.baseUrl)
        consumedInitialEdit = true
    }
    // 离开「模型」Tab 时退出多选，避免配置页仍露出删除 FAB。
    LaunchedEffect(tab) {
        if (tab != 1) {
            selectingModels = false
            selectedModelIds = emptySet()
            showBatchDeleteConfirm = false
        }
    }

    // 配置页未保存的草稿（用途/类型等改动）。切出配置页做联网操作前先落库，
    // 否则模型页的「自动获取」会读到旧用途 → 返回全量模型而非图像模型。
    val saveDraftRef = remember { mutableStateOf<com.molagpt.app.core.model.ByokProvider?>(null) }

    suspend fun persistDraft(): com.molagpt.app.core.model.ByokProvider? {
        val p = provider ?: return null
        val draft = saveDraftRef.value
        if (draft != null && draft != p) {
            viewModel.saveByokProvider(draft)
            delay(150) // 等 flow emit 再返回，让 fetchByokModels 读到最新用途
            saveDraftRef.value = null
            return draft
        }
        return p
    }

    MolaScaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {
            MolaTopBar(
                title = { Text(provider?.name ?: "服务详情", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            // 与 ByokProvidersScreen 加号同款：右下角圆角 FAB + navigationBarsPadding。
            if (tab == 1 && selectingModels && selectedModelIds.isNotEmpty()) {
                FloatingActionButton(
                    onClick = { showBatchDeleteConfirm = true },
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.navigationBarsPadding(),
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除已选")
                }
            }
        },
    ) { inner ->
        if (provider == null) {
            Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.Center) {
                Text("服务不存在或已删除", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@MolaScaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
        ) {
            SegmentedControl(
                options = listOf("config" to "配置", "models" to "模型 (${provider.models.size})"),
                selected = if (tab == 0) "config" else "models",
                onSelect = { tab = if (it == "config") 0 else 1 },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            )
            Column(
                modifier = Modifier
                    // weight(1f) 吃掉分段控件下方剩余高度，视口贴到屏幕底（含手势条区域），背景才能真正沉浸。
                    // 不要 fillMaxSize：在 Column 里会按父级全高测量，叠在分段控件下溢出，底部 inset 对不齐。
                    .weight(1f)
                    .fillMaxWidth()
                    // 仅 ime 在 scroll 前消费：键盘弹出时缩视口，焦点框 bringIntoView 才能顶上来。
                    // navigationBars 放 scroll 后（与设置页一致）：内容尾部让位，视口仍铺满手势条区域 → 小白条沉浸。
                    // 若把 ime∪nav 都放 scroll 前，无键盘时视口被抬高，底部会留出一条不沉浸的空白带。
                    .windowInsetsPadding(WindowInsets.ime)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (tab == 0 && provider.isMolaGptApi) {
                    MolaAccountConfig(
                        provider = provider,
                        account = account,
                        connecting = molaConnecting == provider.id,
                        onConnect = { viewModel.connectMolaApi(provider.id) },
                        onOpenSupport = onOpenSupport,
                        onOpenApiKeys = onOpenApiKeys,
                        onSave = viewModel::saveByokProvider,
                        onDelete = { showDeleteDialog = true },
                    )
                } else if (tab == 0) {
                    ConfigSection(
                        provider = provider,
                        showPurpose = showPurpose,
                        onSave = viewModel::saveByokProvider,
                        onDraftChanged = { saveDraftRef.value = it },
                        onTest = { current ->
                            // 测试连接：先落库草稿，再用最新配置拉取模型验证连通性，不重复落库。
                            scope.launch {
                                fetching = true
                                val probe = current
                                val result = runCatching { viewModel.fetchByokModels(probe) }
                                fetching = false
                                result.onSuccess { models ->
                                    snackbar.showSnackbar(
                                        if (models.isEmpty()) "连接成功，但未返回可用模型"
                                        else "连接成功，发现 ${models.size} 个模型",
                                    )
                                }.onFailure { e ->
                                    snackbar.showSnackbar("连接失败：${e.message ?: "未知错误"}")
                                }
                            }
                        },
                        onDelete = { showDeleteDialog = true },
                    )
                } else {
                    ModelsSection(
                        provider = provider,
                        fetching = fetching,
                        selecting = selectingModels,
                        selectedIds = selectedModelIds,
                        onSelectingChange = { selectingModels = it },
                        onSelectedIdsChange = { selectedModelIds = it },
                        onAutoFetch = {
                            scope.launch {
                                // 切到模型页前若有未保存的配置草稿（用途改动等），先落库再检测。
                                val probe = persistDraft()
                                fetching = true
                                val result = runCatching { viewModel.fetchByokModels(probe!!) }
                                fetching = false
                                result.onSuccess { models ->
                                    if (models.isEmpty()) {
                                        snackbar.showSnackbar("未获取到可用模型")
                                    } else {
                                        fetchResult = models
                                    }
                                }.onFailure { e ->
                                    snackbar.showSnackbar("获取失败：${e.message ?: "未知错误"}")
                                }
                            }
                        },
                        onAddModel = { editingModel = ModelDraft() },
                        onEditModel = { editingModel = ModelDraft.from(it, provider.baseUrl) },
                    )
                }
                Box(Modifier.padding(bottom = 16.dp))
            }
        }
    }

    if (showDeleteDialog && provider != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("删除服务") },
            text = { Text("确定删除「${provider.name}」？该服务下的所有模型与密钥将一并移除。") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    viewModel.deleteByokProvider(provider.id)
                    onBack()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showDeleteDialog = false }) { Text("取消") } },
        )
    }

    if (showBatchDeleteConfirm && provider != null) {
        val count = selectedModelIds.size
        val total = provider.models.size
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text(if (count == total) "删除全部模型" else "删除已选模型") },
            text = {
                Text(
                    if (count == total) "确定删除该服务下全部 $count 个模型？此操作不可撤销。"
                    else "确定删除已选的 $count 个模型？此操作不可撤销。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ids = selectedModelIds
                        showBatchDeleteConfirm = false
                        val base = saveDraftRef.value ?: provider
                        viewModel.deleteByokModels(base.id, ids)
                        saveDraftRef.value = null
                        selectingModels = false
                        selectedModelIds = emptySet()
                        scope.launch {
                            snackbar.showSnackbar(
                                if (ids.size == 1) "已删除 1 个模型"
                                else "已删除 ${ids.size} 个模型",
                            )
                        }
                    },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("取消") }
            },
        )
    }

    val draft = editingModel
    if (draft != null && provider != null) {
        val base = saveDraftRef.value ?: provider
        val isImageProvider = base.purpose == com.molagpt.app.core.model.ByokPurpose.IMAGE
        ModelEditSheet(
            draft = draft,
            provider = base,
            isImageProvider = isImageProvider,
            providerBaseUrl = base.baseUrl,
            providerType = base.type,
            imageFormatProvider = base.takeIf { isImageProvider && it.type == ByokProviderType.OPENAI_COMPAT },
            onFetchPrices = viewModel::fetchModelPriceCandidates,
            onDismiss = { editingModel = null },
            onSave = { saved ->
                val target = saveDraftRef.value ?: provider
                val model = saved.toModel(target)
                viewModel.saveByokModel(target.id, model)
                saveDraftRef.value = null
                editingModel = null
            },
            onDelete = if (draft.isExisting) {
                {
                    val target = saveDraftRef.value ?: provider
                    viewModel.deleteByokModels(target.id, setOf(draft.modelId))
                    saveDraftRef.value = null
                    editingModel = null
                }
            } else null,
        )
    }

    // 自动获取后的选择 sheet：用户勾选要添加的模型，确认后落库。
    val fetched = fetchResult
    if (fetched != null && provider != null) {
        val base = saveDraftRef.value ?: provider
        ModelFetchSheet(
            models = fetched,
            existingIds = base.models.map { it.id }.toSet(),
            isImageProvider = base.purpose == com.molagpt.app.core.model.ByokPurpose.IMAGE,
            providerBaseUrl = base.baseUrl,
            onFetchPrices = viewModel::fetchModelPriceCandidates,
            onDismiss = { fetchResult = null },
            onAdd = { selected ->
                viewModel.addByokModels(base, selected)
                saveDraftRef.value = null
                fetchResult = null
            },
        )
    }
}

/**
 * 用 MolaGPT 账号接入的服务：账号提供地址和密钥，这里只显示账号与连接状态（与桌面端「MolaGPT 账号」一致）。
 * 不放退出或切换账号——MolaGPT 账号是整个应用的登录。
 */
@Composable
private fun MolaAccountConfig(
    provider: ByokProvider,
    account: com.molagpt.app.core.model.AccountStatus?,
    connecting: Boolean,
    onConnect: () -> Unit,
    onOpenSupport: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onSave: (ByokProvider) -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember(provider.id) { mutableStateOf(provider.name) }
    val key = provider.apiKey.orEmpty()
    val signedIn = account?.loggedIn == true
    val state = account?.apiAccessState
    val user = account?.username ?: "MolaGPT 账号"
    val tier = account?.membership?.takeIf { it.isMember }?.tierLabel
        ?: if (account?.isDonor == true) "支持者" else "普通账户"

    var primary: Pair<String, () -> Unit>? = null
    var reconnect = false
    val (title, detail) = when {
        connecting -> "正在连接…" to "正在从账号取回 API 密钥和可用模型。"
        !signedIn -> "未登录" to "登录 MolaGPT 账号后，可以用账户额度接入 API。"
        state == "ineligible" -> {
            primary = "了解支持方案" to onOpenSupport
            "$user · $tier" to "API 目前向支持者开放。成为支持者后，可以用账户额度在这里和其他应用里调用模型。"
        }
        state == "restricted" -> "$user · API 受限" to "账户当前存在使用限制，暂时无法接入 API。"
        key.startsWith("mola-sk-") -> {
            reconnect = true
            "已连接 · $user" to "密钥 ${key.take(12)}… · ${provider.models.size} 个模型"
        }
        state == "enabled" -> {
            primary = "连接" to onConnect
            "$user · $tier" to "使用账户额度调用 MolaGPT API 的模型，密钥由账号自动生成。"
        }
        else -> user to "正在读取账号的 API 权限…"
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text("显示名称") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("MolaGPT 账号", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val action = primary
                if (connecting || action != null || reconnect) {
                    Row(modifier = Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        when {
                            connecting -> Button(onClick = {}, enabled = false) { Text("连接中…") }
                            action != null -> Button(onClick = action.second) { Text(action.first) }
                            else -> OutlinedButton(onClick = onConnect) { Text("重新获取") }
                        }
                    }
                }
            }
        }
        if (signedIn && state != "ineligible") {
            TextButton(onClick = onOpenApiKeys) { Text("管理 API") }
        }
        Button(
            onClick = { onSave(provider.copy(name = name.trim().ifBlank { "MolaGPT API" })) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("保存") }
        OutlinedButton(
            onClick = onDelete,
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
        ) {
            Text("删除此服务", color = MaterialTheme.colorScheme.error)
        }
    }
}

private val KnownGeminiImagePaths = setOf("models/{model}:generateContent", "v1beta/models/{model}:generateContent")

private fun defaultChatPathFor(type: ByokProviderType): String = when (type) {
    ByokProviderType.OPENAI_COMPAT -> "v1/chat/completions"
    ByokProviderType.OPENAI_RESPONSE -> "v1/responses"
    ByokProviderType.ANTHROPIC -> "v1/messages"
    ByokProviderType.GEMINI -> "models/{model}:streamGenerateContent"
}

/** 地址预览的拼接规则与网络层 ByokProvider.endpoint() 一致：base 去尾斜杠 + "/" + path 去首斜杠。 */
private fun joinEndpoint(baseUrl: String, path: String, fallback: String): String =
    baseUrl.trim().trimEnd('/') + "/" + path.trim().ifBlank { fallback }.trimStart('/')

@Composable
private fun EndpointPreview(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
private fun ConfigSection(
    provider: ByokProvider,
    showPurpose: Boolean,
    onSave: (ByokProvider) -> Unit,
    onDraftChanged: (ByokProvider) -> Unit,
    onTest: (ByokProvider) -> Unit,
    onDelete: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var name by remember(provider.id) { mutableStateOf(provider.name) }
    var type by remember(provider.id) { mutableStateOf(provider.type) }
    var purpose by remember(provider.id) { mutableStateOf(provider.purpose) }
    var imageFormat by remember(provider.id) { mutableStateOf(provider.imageFormat) }
    var baseUrl by remember(provider.id) { mutableStateOf(provider.baseUrl) }
    var httpsEnabled by remember(provider.id) { mutableStateOf(!provider.baseUrl.startsWith("http://", ignoreCase = true)) }
    var apiKey by remember(provider.id) { mutableStateOf(provider.apiKey.orEmpty()) }
    var chatPath by remember(provider.id) { mutableStateOf(provider.chatPath) }
    var modelsPath by remember(provider.id) { mutableStateOf(provider.modelsPath) }
    var imagePath by remember(provider.id) {
        mutableStateOf(
            if (provider.type == ByokProviderType.OPENAI_COMPAT && provider.isOpenRouter && provider.imagePath.trim() in setOf("", "v1/images/generations")) "v1/images"
            else provider.imagePath,
        )
    }
    var imageEditPath by remember(provider.id) { mutableStateOf(provider.imageEditPath) }
    var keyVisible by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var customHeaders by remember(provider.id) { mutableStateOf(provider.customHeaders) }
    val keyUrl = when (baseUrl.trim().trimEnd('/').lowercase()) {
        "https://api.deepseek.com" -> "https://platform.deepseek.com/api_keys"
        "https://openrouter.ai/api" -> "https://openrouter.ai/"
        "https://api.moonshot.cn" -> "https://platform.kimi.com/console/api-keys"
        "https://dashscope.aliyuncs.com/compatible-mode" -> "https://bailian.console.aliyun.com/cn-beijing/model/settings/api-key"
        "https://open.bigmodel.cn/api/paas" -> "https://www.bigmodel.cn/apikey/platform"
        "https://api.siliconflow.cn" -> "https://cloud.siliconflow.cn/account/ak"
        "https://ark.cn-beijing.volces.com/api" -> "https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey"
        "https://api.x.ai" -> "https://console.x.ai/"
        else -> null
    }

    val isImage = purpose == com.molagpt.app.core.model.ByokPurpose.IMAGE
    val typeSupportsImage = type == com.molagpt.app.core.model.ByokProviderType.OPENAI_COMPAT ||
        type == com.molagpt.app.core.model.ByokProviderType.GEMINI
    val isOpenRouter = type == ByokProviderType.OPENAI_COMPAT && provider.copy(baseUrl = baseUrl).isOpenRouter
    val defaultImagePath = when {
        type == ByokProviderType.GEMINI -> defaultGeminiImagePath(baseUrl)
        isOpenRouter -> "v1/images"
        else -> "v1/images/generations"
    }
    val hasImageEditPath = type == ByokProviderType.OPENAI_COMPAT && !isOpenRouter

    fun current(): ByokProvider = provider.copy(
        name = name.trim().ifBlank { "未命名服务" },
        type = type,
        baseUrl = baseUrl.trim(),
        apiKey = apiKey,
        chatPath = chatPath.trim(),
        modelsPath = modelsPath.trim(),
        imagePath = imagePath.trim(),
        purpose = purpose,
        imageFormat = imageFormat,
        imageEditPath = imageEditPath.trim(),
        customHeaders = customHeaders.filter { it.name.isNotBlank() },
    )

    fun reportDraft() = onDraftChanged(current())

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("服务类型", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ByokProviderType.entries.filter { showPurpose || it == ByokProviderType.OPENAI_COMPAT || it == ByokProviderType.GEMINI }.forEach { t ->
                SelectPill(label = protocolLabel(t), selected = type == t, onClick = {
                    type = t
                    val openRouter = t == ByokProviderType.OPENAI_COMPAT && provider.copy(baseUrl = baseUrl).isOpenRouter
                    if (t == ByokProviderType.GEMINI) imageFormat = ByokImageFormat.OPENAI_CHAT_IMAGE
                    // 切到不支持图像的服务类型（Response/Anthropic）时，若当前用途是图像则回落到对话。
                    val imgOk = t == com.molagpt.app.core.model.ByokProviderType.OPENAI_COMPAT ||
                        t == com.molagpt.app.core.model.ByokProviderType.GEMINI
                    if (!imgOk && purpose == com.molagpt.app.core.model.ByokPurpose.IMAGE) {
                        purpose = com.molagpt.app.core.model.ByokPurpose.CHAT
                    }
                    // 协议切换时，若对话/模型路径仍是某个已知默认值（或空），重填为新协议的默认路径；
                    // 用户自定义过的路径保留。与 Desktop ProviderTypeChanged 的已知默认值守卫一致。
                    val knownChatPaths = setOf(
                        "v1/chat/completions", "v1/responses", "v1/messages",
                        "models/{model}:streamGenerateContent", "models/{model}:generateContent",
                    )
                    if (chatPath.isBlank() || chatPath.trim() in knownChatPaths) {
                        chatPath = defaultChatPathFor(t)
                    }
                    val knownModelsPaths = setOf("v1/models", "models", "v1/images/models")
                    if (modelsPath.isBlank() || modelsPath.trim() in knownModelsPaths) {
                        modelsPath = when {
                            t == ByokProviderType.GEMINI -> "models"
                            isImage && openRouter -> "v1/images/models"
                            else -> "v1/models"
                        }
                    }
                    if (imagePath.isBlank() || imagePath.trim() in setOf("v1/images/generations", "v1/images") + KnownGeminiImagePaths) {
                        imagePath = when {
                            t == ByokProviderType.GEMINI -> defaultGeminiImagePath(baseUrl)
                            openRouter -> "v1/images"
                            else -> "v1/images/generations"
                        }
                    }
                    reportDraft()
                })
            }
        }
        if (showPurpose) {
            Text("用途", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                com.molagpt.app.core.model.ByokPurpose.entries.forEach { p ->
                    val allowed = p == com.molagpt.app.core.model.ByokPurpose.CHAT || typeSupportsImage
                    SelectPill(
                        label = if (p == com.molagpt.app.core.model.ByokPurpose.CHAT) "聊天" else "图像生成",
                        selected = purpose == p,
                        enabled = allowed,
                        onClick = {
                            purpose = p
                            if (type == ByokProviderType.GEMINI) imageFormat = ByokImageFormat.OPENAI_CHAT_IMAGE
                            reportDraft()
                        },
                    )
                }
            }
        }
        if (isImage && type == ByokProviderType.OPENAI_COMPAT) {
            Text("默认接口", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                com.molagpt.app.core.model.ByokImageFormat.entries.forEach { f ->
                    SelectPill(
                        label = imageFormatLabel(f),
                        selected = imageFormat == f,
                        onClick = {
                            imageFormat = f
                            reportDraft()
                        },
                    )
                }
            }
            Text(imageFormatDescription(imageFormat), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isImage && type == ByokProviderType.GEMINI) {
            Text("接口", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                imageFormatLabel(ByokImageFormat.OPENAI_CHAT_IMAGE) + "：" + imageFormatDescription(ByokImageFormat.OPENAI_CHAT_IMAGE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = name, onValueChange = { name = it; reportDraft() },
            label = { Text("显示名称") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        ToggleRow(label = "使用 HTTPS 传输", checked = httpsEnabled, onChange = { enabled ->
            httpsEnabled = enabled
            baseUrl = when {
                baseUrl.startsWith("https://", ignoreCase = true) ->
                    (if (enabled) "https://" else "http://") + baseUrl.substring(8)
                baseUrl.startsWith("http://", ignoreCase = true) ->
                    (if (enabled) "https://" else "http://") + baseUrl.substring(7)
                else -> baseUrl
            }
            reportDraft()
        })
        OutlinedTextField(
            value = baseUrl, onValueChange = {
                if (type == ByokProviderType.OPENAI_COMPAT) {
                    val openRouter = provider.copy(baseUrl = it).isOpenRouter
                    if (openRouter && imagePath.trim() in setOf("", "v1/images/generations")) imagePath = "v1/images"
                    else if (isOpenRouter && !openRouter && imagePath.trim() == "v1/images") imagePath = "v1/images/generations"
                }
                if (type == ByokProviderType.GEMINI && (imagePath.isBlank() || imagePath.trim() in KnownGeminiImagePaths)) {
                    imagePath = defaultGeminiImagePath(it)
                }
                baseUrl = it
                if (it.startsWith("http://", ignoreCase = true)) httpsEnabled = false
                if (it.startsWith("https://", ignoreCase = true)) httpsEnabled = true
                reportDraft()
            },
            label = { Text("API 地址 (Base URL)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        // 请求路径与拼接结果放在主区域：base + path 拼出来是什么，配置时就能看见。
        val useImagePath = isImage && (type == ByokProviderType.GEMINI || imageFormat == ByokImageFormat.OPENAI_IMAGES)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (useImagePath) {
                OutlinedTextField(
                    value = imagePath, onValueChange = { imagePath = it; reportDraft() },
                    label = { Text(if (type == ByokProviderType.GEMINI) "对话接口路径" else "图像生成路径") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hasImageEditPath) {
                    OutlinedTextField(
                        value = imageEditPath, onValueChange = { imageEditPath = it; reportDraft() },
                        label = { Text("图像编辑路径") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                OutlinedTextField(
                    value = chatPath, onValueChange = { chatPath = it; reportDraft() },
                    label = { Text(if (isImage) "对话接口路径" else "对话路径") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (baseUrl.isNotBlank()) {
                when {
                    !isImage -> EndpointPreview(
                        "实际请求地址：" + joinEndpoint(baseUrl, chatPath, defaultChatPathFor(type)),
                    )
                    !useImagePath -> EndpointPreview(
                        "生成 / 编辑地址：" + joinEndpoint(baseUrl, chatPath, "v1/chat/completions"),
                    )
                    !hasImageEditPath -> EndpointPreview(
                        "生成 / 编辑地址：" + joinEndpoint(baseUrl, imagePath, defaultImagePath),
                    )
                    else -> {
                        EndpointPreview("生成地址：" + joinEndpoint(baseUrl, imagePath, defaultImagePath))
                        EndpointPreview("编辑地址：" + joinEndpoint(baseUrl, imageEditPath, "v1/images/edits"))
                    }
                }
            }
        }
        OutlinedTextField(
            value = apiKey, onValueChange = { apiKey = it; reportDraft() },
            label = { Text("API 密钥") }, singleLine = true,
            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { keyVisible = !keyVisible }) {
                    Text(if (keyVisible) "隐藏" else "显示")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (keyUrl != null) {
            TextButton(
                onClick = { uriHandler.openUri(keyUrl) },
                modifier = Modifier.align(Alignment.End),
            ) { Text("获取 API Key") }
        }

        TextButton(onClick = { showAdvanced = !showAdvanced }) {
            Text(if (showAdvanced) "收起高级设置" else "展开高级设置")
        }
        if (showAdvanced) {
            // 单独改了接口的模型用另一组路径。
            if (isImage && type == ByokProviderType.OPENAI_COMPAT) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (useImagePath) {
                        OutlinedTextField(
                            value = chatPath, onValueChange = { chatPath = it; reportDraft() },
                            label = { Text("对话接口路径") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (baseUrl.isNotBlank()) {
                            EndpointPreview("对话接口地址：" + joinEndpoint(baseUrl, chatPath, "v1/chat/completions"))
                        }
                    } else {
                        OutlinedTextField(
                            value = imagePath, onValueChange = { imagePath = it; reportDraft() },
                            label = { Text("图像生成路径") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (hasImageEditPath) {
                            OutlinedTextField(
                                value = imageEditPath, onValueChange = { imageEditPath = it; reportDraft() },
                                label = { Text("图像编辑路径") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (baseUrl.isNotBlank()) {
                            EndpointPreview((if (isOpenRouter) "生成 / 编辑地址：" else "生成地址：") + joinEndpoint(baseUrl, imagePath, defaultImagePath))
                            if (hasImageEditPath) EndpointPreview("编辑地址：" + joinEndpoint(baseUrl, imageEditPath, "v1/images/edits"))
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (isImage && isOpenRouter) {
                    Text("模型列表地址", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    EndpointPreview(joinEndpoint(baseUrl, "v1/images/models", "v1/images/models"))
                    EndpointPreview(joinEndpoint(baseUrl, "v1/models?output_modalities=image", "v1/models?output_modalities=image"))
                } else {
                    OutlinedTextField(
                        value = modelsPath, onValueChange = { modelsPath = it; reportDraft() },
                        label = { Text("模型列表路径") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (baseUrl.isNotBlank()) {
                        EndpointPreview(
                            "自动获取地址：" + joinEndpoint(
                                baseUrl,
                                modelsPath,
                                if (type == ByokProviderType.GEMINI) "models" else "v1/models",
                            ),
                        )
                    }
                }
            }

            Text("自定义请求头", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "附加到该服务的全部请求。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            customHeaders.forEachIndexed { index, header ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = header.name,
                        onValueChange = { v ->
                            customHeaders = customHeaders.toMutableList().also { it[index] = header.copy(name = v) }
                            reportDraft()
                        },
                        label = { Text("名称") }, singleLine = true, modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = header.value,
                        onValueChange = { v ->
                            customHeaders = customHeaders.toMutableList().also { it[index] = header.copy(value = v) }
                            reportDraft()
                        },
                        label = { Text("值") }, singleLine = true, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        customHeaders = customHeaders.toMutableList().also { it.removeAt(index) }
                        reportDraft()
                    }) { Text("删除") }
                }
            }
            TextButton(onClick = {
                customHeaders = customHeaders + com.molagpt.app.core.model.CustomHeader()
                reportDraft()
            }) { Text("+ 添加请求头") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { onTest(current()) }, modifier = Modifier.weight(1f)) {
                Text("测试连接")
            }
            Button(onClick = { onSave(current()) }, modifier = Modifier.weight(1f)) {
                Text("保存")
            }
        }
        OutlinedButton(
            onClick = onDelete,
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
        ) {
            Text("删除此服务", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun ModelsSection(
    provider: ByokProvider,
    fetching: Boolean,
    selecting: Boolean,
    selectedIds: Set<String>,
    onSelectingChange: (Boolean) -> Unit,
    onSelectedIdsChange: (Set<String>) -> Unit,
    onAutoFetch: () -> Unit,
    onAddModel: () -> Unit,
    onEditModel: (ProviderModel) -> Unit,
) {
    val modelIds = remember(provider.models) { provider.models.map { it.id }.toSet() }
    // 列表变化时清掉已不存在的勾选；删空后退出选择模式。
    LaunchedEffect(modelIds, selecting) {
        val pruned = selectedIds.intersect(modelIds)
        if (pruned != selectedIds) onSelectedIdsChange(pruned)
        if (modelIds.isEmpty() && selecting) onSelectingChange(false)
    }
    val allSelected = modelIds.isNotEmpty() && modelIds.all { it in selectedIds }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!selecting) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onAutoFetch, enabled = !fetching, modifier = Modifier.weight(1f)) {
                    Text(if (fetching) "获取中…" else "自动获取")
                }
                OutlinedButton(onClick = onAddModel, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text("手动添加")
                }
            }
        }
        if (provider.models.isEmpty()) {
            Text(
                "还没有模型，点击「自动获取」或「手动添加」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (selecting) "已选 ${selectedIds.size} · 共 ${provider.models.size}"
                    else "已添加 ${provider.models.size} 个",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (selecting) {
                        TextButton(
                            onClick = {
                                onSelectedIdsChange(if (allSelected) emptySet() else modelIds)
                            },
                        ) {
                            Text(if (allSelected) "取消全选" else "全选")
                        }
                        TextButton(
                            onClick = {
                                onSelectingChange(false)
                                onSelectedIdsChange(emptySet())
                            },
                        ) { Text("取消") }
                    } else {
                        TextButton(onClick = { onSelectingChange(true) }) { Text("选择") }
                    }
                }
            }
            provider.models.forEach { model ->
                ModelCard(
                    model = model,
                    selectionMode = selecting,
                    selected = model.id in selectedIds,
                    onClick = {
                        if (selecting) {
                            onSelectedIdsChange(
                                if (model.id in selectedIds) selectedIds - model.id
                                else selectedIds + model.id,
                            )
                        } else {
                            onEditModel(model)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ModelCard(
    model: ProviderModel,
    onClick: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(15.dp),
        color = if (selectionMode && selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
        },
        border = BorderStroke(
            1.dp,
            if (selectionMode && selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(model.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    model.id,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
                val tags = buildList {
                    if (model.supportsThinking || model.supportsReasoningEffort) add("推理")
                    if (model.supportsToolCalling) add("工具")
                    if (model.supportsVision) add("视觉")
                    if (model.supportsImageGeneration) add("图像")
                    if (model.supportsImageEdit) add("图像编辑")
                    model.imageFormat?.let { add(imageFormatLabel(it)) }
                }
                if (tags.isNotEmpty()) {
                    Row(
                        modifier = Modifier.padding(top = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        tags.forEach { AbilityTag(it) }
                    }
                }
            }
            if (selectionMode) {
                // onCheckedChange = null：勾选交互统一由整行 clickable 处理，避免 Checkbox 再触发一次导致连点抵消。
                Checkbox(checked = selected, onCheckedChange = null)
            } else {
                ForwardChevron()
            }
        }
    }
}

@Composable
private fun AbilityTag(label: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ModelEditSheet(
    draft: ModelDraft,
    provider: ByokProvider,
    onDismiss: () -> Unit,
    onSave: (ModelDraft) -> Unit,
    onDelete: (() -> Unit)?,
    isImageProvider: Boolean = false,
    providerBaseUrl: String = "",
    providerType: ByokProviderType,
    /** 图像服务的模型可以单独选接口。 */
    imageFormatProvider: ByokProvider? = null,
    onFetchPrices: suspend (Collection<String>) -> Map<String, List<ModelsDevPrice>>,
) {
    val scope = rememberCoroutineScope()
    var modelId by remember { mutableStateOf(draft.modelId) }
    var displayName by remember { mutableStateOf(draft.displayName) }
    var isImage by remember { mutableStateOf(if (isImageProvider) true else draft.isImage) }
    var imageEdit by remember { mutableStateOf(draft.imageEdit) }
    // null 表示跟随服务；新建模型时按模型 ID 推断，直到用户手动选择。
    var imageFormat by remember { mutableStateOf(draft.imageFormat) }
    var imageFormatPicked by remember { mutableStateOf(draft.isExisting) }
    val modelImageFormat = if (imageFormatPicked) imageFormat
        else imageFormatProvider?.let { inferByokImageFormat(it, modelId.trim()) }
    val effectiveImageFormat = modelImageFormat ?: imageFormatProvider?.imageFormat
    var vision by remember { mutableStateOf(draft.vision) }
    var thinking by remember { mutableStateOf(draft.thinking) }
    var thinkingKind by remember { mutableStateOf(draft.thinkingKind) }
    var alwaysOn by remember { mutableStateOf(draft.alwaysOn) }
    var detectSource by remember { mutableStateOf(draft.detectSource) }
    var manualOverride by remember { mutableStateOf(draft.manualOverride) }
    var offIneffective by remember { mutableStateOf(draft.offIneffective) }
    var manualOpen by remember {
        mutableStateOf(draft.manualOverride || !ThinkingKinds.isHighConfidence(draft.detectSource))
    }
    var effortLevels by remember {
        mutableStateOf(
            draft.effortLevels.ifEmpty {
                ThinkingKinds.resolveEffortLevels(ThinkingConfig(kind = draft.thinkingKind), providerBaseUrl)
            },
        )
    }
    var defaultEffort by remember {
        mutableStateOf(
            draft.defaultEffort.ifBlank {
                ThinkingKinds.resolveDefaultEffort(
                    ThinkingConfig(kind = draft.thinkingKind, effortLevels = effortLevels),
                    providerBaseUrl,
                )
            },
        )
    }
    var customEffortInput by remember { mutableStateOf("") }
    var tools by remember { mutableStateOf(draft.tools) }
    var customBody by remember { mutableStateOf(draft.customBody) }
    var showBodyPresets by remember { mutableStateOf(false) }
    val bodyPresets = remember(providerType, isImageProvider) {
        if (isImageProvider) emptyList() else when (providerType) {
            ByokProviderType.OPENAI_COMPAT -> listOf(
                "temperature" to "0.7", "top_p" to "0.9", "frequency_penalty" to "0",
                "presence_penalty" to "0", "seed" to "42",
            )
            ByokProviderType.ANTHROPIC -> listOf("temperature" to "0.7", "top_p" to "0.9", "top_k" to "40")
            ByokProviderType.OPENAI_RESPONSE -> listOf("max_output_tokens" to "4096")
            ByokProviderType.GEMINI -> emptyList()
        }
    }
    var contextWindowText by remember { mutableStateOf(draft.contextWindow?.toString().orEmpty()) }
    var pricing by remember { mutableStateOf(draft.pricing) }
    var priceCandidates by remember { mutableStateOf<List<ModelsDevPrice>?>(null) }
    var fetchingPrice by remember { mutableStateOf(false) }
    var priceStatus by remember { mutableStateOf<String?>(null) }
    var customPrice by remember { mutableStateOf(false) }
    var inputPrice by remember { mutableStateOf(draft.pricing?.input?.let(::formatPrice).orEmpty()) }
    var outputPrice by remember { mutableStateOf(draft.pricing?.output?.let(::formatPrice).orEmpty()) }
    var cacheReadPrice by remember { mutableStateOf(draft.pricing?.cacheRead?.let(::formatPrice).orEmpty()) }
    var cacheWritePrice by remember { mutableStateOf(draft.pricing?.cacheWrite?.let(::formatPrice).orEmpty()) }
    val customPriceValid = !customPrice || (
        inputPrice.isNotBlank() && outputPrice.isNotBlank() &&
            listOf(inputPrice, outputPrice, cacheReadPrice, cacheWritePrice).all {
                it.isBlank() || it.toDoubleOrNull()?.let { value -> value.isFinite() && value >= 0 } == true
            }
        )

    var detectedThinking by remember { mutableStateOf(draft.detectedThinking) }

    fun markThinkingOverride() {
        manualOverride = true
        detectSource = ThinkingDetectSource.OVERRIDE
    }

    fun applyAutoDetect() {
        val auto = provider.detectThinkingConfig(modelId.trim())
        detectedThinking = auto
        thinkingKind = auto.kind
        alwaysOn = auto.alwaysOn
        detectSource = auto.detectSource
        manualOverride = false
        // 重新识别等于放弃旧结论，观测标记一并清掉，让它有机会再试一次关闭。
        offIneffective = false
        effortLevels = auto.effortLevels
        defaultEffort = auto.defaultEffort
        thinking = auto.kind != ThinkingParamKind.NONE
        manualOpen = !ThinkingKinds.isHighConfidence(auto.detectSource)
    }

    fun applyBehavior(behavior: ThinkingBehavior) {
        if (behavior == ThinkingBehavior.NONE) {
            thinkingKind = ThinkingParamKind.NONE
            alwaysOn = false
            effortLevels = emptyList()
            defaultEffort = ""
            manualOverride = true
            detectSource = ThinkingDetectSource.OVERRIDE
            return
        }
        val kind = ThinkingKinds.kindForBehavior(behavior, preferred = thinkingKind)
        val defaults = provider.defaultThinkingConfigFor(modelId.trim(), kind)
        thinkingKind = defaults.kind
        alwaysOn = defaults.alwaysOn
        detectSource = ThinkingDetectSource.OVERRIDE
        manualOverride = true
        effortLevels = defaults.effortLevels
        defaultEffort = defaults.defaultEffort
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        contentWindowInsets = { WindowInsets(0) },
    ) {
        // 键盘弹着时返回先收键盘，不关弹层（丢输入内容）。
        ImeDismissBackHandler()
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (draft.isExisting) "编辑模型" else "添加模型", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = modelId, onValueChange = { modelId = it },
                label = { Text("模型 ID") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                enabled = !draft.isExisting,
            )
            OutlinedTextField(
                value = displayName, onValueChange = { displayName = it },
                label = { Text("显示名称") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!isImageProvider) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("价格", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            val opening = !customPrice
                            customPrice = opening
                            if (opening) {
                                inputPrice = pricing?.input?.let(::formatPrice).orEmpty()
                                outputPrice = pricing?.output?.let(::formatPrice).orEmpty()
                                cacheReadPrice = pricing?.cacheRead?.let(::formatPrice).orEmpty()
                                cacheWritePrice = pricing?.cacheWrite?.let(::formatPrice).orEmpty()
                                priceStatus = null
                            }
                        },
                    ) { Text(if (customPrice) "收起自定义" else "自定义") }
                    OutlinedButton(
                        onClick = {
                            val id = modelId.trim()
                            scope.launch {
                                fetchingPrice = true
                                priceStatus = null
                                runCatching { onFetchPrices(listOf(id))[id].orEmpty() }
                                    .onSuccess { candidates ->
                                        priceCandidates = candidates
                                        val preferred = preferredPrice(candidates, providerBaseUrl, pricing)
                                        if (preferred != null) {
                                            pricing = preferred.pricing.copy(source = "models.dev:${preferred.providerKey}")
                                            customPrice = false
                                        }
                                        priceStatus = if (candidates.isEmpty()) "未找到价格" else null
                                    }
                                    .onFailure { priceStatus = "获取失败：${it.message ?: "未知错误"}" }
                                fetchingPrice = false
                            }
                        },
                        enabled = modelId.isNotBlank() && !fetchingPrice,
                    ) { Text(if (fetchingPrice) "获取中…" else "获取价格") }
                }
                priceCandidates?.takeIf { !customPrice && it.isNotEmpty() }?.let { candidates ->
                    PriceSourcePicker(
                        candidates = candidates,
                        pricing = pricing,
                        onSelect = { selected ->
                            pricing = selected.pricing.copy(source = "models.dev:${selected.providerKey}")
                            customPrice = false
                        },
                        onClear = { pricing = null },
                    )
                }
                if (customPrice) {
                    PriceFields(
                        input = inputPrice,
                        output = outputPrice,
                        cacheRead = cacheReadPrice,
                        cacheWrite = cacheWritePrice,
                        onInputChange = { inputPrice = it },
                        onOutputChange = { outputPrice = it },
                        onCacheReadChange = { cacheReadPrice = it },
                        onCacheWriteChange = { cacheWritePrice = it },
                    )
                    if (!customPriceValid) {
                        Text("输入和输出需同时填写，价格必须为非负数。", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                } else if (pricing != null && priceCandidates.isNullOrEmpty()) {
                    PricingSummary(pricing = pricing!!) { pricing = null }
                }
                priceStatus?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (imageFormatProvider != null && effectiveImageFormat != null) {
                Text("接口", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SelectPill("跟随服务", selected = modelImageFormat == null, onClick = {
                        imageFormat = null
                        imageFormatPicked = true
                    })
                    ByokImageFormat.entries.forEach { f ->
                        SelectPill(imageFormatLabel(f), selected = modelImageFormat == f, onClick = {
                            imageFormat = f
                            imageFormatPicked = true
                        })
                    }
                }
                Text(
                    (if (modelImageFormat == null) "${imageFormatLabel(effectiveImageFormat)}：" else "") + imageFormatDescription(effectiveImageFormat),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isImageProvider) {
                Text("图像能力", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectPill("支持编辑", selected = imageEdit, onClick = { imageEdit = !imageEdit })
                }
                Text(
                    "开启后可在工作台中以图片为底图编辑。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text("能力", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SelectPill("推理", selected = thinking, onClick = {
                        thinking = !thinking
                        if (thinking && thinkingKind == ThinkingParamKind.NONE) {
                            applyAutoDetect()
                        } else if (!thinking) {
                            manualOverride = true
                            detectSource = ThinkingDetectSource.OVERRIDE
                        }
                    })
                    SelectPill("工具", selected = tools, onClick = { tools = !tools })
                    SelectPill("视觉", selected = vision, onClick = { vision = !vision })
                }
                if (thinking) {
                    Text("推理方式", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val effectiveKind = ThinkingKinds.wireKind(thinkingKind, providerBaseUrl)
                    val behavior = ThinkingKinds.behaviorOf(effectiveKind)
                    val highConf = ThinkingKinds.isHighConfidence(detectSource) || manualOverride
                    ThinkingDetectCard(
                        behaviorLabel = ThinkingKinds.behaviorLabel(behavior),
                        source = if (manualOverride) ThinkingDetectSource.OVERRIDE else detectSource,
                        highConfidence = highConf,
                        aggregating = ThinkingKinds.isAggregatingGateway(providerBaseUrl),
                        nativeBudget = ThinkingKinds.isBudgetKind(thinkingKind),
                        onRestoreAuto = { applyAutoDetect() },
                    )
                    TextButton(onClick = { manualOpen = !manualOpen }) {
                        Text(
                            if (manualOpen) "收起手动指定" else "手动指定（高级）",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    AnimatedVisibility(
                        visible = manualOpen,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            BehaviorOption(
                                title = "自动（推荐）",
                                subtitle = "按服务商能力与模型识别",
                                selected = !manualOverride,
                                onClick = { applyAutoDetect() },
                            )
                            BehaviorOption(
                                title = "强度档位",
                                subtitle = "低 / 中 / 高，常出现于 OpenAI 及其兼容 API",
                                selected = manualOverride && behavior == ThinkingBehavior.EFFORT,
                                onClick = { applyBehavior(ThinkingBehavior.EFFORT) },
                            )
                            BehaviorOption(
                                title = "思考预算",
                                subtitle = "按档位分配固定思考 token budget，常出现于 Qwen API",
                                selected = manualOverride && behavior == ThinkingBehavior.BUDGET,
                                onClick = { applyBehavior(ThinkingBehavior.BUDGET) },
                            )
                            BehaviorOption(
                                title = "仅开关",
                                subtitle = "只支持开 / 关，无强度档位",
                                selected = manualOverride && behavior == ThinkingBehavior.TOGGLE,
                                onClick = { applyBehavior(ThinkingBehavior.TOGGLE) },
                            )
                        }
                    }

                    // 方言表声明该服务商没有关闭手段：界面照实说，而不是给一个点了没用的「关」。
                    val noOffSwitch = ThinkingKinds.offFor(providerBaseUrl, thinkingKind) ==
                        com.molagpt.app.core.model.ReasoningOff.UNSUPPORTED
                    val showEffortEditor = effectiveKind != ThinkingParamKind.NONE &&
                        effectiveKind != ThinkingParamKind.KIMI
                    if (showEffortEditor) {
                        val isBudget = ThinkingKinds.showAsBudget(
                            ThinkingConfig(kind = thinkingKind),
                            providerBaseUrl,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "可选强度",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    val defaults = provider.defaultThinkingConfigFor(modelId.trim(), thinkingKind)
                                    effortLevels = defaults.effortLevels
                                    defaultEffort = defaults.defaultEffort
                                },
                            ) { Text("重置") }
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            effortLevels.forEach { level ->
                                EffortLevelChip(
                                    level = level,
                                    isDefault = level == defaultEffort,
                                    budgetTokens = if (isBudget) ThinkingKinds.budgetFor(thinkingKind, level) else null,
                                    removable = effortLevels.size > 1,
                                    onSetDefault = {
                                        defaultEffort = level
                                        markThinkingOverride()
                                    },
                                    onRemove = {
                                        val next = effortLevels.filter { it != level }
                                        effortLevels = next
                                        markThinkingOverride()
                                        if (defaultEffort !in next) defaultEffort = next.firstOrNull().orEmpty()
                                    },
                                )
                            }
                        }
                        Text(
                            "默认推理强度设置",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!isBudget) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = customEffortInput,
                                    onValueChange = { customEffortInput = it },
                                    label = { Text("添加档位") },
                                    placeholder = { Text("ultra …") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(
                                    onClick = {
                                        val next = ThinkingKinds.normalizeEffortLevels(
                                            effortLevels + customEffortInput.trim().lowercase(),
                                        )
                                        if (next != effortLevels) {
                                            effortLevels = next
                                            markThinkingOverride()
                                            if (defaultEffort !in next) {
                                                defaultEffort = next.firstOrNull().orEmpty()
                                            }
                                        }
                                        customEffortInput = ""
                                    },
                                    enabled = customEffortInput.trim().isNotEmpty(),
                                ) { Text("添加") }
                            }
                        }
                        val gatewayBudgetClash = ThinkingKinds.isAggregatingGateway(providerBaseUrl) &&
                            ThinkingKinds.isBudgetKind(thinkingKind)
                        ReasoningNoteCard(
                            text = when {
                                gatewayBudgetClash && manualOverride ->
                                    "该服务商统一按强度处理，预算 token 不会精确生效。"
                                gatewayBudgetClash -> "已自动折算为强度档位。"
                                offIneffective -> "对话中观测到关闭无效，已按常开处理。"
                                alwaysOn -> "该模型始终开启推理，不可关闭。"
                                noOffSwitch -> "该服务商未提供关闭推理的参数。"
                                isBudget -> "强度越高，分配的思考额度越多。"
                                else -> "对话时可在这些强度间快速切换，也可添加服务商支持的档位。"
                            },
                            warn = gatewayBudgetClash && manualOverride,
                        )
                        if (offIneffective) {
                            TextButton(onClick = { offIneffective = false }) { Text("重新尝试关闭") }
                        }
                    } else if (effectiveKind == ThinkingParamKind.KIMI) {
                        ReasoningNoteCard(
                            text = "该模型只支持开 / 关推理，不可调整推理强度。",
                        )
                    }
                }
            }

            if (!isImage) {
                OutlinedTextField(
                    value = contextWindowText,
                    onValueChange = { v -> contextWindowText = v.filter { it.isDigit() }.take(8) },
                    label = { Text("上下文窗口（Token）") },
                    placeholder = {
                        Text("自动：" + ModelContextWindows.resolveOrDefault(modelId.trim(), null).toString().reversed().chunked(3).joinToString(",").reversed())
                    },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text("参数覆写（高级）", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            customBody.forEachIndexed { index, param ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = param.key,
                            onValueChange = { v ->
                                customBody = customBody.toMutableList().also { it[index] = param.copy(key = v) }
                            },
                            label = { Text("键") }, singleLine = true, modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = param.value,
                            onValueChange = { v ->
                                customBody = customBody.toMutableList().also { it[index] = param.copy(value = v) }
                            },
                            label = { Text("值") }, singleLine = true, modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val types = listOf("string", "number", "boolean", "json")
                        OutlinedButton(onClick = {
                            val next = types[(types.indexOf(param.type).coerceAtLeast(0) + 1) % types.size]
                            customBody = customBody.toMutableList().also { it[index] = param.copy(type = next) }
                        }) { Text("类型：${param.type.ifBlank { "string" }}", style = MaterialTheme.typography.labelSmall) }
                        TextButton(onClick = {
                            customBody = customBody.toMutableList().also { it.removeAt(index) }
                        }) { Text("删除") }
                    }
                }
            }
            Box {
                TextButton(onClick = {
                    if (bodyPresets.isEmpty()) customBody = customBody + CustomBodyParam()
                    else showBodyPresets = true
                }) { Text("+ 添加参数") }
                DropdownMenu(expanded = showBodyPresets, onDismissRequest = { showBodyPresets = false }) {
                    DropdownMenuItem(text = { Text("手动填写") }, onClick = {
                        showBodyPresets = false
                        customBody = customBody + CustomBodyParam()
                    })
                    bodyPresets.forEach { (key, value) ->
                        DropdownMenuItem(
                            text = { Text(key) },
                            enabled = customBody.none { it.key.trim() == key },
                            onClick = {
                                showBodyPresets = false
                                customBody = customBody + CustomBodyParam(key, "number", value)
                            },
                        )
                    }
                }
            }
            Button(
                onClick = {
                    if (modelId.isNotBlank()) {
                        onSave(
                            draft.copy(
                                modelId = modelId.trim(),
                                displayName = displayName.trim().ifBlank { modelId.trim() },
                                isImage = isImage,
                                imageEdit = imageEdit,
                                imageFormat = modelImageFormat,
                                vision = vision,
                                thinking = thinking,
                                thinkingKind = thinkingKind,
                                effortLevels = effortLevels,
                                defaultEffort = defaultEffort,
                                alwaysOn = alwaysOn,
                                detectSource = detectSource,
                                manualOverride = manualOverride,
                                offIneffective = offIneffective,
                                detectedThinking = detectedThinking,
                                tools = tools,
                                customBody = customBody,
                                contextWindow = contextWindowText.toIntOrNull()?.takeIf { it > 0 },
                                pricing = if (customPrice) {
                                    ModelPricing(
                                        inputPrice.toDouble(),
                                        outputPrice.toDouble(),
                                        cacheReadPrice.toDoubleOrNull(),
                                        cacheWritePrice.toDoubleOrNull(),
                                        "manual",
                                    )
                                } else pricing,
                            ),
                        )
                    }
                },
                enabled = modelId.isNotBlank() && customPriceValid,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (draft.isExisting) "保存" else "添加") }
            if (onDelete != null) {
                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                ) { Text("删除此模型", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun ThinkingDetectCard(
    behaviorLabel: String,
    source: ThinkingDetectSource?,
    highConfidence: Boolean,
    aggregating: Boolean,
    nativeBudget: Boolean,
    onRestoreAuto: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isOverride = source == ThinkingDetectSource.OVERRIDE
    val icon = if (!highConfidence) Icons.Filled.Warning else Icons.Filled.Check
    val tint = if (!highConfidence) cs.tertiary else cs.primary
    val bg = if (!highConfidence) cs.tertiaryContainer.copy(alpha = 0.55f) else cs.primaryContainer.copy(alpha = 0.45f)
    val sourceText = when (source) {
        ThinkingDetectSource.CAPABILITY -> "已读取服务商能力表识别推理配置"
        ThinkingDetectSource.HOST -> "已按服务商识别推理配置"
        ThinkingDetectSource.HEURISTIC -> "自动推测推理配置"
        ThinkingDetectSource.OVERRIDE -> "已手动指定推理配置"
        null -> "未标注来源"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Text(
                if (isOverride) "手动：$behaviorLabel" else "识别为 $behaviorLabel",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = cs.onSurface,
            )
        }
        Text(
            text = buildString {
                append(sourceText)
                if (!highConfidence && !isOverride) append(" → 如有异常请手动指定")
                if (aggregating && nativeBudget && !isOverride) append(" · 已折算为强度")
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (highConfidence) tint else cs.onTertiaryContainer,
        )
        if (isOverride) {
            TextButton(onClick = onRestoreAuto) { Text("恢复自动") }
        }
    }
}

@Composable
private fun BehaviorOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) cs.primary.copy(alpha = 0.12f) else cs.surfaceVariant.copy(alpha = 0.55f))
            .border(
                1.dp,
                if (selected) cs.primary.copy(alpha = 0.45f) else cs.outline.copy(alpha = 0.14f),
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(modifier = Modifier.width(4.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

/**
 * 推理档位 chip：点本体 = 设为默认（星标 + 主色高亮），独立 × 移除（仅剩一档时锁定）。
 * 预算类 kind 附带映射 token 短格式（如 8K）。
 */
@Composable
private fun EffortLevelChip(
    level: String,
    isDefault: Boolean,
    budgetTokens: Int?,
    removable: Boolean,
    onSetDefault: () -> Unit,
    onRemove: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(11.dp)
    val containerColor by animateColorAsState(
        targetValue = if (isDefault) colorScheme.primary.copy(alpha = 0.14f) else colorScheme.surfaceVariant.copy(alpha = 0.72f),
        label = "effortChipContainer",
    )
    val contentColor = if (isDefault) colorScheme.primary else colorScheme.onSurface
    val borderColor = if (isDefault) colorScheme.primary.copy(alpha = 0.4f) else colorScheme.outline.copy(alpha = 0.16f)

    Row(
        modifier = Modifier
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            .clickable { onSetDefault() }
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (isDefault) {
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = "默认档位",
                tint = contentColor,
                modifier = Modifier.size(13.dp),
            )
        }
        Text(
            text = ThinkingKinds.effortLabel(level),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
        )
        Text(
            text = level,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor.copy(alpha = 0.55f),
        )
        if (budgetTokens != null) {
            Text(
                text = ThinkingKinds.formatBudgetShort(budgetTokens),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = contentColor.copy(alpha = if (isDefault) 0.85f else 0.6f),
            )
        }
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = removable) { onRemove() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "移除档位",
                tint = colorScheme.onSurfaceVariant.copy(alpha = if (removable) 0.8f else 0.28f),
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/** 推理段说明卡（精简人话；warn 时用警告色）。 */
@Composable
private fun ReasoningNoteCard(text: String, warn: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (warn) cs.onTertiaryContainer else cs.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (warn) cs.tertiaryContainer.copy(alpha = 0.55f)
                else cs.surfaceVariant.copy(alpha = 0.5f),
            )
            .padding(horizontal = 13.dp, vertical = 11.dp),
    )
}

/**
 * 自动获取后的模型选择 sheet：列出拉取到的模型，勾选添加。
 * 默认不勾选任何模型；顶部搜索框按 id/显示名/能力过滤；全选作用于过滤后可见且未存在的模型。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelFetchSheet(
    models: List<ProviderModel>,
    existingIds: Set<String>,
    isImageProvider: Boolean,
    providerBaseUrl: String,
    onFetchPrices: suspend (Collection<String>) -> Map<String, List<ModelsDevPrice>>,
    onDismiss: () -> Unit,
    onAdd: (List<ProviderModel>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // 默认不勾选——用户必须主动选要添加的模型。
    var selected by remember(models) { mutableStateOf(emptySet<String>()) }
    var query by remember { mutableStateOf("") }
    var pricingStep by remember { mutableStateOf(false) }
    var fetchingPrices by remember { mutableStateOf(false) }
    var candidatesByModel by remember { mutableStateOf<Map<String, List<ModelsDevPrice>>>(emptyMap()) }
    var selectedPrices by remember { mutableStateOf<Map<String, ModelPricing>>(emptyMap()) }
    var clearedPrices by remember { mutableStateOf(emptySet<String>()) }
    var priceStatus by remember { mutableStateOf<String?>(null) }

    fun capabilitySummary(m: ProviderModel): String {
        val parts = mutableListOf<String>()
        if (m.supportsChat) parts.add("对话")
        if (m.supportsVision) parts.add("视觉")
        if (m.supportsThinking) parts.add("思考")
        if (m.supportsToolCalling) parts.add("工具")
        if (m.supportsImageGeneration) parts.add("图像")
        if (m.supportsImageEdit) parts.add("图像编辑")
        m.imageFormat?.let { parts.add(imageFormatLabel(it)) }
        return if (parts.isEmpty()) "基础" else parts.joinToString("·")
    }

    val filtered = remember(models, query) {
        val q = query.trim()
        if (q.isBlank()) models
        else models.filter {
            it.id.contains(q, ignoreCase = true) ||
                it.displayName.contains(q, ignoreCase = true) ||
                capabilitySummary(it).contains(q, ignoreCase = true)
        }
    }
    val selectable = filtered.filter { it.id !in existingIds }
    val allSelectableSelected = selectable.isNotEmpty() && selectable.all { it.id in selected }
    val selectedModels = models.filter { it.id in selected && it.id !in existingIds }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // 自带 inset 置 0，底部留白只由内容的 navigationBarsPadding 处理一次（否则全屏展开时底部多一条白条把按钮顶出屏幕）。
        contentWindowInsets = { WindowInsets(0) },
    ) {
        // 键盘弹着时返回先收键盘，不关弹层（搜索框在这里）。
        ImeDismissBackHandler()
        Column(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (pricingStep) {
                Text("设置价格", style = MaterialTheme.typography.titleLarge)
                Text(
                    "已选择 ${selectedModels.size} 个模型",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            fetchingPrices = true
                            priceStatus = null
                            runCatching { onFetchPrices(selectedModels.map { it.id }) }
                                .onSuccess { result ->
                                    candidatesByModel = result
                                    selectedPrices = selectedModels.mapNotNull { model ->
                                        preferredPrice(result[model.id].orEmpty(), providerBaseUrl, model.pricing)
                                            ?.let { choice ->
                                                model.id to choice.pricing.copy(source = "models.dev:${choice.providerKey}")
                                            }
                                    }.toMap()
                                    clearedPrices = emptySet()
                                    val found = result.count { it.value.isNotEmpty() }
                                    priceStatus = if (found == 0) "未找到公开价格" else "已获取 $found 个模型的价格"
                                }
                                .onFailure { priceStatus = "获取失败：${it.message ?: "未知错误"}" }
                            fetchingPrices = false
                        }
                    },
                    enabled = !fetchingPrices,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (fetchingPrices) "获取中…" else "一键获取价格")
                }
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    selectedModels.forEach { model ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(model.displayName, style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(model.id, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val candidates = candidatesByModel[model.id]
                                val modelPricing = when {
                                    model.id in clearedPrices -> null
                                    model.id in selectedPrices -> selectedPrices[model.id]
                                    else -> model.pricing
                                }
                                if (!candidates.isNullOrEmpty()) {
                                    PriceSourcePicker(
                                        candidates = candidates,
                                        pricing = modelPricing,
                                        onSelect = { choice ->
                                            selectedPrices = selectedPrices + (model.id to choice.pricing.copy(
                                                source = "models.dev:${choice.providerKey}",
                                            ))
                                            clearedPrices = clearedPrices - model.id
                                        },
                                        onClear = {
                                            selectedPrices = selectedPrices - model.id
                                            clearedPrices = clearedPrices + model.id
                                        },
                                    )
                                } else if (modelPricing != null) {
                                    PricingSummary(modelPricing) {
                                        selectedPrices = selectedPrices - model.id
                                        clearedPrices = clearedPrices + model.id
                                    }
                                } else {
                                    Text(
                                        if (candidates != null) "未找到公开价格" else "暂未设置价格",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                priceStatus?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { pricingStep = false }, modifier = Modifier.weight(1f)) { Text("返回") }
                    Button(
                        onClick = {
                            onAdd(selectedModels.map { model ->
                                model.copy(pricing = when {
                                    model.id in clearedPrices -> null
                                    model.id in selectedPrices -> selectedPrices[model.id]
                                    else -> model.pricing
                                })
                            })
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("添加模型") }
                }
            } else {
                Text("选择要添加的模型", style = MaterialTheme.typography.titleLarge)
                Text(
                    "已勾选 ${selected.size} 个 · 共 ${models.size} 个（${existingIds.intersect(models.map { it.id }.toSet()).size} 个已存在）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索模型") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "过滤后 ${filtered.size} 个",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = {
                            selected = if (allSelectableSelected) {
                                selected - selectable.map { it.id }.toSet()
                            } else {
                                selected + selectable.map { it.id }.toSet()
                            }
                        },
                        enabled = selectable.isNotEmpty(),
                    ) {
                        Text(if (allSelectableSelected) "取消全选" else "全选可见")
                    }
                }
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    filtered.forEach { model ->
                        val alreadyExists = model.id in existingIds
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(model.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    model.id,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    capabilitySummary(model),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                )
                            }
                            if (alreadyExists) {
                                Text("跳过", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                            } else {
                                Checkbox(
                                    checked = model.id in selected,
                                    onCheckedChange = { checked ->
                                        selected = if (checked) selected + model.id else selected - model.id
                                    },
                                )
                            }
                        }
                    }
                    if (filtered.isEmpty()) {
                        Text(
                            "无匹配模型",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(
                        onClick = {
                            if (isImageProvider) onAdd(selectedModels) else pricingStep = true
                        },
                        enabled = selectedModels.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) { Text(if (isImageProvider) "添加已选" else "下一步") }
                }
            }
        }
    }
}

@Composable
private fun PriceSourcePicker(
    candidates: List<ModelsDevPrice>,
    pricing: ModelPricing?,
    onSelect: (ModelsDevPrice) -> Unit,
    onClear: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedKey = pricing?.source?.substringAfter("models.dev:", "")
    val selected = candidates.firstOrNull { it.providerKey == selectedKey }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(selected?.providerName ?: "选择价格来源", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.heightIn(max = 360.dp),
            ) {
                candidates.forEach { candidate ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(candidate.providerName)
                                Text(
                                    "输入 ${formatPrice(candidate.pricing.input)} · 输出 ${formatPrice(candidate.pricing.output)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelect(candidate)
                        },
                    )
                }
            }
        }
        if (pricing != null) TextButton(onClick = onClear) { Text("暂不设置") }
    }
    pricing?.let { PricingSummary(it) }
}

@Composable
private fun PricingSummary(pricing: ModelPricing, onClear: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                "输入 ${formatPrice(pricing.input)} · 输出 ${formatPrice(pricing.output)}",
                style = MaterialTheme.typography.bodySmall,
            )
            if (pricing.cacheRead != null || pricing.cacheWrite != null) {
                Text(
                    "缓存读取 ${formatPrice(pricing.cacheRead)} · 写入 ${formatPrice(pricing.cacheWrite)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onClear != null) TextButton(onClick = onClear) { Text("暂不设置") }
    }
}

@Composable
private fun PriceFields(
    input: String,
    output: String,
    cacheRead: String,
    cacheWrite: String,
    onInputChange: (String) -> Unit,
    onOutputChange: (String) -> Unit,
    onCacheReadChange: (String) -> Unit,
    onCacheWriteChange: (String) -> Unit,
) {
    val values = listOf(input, output, cacheRead, cacheWrite)
    val labels = listOf("输入", "输出", "缓存读取", "缓存写入")
    val updates = listOf(onInputChange, onOutputChange, onCacheReadChange, onCacheWriteChange)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        values.chunked(2).forEachIndexed { row, pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEachIndexed { column, value ->
                    val index = row * 2 + column
                    OutlinedTextField(
                        value = value,
                        onValueChange = updates[index],
                        label = { Text(labels[index]) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private fun preferredPrice(
    candidates: List<ModelsDevPrice>,
    providerBaseUrl: String,
    current: ModelPricing?,
): ModelsDevPrice? {
    val selectedKey = current?.source?.substringAfter("models.dev:", "")
    return candidates.firstOrNull { it.providerKey == selectedKey }
        ?: candidates.firstOrNull { it.pricing.copy(source = null) == current?.copy(source = null) }
        ?: ModelsDevPricing.guessProviderKey(providerBaseUrl)?.let { key ->
            candidates.firstOrNull { it.providerKey == key }
        }
        ?: candidates.firstOrNull()
}

private fun formatPrice(value: Double?): String = value?.let {
    java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString()
} ?: "—"

/** 模型编辑表单的中间态。与 [ProviderModel] 互转，避免直接在 UI 持有全部字段。 */
private data class ModelDraft(
    val modelId: String = "",
    val displayName: String = "",
    val isImage: Boolean = false,
    val imageEdit: Boolean = false,
    val imageFormat: ByokImageFormat? = null,
    val vision: Boolean = false,
    val thinking: Boolean = false,
    val thinkingKind: ThinkingParamKind = ThinkingParamKind.NONE,
    val effortLevels: List<String> = emptyList(),
    val defaultEffort: String = "",
    val alwaysOn: Boolean = false,
    val detectSource: ThinkingDetectSource? = null,
    val manualOverride: Boolean = false,
    /** 对话里观测到「关了推理仍在思考」。保留在草稿里，编辑其它字段时不会顺手抹掉这个结论。 */
    val offIneffective: Boolean = false,
    val detectedThinking: ThinkingConfig? = null,
    val tools: Boolean = true,
    val customBody: List<CustomBodyParam> = emptyList(),
    val pricing: com.molagpt.app.core.model.ModelPricing? = null,
    val contextWindow: Int? = null,
    val isExisting: Boolean = false,
) {
    fun toModel(provider: ByokProvider): ProviderModel {
        val resolvedThinkingConfig = when {
            isImage -> null
            thinking -> {
                val base = (detectedThinking?.takeIf { it.kind == thinkingKind }
                    ?: ThinkingConfig()).copy(
                    kind = thinkingKind,
                    effortLevels = ThinkingKinds.normalizeEffortLevels(effortLevels),
                    defaultEffort = defaultEffort,
                    alwaysOn = alwaysOn,
                    detectSource = detectSource,
                    manualOverride = manualOverride,
                    offIneffective = offIneffective,
                )
                val levels = ThinkingKinds.resolveEffortLevels(base, provider.baseUrl)
                base.copy(
                    effortLevels = levels,
                    defaultEffort = ThinkingKinds.resolveDefaultEffort(base.copy(effortLevels = levels), provider.baseUrl),
                )
            }
            manualOverride || detectSource == ThinkingDetectSource.OVERRIDE ->
                ThinkingKinds.NONE_CONFIG.copy(
                    detectSource = ThinkingDetectSource.OVERRIDE,
                    manualOverride = true,
                )
            detectedThinking?.kind == ThinkingParamKind.NONE -> detectedThinking
            else -> null
        }
        return ProviderModel(
            id = modelId,
            displayName = displayName.ifBlank { modelId },
            apiUrl = if (isImage && (provider.type == ByokProviderType.GEMINI || (imageFormat ?: provider.imageFormat) == ByokImageFormat.OPENAI_IMAGES)) provider.imagePath else provider.chatPath,
            supportsVision = vision,
            supportsThinking = !isImage && thinking && resolvedThinkingConfig?.kind != ThinkingParamKind.NONE,
            supportsReasoningEffort = !isImage && thinking && resolvedThinkingConfig != null &&
                ThinkingKinds.resolveEffortLevels(resolvedThinkingConfig, provider.baseUrl).isNotEmpty(),
            supportsToolCalling = tools,
            supportsImageGeneration = isImage,
            supportsImageEdit = isImage && imageEdit,
            imageFormat = imageFormat.takeIf { isImage && provider.type == ByokProviderType.OPENAI_COMPAT },
            supportsChat = !isImage,
            providerId = provider.id,
            providerName = provider.name,
            providerKind = ProviderKind.BYOK,
            thinkingConfig = resolvedThinkingConfig,
            pricing = pricing,
            customBody = customBody.filter { it.key.isNotBlank() },
            contextWindow = contextWindow.takeIf { !isImage },
        )
    }

    companion object {
        fun from(model: ProviderModel, providerBaseUrl: String = ""): ModelDraft {
            val tcfg = model.thinkingConfig
            return ModelDraft(
                modelId = model.id,
                displayName = model.displayName.takeIf { it != model.id }.orEmpty(),
                isImage = !model.supportsChat,
                imageEdit = model.supportsImageEdit,
                imageFormat = model.imageFormat,
                vision = model.supportsVision,
                thinking = model.supportsThinking || model.supportsReasoningEffort,
                thinkingKind = tcfg?.kind ?: ThinkingParamKind.NONE,
                effortLevels = tcfg?.let { ThinkingKinds.resolveEffortLevels(it, providerBaseUrl) }.orEmpty(),
                defaultEffort = tcfg?.let { ThinkingKinds.resolveDefaultEffort(it, providerBaseUrl) }.orEmpty(),
                alwaysOn = tcfg?.alwaysOn == true,
                detectSource = tcfg?.detectSource,
                manualOverride = tcfg?.manualOverride == true,
                offIneffective = tcfg?.offIneffective == true,
                detectedThinking = tcfg,
                tools = model.supportsToolCalling,
                customBody = model.customBody,
                pricing = model.pricing,
                contextWindow = model.contextWindow,
                isExisting = true,
            )
        }
    }
}
