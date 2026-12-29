package com.molagpt.app.feature.chat

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import com.molagpt.app.core.network.VoiceConnection
import com.molagpt.app.core.model.VoiceRoute
import com.molagpt.app.core.network.AccountStatusCache
import com.molagpt.app.core.network.VoiceAccess
import com.molagpt.app.core.network.VoiceClient
import com.molagpt.app.core.network.VoiceException
import com.molagpt.app.core.network.voiceErrorText
import com.molagpt.app.core.storage.AppSettings
import com.molagpt.app.core.storage.CredentialStore
import com.molagpt.app.core.storage.SettingsStore
import com.molagpt.app.core.storage.VOICE_API_KEY
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/** 仅在主线程管理共享连接。旧页面退出不能释放新页面已经接管的连接。 */
class VoiceStandby(private val scope: CoroutineScope, val client: VoiceClient) {
    private var generation: Long? = null
    private var current: VoiceAccess.Official? = null
    private var owner: VoiceInputController? = null
    private var expiry: Job? = null

    fun networkAvailable() {
        val access = current ?: return
        if (access.retryable && access.state.value == VoiceConnection.CLOSED) owner?.prepare()
    }

    fun invalidateUnless(id: Long?) {
        if (id != null && id == generation) return
        expiry?.cancel()
        owner = null
        clear()
    }

    internal fun acquire(page: VoiceInputController, id: Long, token: String): VoiceAccess.Official {
        expiry?.cancel()
        owner = page
        if (generation != id) clear()
        generation = id
        current?.let { if (it.state.value != VoiceConnection.CLOSED) return it }
        return client.prepareOfficial(scope, token).also { current = it }
    }

    internal fun detach(page: VoiceInputController, immediate: Boolean) {
        if (immediate && owner == null) {
            invalidateUnless(null)
            return
        }
        if (owner !== page) return
        owner = null
        expiry?.cancel()
        if (immediate) clear() else expiry = scope.launch(Dispatchers.Main.immediate) {
            delay(15_000)
            clear()
        }
    }

    private fun clear() {
        current?.discard()
        current = null
        generation = null
    }
}

@Composable
fun rememberVoiceInput(
    chat: VoiceInputHost,
    pool: VoiceStandby,
    credentials: CredentialStore,
    store: SettingsStore,
    settings: StateFlow<AppSettings?>,
    account: AccountStatusCache,
    onSettings: () -> Unit,
    onSupport: () -> Unit,
    onLogin: () -> Unit,
): VoiceInputController {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val currentSettings by rememberUpdatedState(onSettings)
    val currentLogin by rememberUpdatedState(onLogin)
    val currentSupport by rememberUpdatedState(onSupport)
    val voice = remember(chat) {
        VoiceInputController(
            context, scope, chat, pool, credentials, store, settings, account,
            openSettings = { currentSettings() }, openSupport = { currentSupport() },
            openLogin = { currentLogin() },
        )
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(voice, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                combine(settings, account.status, credentials.historyIdentity) { prefs, status, identity ->
                    identity.generation.takeIf {
                        prefs?.voiceOfficialConsent == true && prefs.voiceRoute != VoiceRoute.CUSTOM &&
                            status?.voice?.available == true
                    }
                }.distinctUntilChanged().collectLatest { generation ->
                    if (generation == null) voice.release(immediate = true)
                    else voice.maintain()
                }
            } finally {
                voice.release()
            }
        }
    }
    return voice
}

/** 按住录音时手指所在的松手区域。 */
internal enum class VoiceZone { SEND, FILL, CANCEL, EDIT }

/** 录音按钮下方或输入框内的一行提示。[permission] 时常驻并提供授权入口。 */
internal class VoiceNotice(val text: String, val error: Boolean, val permission: Boolean = false)

/** 高频波形环形缓冲，采集线程写入、绘制阶段零分配读取，不触发文本与计时重组。 */
internal class VoiceWaveformBuffer(private val capacity: Int = 96) {
    private val ring = FloatArray(capacity)
    private var seq = 0L
    private var smoothed = 0f

    @Synchronized
    fun push(raw: Float) {
        val target = raw.coerceIn(0f, 1f)
        val alpha = if (target >= smoothed) 0.72f else 0.42f
        smoothed += (target - smoothed) * alpha
        ring[(seq % capacity).toInt()] = smoothed
        seq++
    }

    /** 将最新 [out].size 帧按从旧到新拷贝到 [out]，不足补 0，返回当前写入序号。 */
    @Synchronized
    fun snapshot(out: FloatArray): Long {
        val count = out.size
        val available = minOf(seq, capacity.toLong()).toInt()
        val take = minOf(count, available)
        val pad = count - take
        for (i in 0 until pad) out[i] = 0f
        val start = seq - take
        for (i in 0 until take) {
            out[pad + i] = ring[((start + i) % capacity).toInt()]
        }
        return seq
    }
}

internal class Recording(val target: VoiceTarget, val handsFree: Boolean, sendOnRelease: Boolean) {
    val capture = AudioRecordCapture()
    val transcript = MutableStateFlow("")
    val elapsedSeconds = MutableStateFlow(0)
    val waveform = VoiceWaveformBuffer()
    val defaultZone = if (sendOnRelease && target.plain && !handsFree) VoiceZone.SEND else VoiceZone.FILL
    var zone by mutableStateOf(defaultZone)
    var downWindowY = 0f
    val holding get() = !handsFree && !finishing && failure == null
    var finishing by mutableStateOf(false)
    var failure by mutableStateOf<String?>(null)
    var job: Job? = null
}

/** 只由当前聊天页面持有。每次录音使用独立对象；迟到的网络事件只能更新自己的临时状态。 */
class VoiceInputController internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val chat: VoiceInputHost,
    private val pool: VoiceStandby,
    private val credentials: CredentialStore,
    private val store: SettingsStore,
    internal val settings: StateFlow<AppSettings?>,
    internal val account: AccountStatusCache,
    private val openSettings: () -> Unit,
    internal val openLogin: () -> Unit,
    internal val openSupport: () -> Unit,
) {
    internal var recording by mutableStateOf<Recording?>(null)
        private set
    internal var voiceMode by mutableStateOf(false)
    /** 未配置时点麦克风弹出的识别服务卡片。 */
    internal var setupOpen by mutableStateOf(false)
    internal var notice by mutableStateOf<VoiceNotice?>(null)
        private set
    private var noticeJob: Job? = null
    private var standby by mutableStateOf<VoiceAccess.Official?>(null)

    private var failures = 0
    private val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)

    internal fun prepare(manual: Boolean = true): VoiceAccess.Official? {
        if (manual) failures = 0
        val prefs = settings.value ?: return null
        if (prefs.voiceRoute == VoiceRoute.CUSTOM || !prefs.voiceOfficialConsent ||
            account.status.value?.voice?.available != true) return null
        val session = credentials.sessionTokens() ?: return null
        if (chat.voiceTarget(session.generation) == null) return null
        return pool.acquire(this, session.generation, session.accessToken).also { standby = it }
    }

    internal suspend fun maintain() {
        prepare()
        snapshotFlow { standby }.collectLatest { access ->
            if (access == null) return@collectLatest
            access.state.first {
                if (it == VoiceConnection.READY) failures = 0
                it == VoiceConnection.CLOSED
            }
            if (access.retryable && failures < 3) {
                delay(1000L shl failures++)
                if (standby === access) prepare(manual = false)
            }
        }
    }

    internal fun release(immediate: Boolean = false) {
        cancel()
        pool.detach(this, immediate)
        standby = null
    }

    internal val isLoggedIn get() = credentials.isLoggedIn
    internal fun hasKey() = !credentials.loadSecret(VOICE_API_KEY).isNullOrBlank()

    /** 不弹任何界面，只判断能否直接录音。 */
    internal fun ready(): Boolean {
        val prefs = settings.value ?: return false
        return if (prefs.voiceRoute == VoiceRoute.CUSTOM) hasKey()
        else prefs.voiceOfficialConsent && credentials.isLoggedIn && account.status.value?.voice?.available == true
    }

    internal fun notify(text: String, error: Boolean = true, permission: Boolean = false) {
        noticeJob?.cancel()
        notice = VoiceNotice(text, error, permission)
        if (!permission) noticeJob = scope.launch {
            delay(if (error) 2600 else 3200)
            notice = null
        }
    }

    internal fun clearNotice() {
        noticeJob?.cancel()
        notice = null
    }

    fun openVoiceInput() {
        if (ready()) enterVoiceMode() else openSetup()
    }

    fun resetInput() {
        cancel()
        clearNotice()
        setupOpen = false
        voiceMode = false
    }

    internal fun enterVoiceMode() {
        clearNotice()
        setupOpen = false
        voiceMode = true
        prepare()
    }

    internal fun openSetup() {
        account.ensure(force = false)
        clearNotice()
        voiceMode = false
        setupOpen = true
    }

    internal fun acceptOfficial() {
        setupOpen = false
        scope.launch {
            try {
                store.setVoiceRoute(VoiceRoute.OFFICIAL)
                store.setOfficialVoiceConsent(true)
                settings.first { it?.voiceOfficialConsent == true && it.voiceRoute == VoiceRoute.OFFICIAL }
                enterVoiceMode()
            } catch (_: java.io.IOException) {
                notify("无法保存语音设置")
            }
        }
    }

    internal fun useCustom(configure: Boolean) {
        setupOpen = false
        if (configure) {
            openSettings()
            return
        }
        scope.launch {
            try {
                store.setVoiceRoute(VoiceRoute.CUSTOM)
                settings.first { it?.voiceRoute == VoiceRoute.CUSTOM }
                enterVoiceMode()
            } catch (_: java.io.IOException) {
                notify("无法保存语音设置")
            }
        }
    }

    internal fun start(handsFree: Boolean, empty: Boolean, appendEdit: (String) -> Unit): Recording? {
        if (recording != null) return null
        if (connectivity != null && connectivity.activeNetwork == null) {
            notify("网络不可用")
            return null
        }
        val prefs = settings.value ?: return null
        val snapshot = chat.voiceTarget(credentials.historyIdentity.value.generation) ?: return null
        val target = if (empty) snapshot else snapshot.copy(plain = false)
        val access = if (prefs.voiceRoute == VoiceRoute.CUSTOM) {
            VoiceAccess.Custom(credentials.loadSecret(VOICE_API_KEY) ?: return null)
        } else {
            prepare() ?: return null
        }
        val run = Recording(target, handsFree, prefs.voiceSendOnRelease)
        clearNotice()
        recording = run
        run.job = scope.launch {
            try {
                val result = coroutineScope {
                    val frames = Channel<ByteArray>(capacity = access.bufferPackets)
                    launch(Dispatchers.IO) {
                        try {
                            run.capture.record(context, frames) { time, level ->
                                run.waveform.push(level)
                                run.elapsedSeconds.value = time / 1000
                            }
                        } catch (e: VoiceException) {
                            if (e.code == "audio_backlog" && access is VoiceAccess.Official) access.backlog()
                            throw e
                        } catch (e: SecurityException) {
                            throw VoiceException("permission_denied")
                        } catch (e: IllegalArgumentException) {
                            throw VoiceException("recording_error")
                        } catch (e: IllegalStateException) {
                            if (e is CancellationException) throw e
                            throw VoiceException("recording_error")
                        }
                        frames.close()
                        withContext(Dispatchers.Main.immediate) { run.finishing = true }
                    }
                    withContext(Dispatchers.IO) {
                        pool.client.transcribe(access, frames, onReady = { max ->
                            run.capture.maxMs = max
                        }, onPartial = { text -> run.transcript.value = text })
                    }
                }
                if (recording !== run) return@launch
                val limited = run.capture.elapsedMs >= run.capture.maxMs
                if (run.zone == VoiceZone.CANCEL && !limited) { this@VoiceInputController.cancel(); return@launch }
                if (limited && result.isNotBlank()) notify("已达单次录音上限，识别结果已填入", error = false)
                commit(run, result, run.zone == VoiceZone.SEND && !limited, appendEdit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (recording !== run) return@launch
                val code = (e as? VoiceException)?.code ?: "network_error"
                // 前台占麦或音频焦点被打断时，即便手指当时悬停取消区也不静默丢弃，已有文字留给用户决定。
                val foregroundInterrupt = code == "mic_in_use" || code == "audio_focus_lost"
                if (run.zone == VoiceZone.CANCEL && !foregroundInterrupt) {
                    this@VoiceInputController.cancel()
                    return@launch
                }
                if (run.transcript.value.isBlank()) {
                    recording = null
                    if (code == "permission_denied") {
                        voiceMode = true
                        notify(voiceErrorText(code), permission = true)
                    } else {
                        notify(voiceErrorText(code))
                    }
                } else {
                    run.failure = code
                }
                if (access is VoiceAccess.Official && code in setOf("auth_expired", "not_eligible", "quota_exceeded")) {
                    account.ensure(force = true)
                }
            }
        }
        return run
    }

    internal fun keep(run: Recording, appendEdit: (String) -> Unit) {
        if (recording === run && run.failure != null) commit(run, run.transcript.value, false, appendEdit)
    }

    private fun commit(run: Recording, result: String, auto: Boolean, appendEdit: (String) -> Unit) {
        recording = null
        if (credentials.historyIdentity.value.generation != run.target.generation ||
            !chat.commitVoiceTranscript(run.target, result, auto, appendEdit)
        ) voiceMode = false
    }

    internal fun finish(run: Recording) {
        if (recording !== run || run.failure != null) return
        if (run.zone == VoiceZone.CANCEL) { cancel(); return }
        run.finishing = true
        run.capture.stopped = true
    }

    internal fun cancel() {
        val run = recording ?: return
        recording = null
        run.capture.stopped = true
        run.job?.cancel()
    }
}
