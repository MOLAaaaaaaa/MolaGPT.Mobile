package com.molagpt.app.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.molagpt.app.core.model.VoiceRoute
import com.molagpt.app.core.network.VOICE_OFFICIAL_PRIVACY
import com.molagpt.app.core.network.VoiceException
import com.molagpt.app.core.network.VoiceLinks
import com.molagpt.app.core.network.officialSelectable
import com.molagpt.app.core.network.voiceAllowanceText
import com.molagpt.app.core.network.voiceErrorText
import com.molagpt.app.core.render.ImeDismissBackHandler
import com.molagpt.app.core.render.MolaScaffold
import com.molagpt.app.core.render.MolaTopBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceInputSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenSupport: () -> Unit,
    onOpenLogin: () -> Unit,
    configureKey: Boolean = false,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val account by viewModel.status.collectAsStateWithLifecycle()
    val loggedIn by viewModel.molaSignedIn.collectAsStateWithLifecycle()
    val allowance = account?.voice
    val scope = rememberCoroutineScope()
    var keySuffix by remember { mutableStateOf(viewModel.voiceKeySuffix()) }
    var replacing by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var keyError by remember { mutableStateOf<String?>(null) }
    var guide by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmRevoke by remember { mutableStateOf(false) }
    LaunchedEffect(loggedIn) { if (loggedIn) viewModel.refreshStatus() }
    ImeDismissBackHandler()

    var configuringKey by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(configureKey) }
    val custom = configuringKey || settings.voiceRoute == VoiceRoute.CUSTOM
    val officialSelectable = loggedIn && allowance.officialSelectable()

    fun verify() {
        if (busy || key.isBlank()) return
        busy = true
        keyError = null
        scope.launch {
            try {
                viewModel.saveVoiceKey(key)
                keySuffix = viewModel.voiceKeySuffix()
                key = ""
                reveal = false
                replacing = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: VoiceException) {
                keyError = voiceErrorText(e.code)
            } catch (_: IllegalStateException) {
                keyError = voiceErrorText("storage_error")
            } catch (_: Exception) {
                keyError = "验证失败，请检查网络"
            } finally {
                busy = false
            }
        }
    }

    MolaScaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {
            MolaTopBar(
                title = { Text("语音输入") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
            )
        },
    ) { inner ->
        Column(
            Modifier.fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(inner)
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            SectionTitle("识别服务")
            SettingsGroup {
                RouteRow(
                    title = "MolaGPT 语音识别",
                    subtitle = voiceAllowanceText(loggedIn, allowance),
                    selected = !custom,
                    enabled = !busy && (officialSelectable || settings.voiceRoute == VoiceRoute.OFFICIAL),
                    onClick = {
                        configuringKey = false
                        if (settings.voiceRoute != VoiceRoute.OFFICIAL) viewModel.setVoiceRoute(VoiceRoute.OFFICIAL)
                    },
                    trailing = if (!loggedIn) {
                        { TextButton(onClick = onOpenLogin) { Text("登录") } }
                    } else if (allowance?.reason == "not_eligible") {
                        { TextButton(onClick = onOpenSupport) { Text("成为支持者") } }
                    } else null,
                )
                GroupDivider()
                RouteRow(
                    title = "自备 API Key",
                    subtitle = if (keySuffix != null) "豆包语音 · 已验证" else "豆包语音 · 未配置",
                    selected = custom,
                    enabled = !busy,
                    onClick = {
                        if (keySuffix == null) configuringKey = true
                        else viewModel.setVoiceRoute(VoiceRoute.CUSTOM)
                    },
                )
            }

            if (custom) {
                SectionTitle("API Key")
                SettingsGroup {
                    val suffix = keySuffix
                    if (suffix != null && !replacing) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("豆包语音 API Key", style = MaterialTheme.typography.bodyLarge)
                                VoiceNote("•••• $suffix · 已验证")
                            }
                            TextButton(onClick = { replacing = true; key = ""; keyError = null }) { Text("更换") }
                            TextButton(onClick = { keyError = null; confirmDelete = true }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        keyError?.let {
                            Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
                        }
                    } else {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = key,
                                onValueChange = { key = it; keyError = null },
                                enabled = !busy,
                                label = { Text(if (suffix != null) "新的 API Key" else "API Key") },
                                isError = keyError != null,
                                supportingText = keyError?.let { { Text(it) } },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                                trailingIcon = {
                                    IconButton(onClick = { reveal = !reveal }) {
                                        Icon(
                                            if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                            if (reveal) "隐藏 API Key" else "显示 API Key",
                                        )
                                    }
                                },
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                                if (replacing) TextButton(onClick = { replacing = false; key = ""; keyError = null }, enabled = !busy) {
                                    Text("取消")
                                }
                                Button(onClick = ::verify, enabled = key.isNotBlank() && !busy) {
                                    Text(if (busy) "正在验证…" else "验证并保存")
                                }
                            }
                        }
                    }
                    GroupDivider()
                    val arrow by animateFloatAsState(if (guide) 180f else 0f, label = "voiceGuideArrow")
                    Row(
                        Modifier.fillMaxWidth().clickable { guide = !guide }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("获取 API Key", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Icon(
                            Icons.Filled.KeyboardArrowDown, null, Modifier.rotate(arrow),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AnimatedVisibility(guide) {
                        val uri = LocalUriHandler.current
                        Column(
                            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            VoiceNote("1. 在火山引擎控制台的「开通管理」中，开通「豆包流式语音识别模型 2.0」小时版。")
                            VoiceNote("2. 在同一项目的「API Key 管理」中创建 API Key。")
                            VoiceNote("按识别时长计费，价格以火山引擎控制台为准。")
                            Row(Modifier.offset(x = (-12).dp)) {
                                TextButton(onClick = { uri.openUri(VoiceLinks.CONSOLE) }) { Text("豆包语音控制台") }
                                TextButton(onClick = { uri.openUri(VoiceLinks.API_KEYS) }) { Text("API Key 管理") }
                            }
                        }
                    }
                }
            }

            SectionTitle("录音操作")
            SettingsGroup {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    ToggleRow(
                        label = "松手发送",
                        checked = settings.voiceSendOnRelease,
                        onChange = viewModel::setVoiceSendOnRelease,
                        subtitle = "开启后松手将自动发送消息",
                    )
                }
            }

            SectionTitle("数据与隐私")
            SettingsGroup {
                Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
                    VoiceNote(
                        if (custom) {
                            "录音直接发送至火山引擎，不经过 MolaGPT 服务器，费用与数据处理适用你与火山引擎之间的协议。" +
                                "API Key 仅保存在本设备的加密存储中。"
                        } else {
                            VOICE_OFFICIAL_PRIVACY
                        },
                    )
                }
                if (custom) {
                    LinkRow("火山引擎服务条款", VoiceLinks.VOLC_TERMS)
                    GroupDivider()
                }
                LinkRow("火山引擎隐私政策", VoiceLinks.VOLC_PRIVACY)
                if (settings.voiceOfficialConsent) {
                    GroupDivider()
                    Text(
                        "撤回官方语音授权",
                        Modifier.fillMaxWidth().clickable { confirmRevoke = true }.padding(horizontal = 16.dp, vertical = 14.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (!custom && officialSelectable) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                        Button(onClick = { viewModel.setOfficialVoiceConsent(true) }) { Text("同意并开启") }
                    }
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("删除 API Key？") },
        text = { Text("删除后需重新配置才能使用语音输入。") },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                scope.launch {
                    try {
                        viewModel.deleteVoiceKey()
                        keySuffix = null
                        replacing = false
                    } catch (_: IllegalStateException) {
                        keyError = voiceErrorText("storage_error")
                    }
                }
            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
    )
    if (confirmRevoke) AlertDialog(
        onDismissRequest = { confirmRevoke = false },
        title = { Text("撤回官方语音授权？") },
        text = { Text("撤回后将无法使用官方语音输入，再次使用需重新授权。") },
        confirmButton = {
            TextButton(onClick = {
                confirmRevoke = false
                viewModel.setOfficialVoiceConsent(false)
            }) { Text("撤回", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmRevoke = false }) { Text("取消") } },
    )
}

@Composable
private fun RouteRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(start = 16.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f),
            )
            VoiceNote(subtitle)
        }
        if (trailing != null) trailing()
        else RadioButton(selected, onClick = null, enabled = enabled, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun LinkRow(title: String, url: String) {
    val uri = LocalUriHandler.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { uri.openUri(url) }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Icon(
            Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
    )
}

@Composable
private fun VoiceNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
