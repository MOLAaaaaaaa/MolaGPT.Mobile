package com.molagpt.app.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import com.molagpt.app.core.model.VoiceAllowance
import java.io.IOException

/** 不向日志或界面传递上游报文。 */
class VoiceException(val code: String) : IOException(code)

fun voiceErrorText(code: String?): String = when (code) {
    "not_configured" -> "未配置语音输入"
    "auth_expired" -> "登录已失效，请重新登录"
    "not_eligible" -> "仅向支持者开放"
    "disabled" -> "官方语音暂未开放"
    "quota_exceeded" -> "本月时长已用完"
    "upstream_balance" -> "语音服务余额不足"
    "invalid_key" -> "API Key 无效"
    "service_not_enabled" -> "该项目未开通“流式语音识别 2.0”权限"
    "busy", "rate_limited" -> "语音服务繁忙"
    "connect_timeout", "ticket_timeout" -> "语音连接超时"
    "audio_backlog" -> "网络较慢，录音已停止"
    "finalize_timeout" -> "识别超时"
    "network_error" -> "语音连接已中断"
    "no_speech" -> "未检测到语音"
    "mic_in_use" -> "麦克风正被其他应用占用"
    "audio_focus_lost" -> "录音已被其他音频打断"
    "recording_error" -> "麦克风不可用"
    "permission_denied" -> "未获得麦克风权限"
    "storage_error" -> "安全存储不可用"
    else -> "语音识别失败"
}

/** 官方语音的额度说明，设置页和首次使用卡片共用。 */
fun voiceAllowanceText(loggedIn: Boolean, allowance: VoiceAllowance?, withReset: Boolean = true): String {
    if (!loggedIn) return "仅向支持者开放"
    if (allowance == null) return "正在获取额度"
    val reset = allowance.resetAt?.takeIf { withReset }?.let {
        " · " + java.text.SimpleDateFormat("M 月 d 日", java.util.Locale.CHINA).format(java.util.Date(it * 1000L)) + "重置"
    }.orEmpty()
    if (!allowance.available) {
        return voiceErrorText(allowance.reason) + if (allowance.reason == "quota_exceeded") reset else ""
    }
    val remaining = allowance.remainingMs ?: return "支持者权益"
    val minutes = remaining / 60_000
    return (if (minutes > 0) "本月剩余 $minutes 分钟" else "本月剩余不足 1 分钟") + reset
}

/** 官方语音可在设置中选择：可用，或本月额度用完。 */
fun VoiceAllowance?.officialSelectable() = this != null && (available || reason == "quota_exceeded")

const val VOICE_OFFICIAL_PRIVACY = "录音将使用北京火山引擎科技有限公司提供的服务进行识别。MolaGPT 不会以任何形式储存录音。"

object VoiceLinks {
    const val VOLC_PRIVACY = "https://www.volcengine.com/docs/6256/64902"
    const val VOLC_TERMS = "https://www.volcengine.com/docs/6256/64903"
    const val CONSOLE = "https://console.volcengine.com/speech"
    const val API_KEYS = "https://console.volcengine.com/speech/new/setting/apikeys?projectName=default"
}

internal fun JsonObject.field(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

internal sealed interface VoiceEvent {
    data object Ready : VoiceEvent
    class Partial(val text: String) : VoiceEvent
    class Final(val text: String) : VoiceEvent
}

internal fun voicePacket(raw: String): JsonObject =
    (Json.parseToJsonElement(raw) as? JsonObject) ?: throw VoiceException("protocol_error")

/** 每个 item 的 partial 是整句快照，最终按 committed 的前驱关系排列。 */
internal class DoubaoTranscript {
    private class Item {
        var previous: String? = null
        var linked = false
        var text = ""
        var complete = false
    }
    private val items = linkedMapOf<String, Item>()
    private val events = hashSetOf<String>()

    fun accept(packet: JsonObject): VoiceEvent? {
        packet.field("event_id")?.let { if (!events.add(it)) return null }
        return when (val type = packet.field("type")) {
            "session.created" -> VoiceEvent.Ready
            "session.closed" -> VoiceEvent.Final(render(final = true))
            "input_audio_buffer.committed", "conversation.item.added", "conversation.item.done" -> {
                val id = packet.field("item_id") ?: (packet["item"] as? JsonObject)?.field("id")
                    ?: throw VoiceException("protocol_error")
                val item = items.getOrPut(id, ::Item)
                if ("previous_item_id" in packet) {
                    val previous = packet.field("previous_item_id")
                    if (item.linked && item.previous != previous) throw VoiceException("protocol_error")
                    item.previous = previous
                    item.linked = true
                }
                null
            }
            "conversation.item.input_audio_transcription.partial",
            "conversation.item.input_audio_transcription.completed" -> {
                val id = packet.field("item_id") ?: throw VoiceException("protocol_error")
                val item = items.getOrPut(id, ::Item)
                if (item.complete) return null
                item.complete = type.endsWith(".completed")
                item.text = packet.field(if (item.complete) "transcript" else "partial_transcript")
                    ?: throw VoiceException("protocol_error")
                VoiceEvent.Partial(render(final = false))
            }
            "session.failed", "error" -> {
                val error = packet["error"] as? JsonObject
                val code = when (error?.field("code")) {
                    "empty_audio" -> "no_speech"
                    "audio_input_timeout" -> "network_error"
                    "server_overloaded", "input_audio_buffer_commit_capacity" -> "busy"
                    "insufficient_balance", "insufficient_quota" -> "upstream_balance"
                    else -> when (error?.field("type")) {
                        "authentication_error" -> "invalid_key"
                        "authorization_error" -> "service_not_enabled"
                        "rate_limit_error" -> "rate_limited"
                        else -> "protocol_error"
                    }
                }
                // 本客户端不发 commit。任何被拒绝的 append 都会造成内容不完整。
                throw VoiceException(code)
            }
            null -> throw VoiceException("protocol_error")
            else -> null
        }
    }

    private fun render(final: Boolean): String {
        val remaining = items.toMutableMap()
        val result = StringBuilder()
        var previous: String? = null
        while (remaining.isNotEmpty()) {
            val next = remaining.entries.firstOrNull { it.value.linked && it.value.previous == previous }
            if (next == null) {
                // 录音过程中可能先收到下一句 partial，尚未收到 committed。
                if (final) throw VoiceException("protocol_error")
                remaining.values.forEach { result.append(it.text) }
                break
            }
            if (final && !next.value.complete) throw VoiceException("protocol_error")
            result.append(next.value.text)
            previous = next.key
            remaining.remove(next.key)
        }
        return result.toString()
    }
}

internal fun relayEvent(packet: JsonObject, sessionId: String): VoiceEvent {
    return when (packet.field("type")) {
        "ready" -> {
            if (packet.field("session_id") != sessionId) throw VoiceException("protocol_error")
            VoiceEvent.Ready
        }
        "partial" -> VoiceEvent.Partial(packet.field("text") ?: throw VoiceException("protocol_error"))
        "final" -> {
            if ((packet["audio_ms"] as? JsonPrimitive)?.intOrNull == null) throw VoiceException("protocol_error")
            VoiceEvent.Final(packet.field("text") ?: throw VoiceException("protocol_error"))
        }
        "error" -> throw VoiceException(packet.field("code") ?: "protocol_error")
        else -> throw VoiceException("protocol_error")
    }
}
