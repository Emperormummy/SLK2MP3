package com.emperormummy.silk.preview

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

/**
 * 直接基于解码 PCM 的 `AudioTrack`（`MODE_STREAM`）封装——不经过 WAV/MP3 编码或外部播放器。
 */
private class AndroidAudioTrackHandle(private val track: AudioTrack) : AudioTrackHandle {

    override fun play() {
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
    }

    override fun pause() {
        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
    }

    override fun release() {
        runCatching { if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause() }
        runCatching { track.flush() }
        runCatching { if (track.playState != AudioTrack.PLAYSTATE_STOPPED) track.stop() }
        runCatching { track.release() }
    }

    override fun write(buffer: ShortArray, offset: Int, size: Int): Int =
        // 非阻塞写：缓冲区满时立即返回 0，绝不卡住调用方锁（由播放控制器稍后重试）
        track.write(buffer, offset, size, AudioTrack.WRITE_NON_BLOCKING)

    // playbackHeadPosition 是 32 位无符号帧计数，用 Long 掩码避免符号扩展成负数
    override val playbackHeadPosition: Long
        get() = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
}

/** 生产环境 `AudioTrackFactory`：为 24kHz 单声道语音配置低延迟流式输出。 */
class AndroidAudioTrackFactory : AudioTrackFactory {
    override fun create(sampleRate: Int, channels: Int): AudioTrackHandle? {
        val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        // 至少留约 0.5 秒的缓冲，防止解码/流式读取偶发抖动造成欠载爆音
        val bufferBytes = maxOf(minBuf.coerceAtLeast(4096), sampleRate * channels) // 16bit=2B，sampleRate*channels B ≈ 0.5s
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelMask)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufferBytes)
                .build()
        }.getOrNull() ?: return null

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            return null
        }
        return AndroidAudioTrackHandle(track)
    }
}

/**
 * 基础音频焦点管理（项目原本没有统一音频焦点封装，按需求做基础版）：
 * - 申请 `USAGE_MEDIA` + `CONTENT_TYPE_SPEECH` 的 `AUDIOFOCUS_GAIN`；
 * - 收到永久丢失/短暂丢失/压低（DUCK）通知时回调上层暂停播放；
 * - 暂停/释放/页面销毁时 `abandonAudioFocusRequest`。
 */
class PreviewAudioFocus(
    context: Context,
    private val onFocusInterrupted: () -> Unit,
) {
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private var focusRequest: android.media.AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
            -> onFocusInterrupted()
        }
    }

    fun request(): Boolean {
        val manager = audioManager ?: return true // 极端无服务时不阻断播放
        val req = focusRequest ?: android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener(focusListener)
            .build()
            .also { focusRequest = it }
        return manager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    fun abandon() {
        val req = focusRequest ?: return
        runCatching { audioManager?.abandonAudioFocusRequest(req) }
    }
}
