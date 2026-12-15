package com.molagpt.app.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.molagpt.app.core.render.MolaScaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.molagpt.app.core.render.MolaTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.molagpt.app.core.model.AccountStatus
import com.molagpt.app.core.model.CreditsInfo
import com.molagpt.app.core.model.QuotaItem
import com.molagpt.app.core.model.WebSearchUsage
import com.molagpt.app.core.render.CreditSymbol
import com.molagpt.app.core.render.shimmer
import kotlinx.coroutines.delay

/**
 * MolaGPT 账户页（二级页）。
 *
 * 本 App 的发展方向是 **BYOK 优先**，账户体系退居幕后：
 * 设置根页只保留一行入口，账户域的全部内容集中到这里——账户信息、配额、云同步、
 * 个性化记忆、MolaGPT 账户工具。
 *
 * 但账户**不能真的隐藏**：Agent 控制（`AgentControlService` 用登录 JWT 鉴权）、云同步、
 * 个性化记忆、MolaGPT 模型、图片上传都以它为前置条件。所以游客态下入口行照常显示，
 * 本页顶部给出「登录能解锁什么」的说明，而不是把入口藏起来。
 *
 * 配额对**游客同样可见**（`status.php` 走短 token，未登录也返回游客额度），不要因为
 * 「账户页」这个名字就把它塞进 `loggedIn` 分支里——那会让游客失去查看剩余额度的地方。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MolaAccountScreen(
    onOpenSupport: () -> Unit = {},
    onOpenAccountSecurity: () -> Unit = {},
    onOpenApiKeys: () -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    viewModel: SettingsViewModel,
    loggedIn: Boolean,
    username: String?,
    onOpenLogin: () -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit,
    onOpenPersonalization: () -> Unit,

    modifier: Modifier = Modifier,
) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val statusLoading by viewModel.statusLoading.collectAsStateWithLifecycle()
    val statusError by viewModel.statusError.collectAsStateWithLifecycle()
    val syncing by viewModel.syncing.collectAsStateWithLifecycle()
    val history by viewModel.historyIdentity.collectAsStateWithLifecycle()

    // 配额只在真正打开本页时才确保拉取（命中容器级缓存则不重拉）。
    // 改版前这行挂在设置页上，等于每次进设置都可能触发一次 status.php。
    LaunchedEffect(loggedIn) { viewModel.ensureStatus() }

    MolaScaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {
            MolaTopBar(
                title = { Text("MolaGPT 账户") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(inner)
                .padding(16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AccountHero(
                loggedIn = loggedIn,
                username = username,
                status = status,
                onOpenLogin = onOpenLogin,
                onLogout = onLogout,
            )

            if (!loggedIn) GuestBenefitsCard(onOpenLogin = onOpenLogin)
            else {
                AccountSecurityEntryCard(
                    securityStatus = status?.securityStatus,
                    onClick = onOpenAccountSecurity,
                )
                // 密钥管理只在 Web；服务端未宣布 api_access 时连入口都不出现。
                if (status?.apiAccessState != null) {
                    ApiKeysEntryCard(onClick = onOpenApiKeys)
                }
                LibraryEntryCard(onClick = onOpenLibrary)
            }

            SectionTitle("配额用量")
            QuotaSection(status = status, loading = statusLoading, error = statusError, onRefresh = viewModel::refreshStatus)

            SupportAccountEntryCard(status = status, onClick = onOpenSupport)

            // 云同步与个性化记忆依赖账号，游客态隐藏。
            if (loggedIn) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SectionTitle("云同步")
                ToggleRow(
                    label = "使用云同步",
                    checked = s.cloudSyncEnabled,
                    onChange = viewModel::setCloudSync,
                    enabled = history.canSync && !syncing,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (s.lastSyncAt > 0L) "上次同步：${relativeTime(s.lastSyncAt)}" else "尚未同步",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (syncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                }
                TextButton(
                    onClick = viewModel::syncNow,
                    enabled = s.cloudSyncEnabled && history.canSync && !syncing,
                ) {
                    Text(if (syncing) "同步中…" else "立即同步")
                }

                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SectionTitle("个性化记忆 · MolaGPT Tracks")
                TracksCard(
                    enabled = s.tracksEnabled,
                    onEnabledChange = viewModel::setTracks,
                    onOpenPersonalization = onOpenPersonalization,
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("账户工具")
            MolaGptToolsSection(
                webAccess = s.toolNetwork || s.toolSteel,
                code = s.toolCode,
                onWebAccessChange = viewModel::setWebAccessTools,
                onCodeChange = viewModel::setCodeTool,
            )
        }
    }
}

/**
 * 游客态说明卡：把「登录能解锁什么」讲清楚，同时点明不登录也能用 BYOK。
 */
@Composable
private fun GuestBenefitsCard(onOpenLogin: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text("登录 MolaGPT 后可解锁", style = MaterialTheme.typography.bodyLarge)
            Column(
                modifier = Modifier.padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BenefitLine("Agent 控制", "在手机上接管桌面端会话")
                BenefitLine("云同步", "会话跨设备增量同步")
                BenefitLine("个性化记忆", "用户画像与回答风格")
                BenefitLine("MolaGPT 模型", "平台内置额度模型")
            }
            TextButton(
                onClick = onOpenLogin,
                modifier = Modifier.padding(top = 6.dp),
            ) {
                Text("登录 MolaGPT")
            }
        }
    }
}

@Composable
private fun BenefitLine(title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primary),
        )
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 10.dp),
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun AccountHero(
    loggedIn: Boolean,
    username: String?,
    status: AccountStatus?,
    onOpenLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    val registered = loggedIn && (status?.isRegistered ?: true)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            PersonGlyph(
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(30.dp),
            )
        }
        Column(modifier = Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                text = if (loggedIn) (username ?: "已登录账号") else "游客",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = when {
                    loggedIn && status?.membership != null -> status.membership?.summary().orEmpty()
                    loggedIn && status?.isDonor == true -> "支持者"
                    registered -> "已登录账号"
                    loggedIn -> "已登录账号"
                    else -> "登录后可享跨设备同步、解锁更多模型等特性"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (loggedIn) {
            TextButton(onClick = onLogout) { Text("退出") }
        } else {
            TextButton(onClick = onOpenLogin) { Text("登录") }
        }
    }
}

@Composable
private fun QuotaSection(status: AccountStatus?, loading: Boolean, error: String?, onRefresh: () -> Unit) {
    val credits = status?.credits
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = when {
                status == null && loading -> "正在获取配额…"
                status == null && error != null -> "配额状态暂时无法获取"
                status == null -> "未获取到配额"
                // 档位与结算口径由 CreditsSummary 给，这里不重复。
                credits != null -> "额度用量"
                status.quotas.isEmpty() -> "暂无配额信息"
                else -> "额度每日重置"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        } else {
            TextButton(onClick = onRefresh) { Text("刷新") }
        }
    }
    // 首次加载(还没拿到配额)时显示骨架微光占位。
    if (status == null && loading) {
        repeat(3) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .shimmer(),
            )
        }
    }
    if (credits != null) {
        CreditsSummary(credits, onRefresh)
    }
    status?.quotas?.forEach { q -> QuotaRow(q, credits) }
    credits?.webSearch?.let { WebSearchRow(it, credits) }
    if (credits != null && status.quotas.isNotEmpty()) {
        Text(
            text = "次数按平均对话长度估算，实际随对话长短浮动。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/**
 * 点数模式的一级信息：只回答「我还剩多少」，且**只用百分比**——点数余额本身不露出，
 * 与 Web 面板一致。逐模型的进度条在这里没有意义：只有一份共享额度，能变的只是花得快慢。
 */
@Composable
private fun CreditsSummary(credits: CreditsInfo, onRefresh: () -> Unit) {
    val tone = if (credits.exhausted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    var nowMillis by remember(credits.nextRefreshAt) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(credits.nextRefreshAt) {
        val at = credits.nextRefreshAt ?: return@LaunchedEffect
        while (true) {
            val remaining = at * 1000 - System.currentTimeMillis()
            if (remaining <= 0) {
                onRefresh()
                break
            }
            delay(minOf(remaining, 60_000L))
            nowMillis = System.currentTimeMillis()
        }
    }
    val refreshLabel = credits.refreshLabel(nowMillis)
    Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("额度剩余", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                text = "${credits.remainingPercent}%",
                style = MaterialTheme.typography.titleMedium,
                color = tone,
            )
        }
        LinearProgressIndicator(
            progress = { credits.remainingPercent / 100f },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            color = tone,
        )
        Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(
                text = credits.tierLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = credits.windowLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (refreshLabel != null) {
            Text(
                text = refreshLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
        }
        if (credits.exhausted) {
            Text(
                text = "额度已耗尽，${credits.recoveryLabel}。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun QuotaRow(q: QuotaItem, credits: CreditsInfo?) {
    // 点数模式下逐模型上限全是 -1，只能给「按当前余额还能用几次」。
    val uses = credits?.estimatedUses(q.creditMultiplier)
    val valueText = when {
        credits == null && q.used != null && q.limit != null -> "${q.used} / ${q.limit}"
        credits == null && q.used != null && q.unlimited -> "${q.used} / 无限"
        credits != null && q.creditMultiplier == null -> "暂不可用"
        // 不写「不限次数」：倍率归零可能只是免费额度池还没烧完，池子一满就跳回原价。
        credits != null && uses == Int.MAX_VALUE -> "不消耗额度"
        credits != null && uses != null && uses <= 0 -> "额度不足"
        credits != null && uses != null -> "约 $uses 次"
        !q.available -> "不可用"
        q.unlimited -> "无限"
        else -> "剩余 ${q.remaining}"
    }
    val isBad = !q.available || (credits != null && (q.creditMultiplier == null || (uses != null && uses <= 0)))
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(q.displayName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            CreditSymbol(q.creditSymbol)
            q.pricingPeriodLabel?.let { period ->
                Text(
                    text = period,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodySmall,
                color = if (isBad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        // 仅在上限/已用均已知时画进度条（旧口径）；点数模式下没有逐模型分母。
        q.usedFraction?.let { f ->
            LinearProgressIndicator(
                progress = { f },
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** MolaGPT Web Search：不是模型，但和模型扣同一份额度，所以单独列一行并显示窗口内已搜次数。 */
@Composable
private fun WebSearchRow(search: WebSearchUsage, credits: CreditsInfo) {
    val uses = search.uses
    val exhausted = uses != null && uses <= 0
    val valueText = when {
        uses == null -> "不消耗额度"
        exhausted -> "额度不足"
        else -> "约 $uses 次"
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(search.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodySmall,
                color = if (exhausted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (search.calls > 0) {
            Text(
                text = "${credits.spentLabel} ${search.calls} 次",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TracksCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onOpenPersonalization: () -> Unit,

) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, end = 14.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TracksRowIcon(kind = TracksIconKind.Sparkles)
                Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("启用个性化记忆", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "基于历史对话提供更连贯的个性化回答",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                        uncheckedBorderColor = MaterialTheme.colorScheme.outline,
                    ),
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(start = 58.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenPersonalization)
                    .padding(start = 16.dp, top = 13.dp, end = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TracksRowIcon(kind = TracksIconKind.Info)
                Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("管理个性化回答", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "用户画像、对话风格与隐私",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                ForwardChevron()
            }
        }
    }
}

/**
 * MolaGPT 账户工具卡片：联网搜索（同时包含网页读取）/ 代码执行——由 MolaGPT 服务端执行，
 * 仅对 MolaGPT 账户模型生效。BYOK 的对应能力在设置页「对话工具 › BYOK 自定义工具」。
 */
@Composable
private fun MolaGptToolsSection(
    webAccess: Boolean,
    code: Boolean,
    onWebAccessChange: (Boolean) -> Unit,
    onCodeChange: (Boolean) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                TracksRowIcon(kind = TracksIconKind.Info)
                Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("MolaGPT 账户工具", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "对 MolaGPT 账户模型生效",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            ToggleRow("联网搜索", webAccess, onChange = onWebAccessChange)
            ToggleRow("代码执行", code, onChange = onCodeChange)
        }
    }
}

/** 账户与安全入口卡：正常态与「支持者状态」同构；受限态切为琥珀色提示卡，限制文案用 bodySmall 收敛字号。 */
@Composable
private fun AccountSecurityEntryCard(securityStatus: String?, onClick: () -> Unit) {
    val restricted = !securityStatus.isNullOrBlank()
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val amberFg = if (dark) Color(0xFFE6B45F) else Color(0xFFA56A1B)
    val amberBg = if (dark) Color(0xFF3B2C16) else Color(0xFFFFF4DF)
    val containerColor = if (restricted) amberBg else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f)
    val border = if (restricted) BorderStroke(1.dp, amberFg.copy(alpha = 0.32f)) else null

    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        border = border,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 16.dp, top = 13.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (restricted) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(amberFg.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = amberFg,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                SettingsRowIcon(Icons.Outlined.Shield)
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("账户与安全", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = securityStatus ?: "查看账户状态、安全限制与申诉记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (restricted) amberFg else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            ForwardChevron()
        }
    }
}

/** API 密钥入口卡：结构对齐账户与安全卡；管理动作都在 Web 页里，这里只负责带登录态跳过去。 */
@Composable
private fun ApiKeysEntryCard(onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 16.dp, top = 13.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsRowIcon(Icons.Outlined.Key)
            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("API 密钥", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "创建和管理 API 密钥",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            ForwardChevron()
        }
    }
}

/** 资料库入口卡：与 API 密钥卡同款；查看和删除都在 Web 页里完成。 */
@Composable
private fun LibraryEntryCard(onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 16.dp, top = 13.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsRowIcon(Icons.Outlined.FolderOpen)
            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("资料库", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "管理上传和生成的文件",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            ForwardChevron()
        }
    }
}

/** 粗粒度相对时间（避免引入日期库）。注意：与 Date 无关，仅用当前毫秒差。 */
@Composable
private fun SupportAccountEntryCard(status: AccountStatus?, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 16.dp, top = 13.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsRowIcon(Icons.Outlined.FavoriteBorder)
            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("支持者状态", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = status?.membership?.summary()
                        ?: "查看支持者状态与支持方案",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            ForwardChevron()
        }
    }
}

private fun relativeTime(ms: Long): String {
    val diff = System.currentTimeMillis() - ms
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
        else -> "${diff / 86_400_000} 天前"
    }
}
