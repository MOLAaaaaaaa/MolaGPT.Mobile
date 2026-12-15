package com.molagpt.app.feature.chat

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import com.molagpt.app.core.network.VOICE_MAX_MS
import com.molagpt.app.core.network.VOICE_BYTES_PER_MS
import com.molagpt.app.core.network.VOICE_PACKET_MS
import com.molagpt.app.core.network.VoiceException
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

internal const val VOICE_METER_WINDOW_SAMPLES = 800
private const val WAVEFORM_FLOOR_DBFS = -52.0
private const val WAVEFORM_CEIL_DBFS = -18.0
private const val WAVEFORM_GAMMA = 1.25
private const val SILENCED_FIRST_CHECK_SAMPLES = 4800

/** 通话或 VoIP 占麦的音频模式，含 API 30/33 新增模式常量。 */
internal fun isVoiceCallAudioMode(mode: Int): Boolean = when (mode) {
    AudioManager.MODE_IN_CALL,
    AudioManager.MODE_IN_COMMUNICATION,
    4, // AudioManager.MODE_CALL_SCREENING (API 30)
    5, // AudioManager.MODE_CALL_REDIRECT (API 33)
    6, // AudioManager.MODE_COMMUNICATION_REDIRECT (API 33)
    -> true
    else -> false
}

/** 将归一化 RMS（0..1）按对数 dBFS 映射为波形高度，压低日常环境底噪并拉开人声动态范围。 */
internal fun voiceWaveformLevel(normalizedRms: Double): Float {
    if (!normalizedRms.isFinite() || normalizedRms <= 0.0) return 0f
    val db = 20.0 * log10(normalizedRms)
    val linear = ((db - WAVEFORM_FLOOR_DBFS) / (WAVEFORM_CEIL_DBFS - WAVEFORM_FLOOR_DBFS)).coerceIn(0.0, 1.0)
    return linear.pow(WAVEFORM_GAMMA).toFloat()
}

/** 一个实例只用于一次录音。每 50 ms 整窗采样音量，每 100 ms 上传，松手时保留短尾包。 */
internal class AudioRecordCapture {
    @Volatile var maxMs = VOICE_MAX_MS
    @Volatile var stopped = false
    @Volatile var elapsedMs = 0
        private set

    @SuppressLint("MissingPermission")
    suspend fun record(
        context: Context,
        output: SendChannel<ByteArray>,
        meter: (Int, Float) -> Unit,
    ) {
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio != null && isVoiceCallAudioMode(audio.mode)) {
            throw VoiceException("mic_in_use")
        }
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val minBuffer = AudioRecord.getMinBufferSize(16000, mono, pcm)
        if (minBuffer <= 0) throw VoiceException("recording_error")

        val focusLost = AtomicBoolean(false)
        val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                focusLost.set(true)
            }
        }
        val focusRequest = if (audio != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
        } else null
        val focusGranted = if (audio != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
                    audio.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                } else {
                    @Suppress("DEPRECATION")
                    audio.requestAudioFocus(
                        focusListener,
                        AudioManager.STREAM_VOICE_CALL,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE,
                    ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                }
            }.getOrDefault(false)
        } else false

        try {
            val recorder = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, mono, pcm, maxOf(minBuffer, 12800))
            } catch (e: SecurityException) {
                throw e
            } catch (_: Exception) {
                throw VoiceException(captureFailureCode(audio))
            }
            try {
                if (recorder.state != AudioRecord.STATE_INITIALIZED || recorder.sampleRate != 16000) {
                    throw VoiceException(captureFailureCode(audio, recorder))
                }
                currentCoroutineContext().ensureActive()
                if (stopped) throw VoiceException("no_speech")
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw VoiceException(captureFailureCode(audio, recorder))
                }
                val samples = ShortArray(800)
                val packet = ByteArray(VOICE_PACKET_MS * VOICE_BYTES_PER_MS)
                var filled = 0
                var total = 0
                var windowPower = 0.0
                var windowCount = 0
                var nextCheck = 0
                var idleReads = 0
                while (total < maxMs * 16) {
                    currentCoroutineContext().ensureActive()
                    if (focusLost.get()) throw VoiceException("audio_focus_lost")
                    if (total >= nextCheck) {
                        if (audio != null && isVoiceCallAudioMode(audio.mode)) {
                            throw VoiceException("mic_in_use")
                        }
                        if (total >= SILENCED_FIRST_CHECK_SAMPLES && isClientSilenced(audio, recorder)) {
                            throw VoiceException("mic_in_use")
                        }
                        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) !=
                            android.content.pm.PackageManager.PERMISSION_GRANTED) throw VoiceException("permission_denied")
                        nextCheck = total + 4000
                    }
                    val remaining = maxMs * 16 - total
                    if (remaining <= 0) break
                    val count = recorder.read(samples, 0, min(samples.size, remaining), AudioRecord.READ_NON_BLOCKING)
                    if (count < 0) throw VoiceException(captureFailureCode(audio, recorder))
                    if (count == 0) {
                        if (stopped) break
                        if (++idleReads > 50) throw VoiceException(captureFailureCode(audio, recorder))
                        delay(20)
                        continue
                    }
                    idleReads = 0
                    for (i in 0 until count) {
                        val value = samples[i].toInt()
                        windowPower += value.toDouble() * value
                        windowCount++
                        packet[filled++] = value.toByte()
                        packet[filled++] = (value shr 8).toByte()
                        if (filled == packet.size) {
                            if (!output.trySend(packet.copyOf()).isSuccess) throw VoiceException("audio_backlog")
                            filled = 0
                        }
                        if (windowCount == VOICE_METER_WINDOW_SAMPLES) {
                            val rms = sqrt(windowPower / VOICE_METER_WINDOW_SAMPLES) / 32768.0
                            elapsedMs = (total + i + 1) / 16
                            meter(elapsedMs, voiceWaveformLevel(rms))
                            windowPower = 0.0
                            windowCount = 0
                        }
                    }
                    total += count
                    elapsedMs = total / 16
                    if (!stopped && count < samples.size) delay(20)
                }
                if (filled > 0 && !output.trySend(packet.copyOf(filled)).isSuccess) throw VoiceException("audio_backlog")
            } finally {
                try {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
                } finally {
                    recorder.release()
                }
            }
        } finally {
            if (focusGranted && audio != null) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
                        audio.abandonAudioFocusRequest(focusRequest)
                    } else {
                        @Suppress("DEPRECATION")
                        audio.abandonAudioFocus(focusListener)
                    }
                }
            }
        }
    }

    private fun isClientSilenced(audio: AudioManager?, recorder: AudioRecord): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        if (recorder.activeRecordingConfiguration?.isClientSilenced == true) return true
        return runCatching {
            val sessionId = recorder.audioSessionId
            audio?.activeRecordingConfigurations?.any {
                it.clientAudioSessionId == sessionId && it.isClientSilenced
            } == true
        }.getOrDefault(false)
    }

    private fun captureFailureCode(audio: AudioManager?, recorder: AudioRecord? = null): String {
        val inCall = audio != null && isVoiceCallAudioMode(audio.mode)
        val silenced = recorder != null && isClientSilenced(audio, recorder)
        return if (inCall || silenced) "mic_in_use" else "recording_error"
    }
}
