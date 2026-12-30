package com.nihar.convoy.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.nihar.convoy.core.model.SignalType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Synthesized short audio cues for helmet intercom / speaker playback over A2DP navigation focus.
 * HFP/SCO call channels are strictly forbidden.
 */
enum class ConvoyCueType {
    SIGNAL_FUEL,
    SIGNAL_STOP,
    SIGNAL_HAZARD,
    SIGNAL_WAIT,
    RIDER_STALE,
    RIDER_LOST,
    CONNECTED,
    DISCONNECTED,
    ;

    companion object {
        fun fromSignal(signalType: SignalType): ConvoyCueType = when (signalType) {
            SignalType.FUEL -> SIGNAL_FUEL
            SignalType.STOP -> SIGNAL_STOP
            SignalType.HAZARD -> SIGNAL_HAZARD
            SignalType.WAIT -> SIGNAL_WAIT
        }
    }
}

/**
 * Single tone segment used to synthesize PCM cues without bundled audio files.
 */
data class ToneSegment(
    val frequencyHz: Double,
    val durationMs: Int,
    val amplitude: Double = 0.45,
)

/**
 * Focus configuration contract ensuring cues duck media via navigation guidance usage
 * without ever opening Bluetooth HFP/SCO voice-call channels.
 */
data class AudioFocusConfig(
    val focusGain: Int = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
    val usage: Int = AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
    val contentType: Int = AudioAttributes.CONTENT_TYPE_SONIFICATION,
)

interface AudioFocusController {
    fun requestFocus(config: AudioFocusConfig): Boolean
    fun abandonFocus()
}

interface CueTonePlayer {
    fun play(cueType: ConvoyCueType, config: AudioFocusConfig, onComplete: () -> Unit)
    fun stop()
}

/**
 * Manages transient navigation-guidance audio cues for convoy events.
 *
 * Guarantees:
 * - Always requests `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`.
 * - Always plays with `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` + `CONTENT_TYPE_SONIFICATION`.
 * - Enforces a strict `2000ms` watchdog that abandons focus and stops playback even if playback hangs.
 * - Never invokes Bluetooth HFP/SCO APIs.
 */
class ConvoyAudioCueManager internal constructor(
    private val focusController: AudioFocusController,
    private val tonePlayer: CueTonePlayer,
    private val scope: CoroutineScope,
    val watchdogTimeoutMs: Long = DEFAULT_WATCHDOG_TIMEOUT_MS,
    val focusConfig: AudioFocusConfig = AudioFocusConfig(),
) {
    constructor(context: Context) : this(
        focusController = AndroidAudioFocusController(context.applicationContext),
        tonePlayer = AndroidAudioTrackCuePlayer(),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    private val lock = Any()
    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private var activeToken: Long = 0L
    private var hasFocus: Boolean = false
    private var watchdogJob: Job? = null

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        if (muted) {
            cancelActivePlayback()
        }
    }

    fun toggleMute(): Boolean {
        val next = !_isMuted.value
        setMuted(next)
        return next
    }

    fun playSignalCue(signalType: SignalType): Boolean =
        playCue(ConvoyCueType.fromSignal(signalType))

    /**
     * Attempts to play [cueType]. Returns `true` if focus was acquired and playback started.
     */
    fun playCue(cueType: ConvoyCueType): Boolean {
        if (_isMuted.value) return false

        val token: Long
        synchronized(lock) {
            // Cancel prior cue cleanly before acquiring/restarting focus.
            clearActiveLocked(stopAudio = true, abandon = true)

            if (!focusController.requestFocus(focusConfig)) {
                return false
            }
            activeToken += 1L
            token = activeToken
            hasFocus = true
            _isPlaying.value = true
            watchdogJob = scope.launch {
                delay(watchdogTimeoutMs)
                finishCue(token, stopAudio = true)
            }
        }

        tonePlayer.play(cueType, focusConfig) {
            finishCue(token, stopAudio = false)
        }
        return true
    }

    fun cancelActivePlayback() {
        synchronized(lock) {
            clearActiveLocked(stopAudio = true, abandon = true)
        }
    }

    fun release() {
        cancelActivePlayback()
        scope.cancel()
    }

    private fun finishCue(token: Long, stopAudio: Boolean) {
        synchronized(lock) {
            if (token != activeToken || !hasFocus) return
            clearActiveLocked(stopAudio = stopAudio, abandon = true)
        }
    }

    private fun clearActiveLocked(stopAudio: Boolean, abandon: Boolean) {
        val wasActive = hasFocus || _isPlaying.value
        watchdogJob?.cancel()
        watchdogJob = null
        if (stopAudio && wasActive) {
            tonePlayer.stop()
        }
        if (abandon && hasFocus) {
            hasFocus = false
            focusController.abandonFocus()
        }
        _isPlaying.value = false
    }

    companion object {
        const val DEFAULT_WATCHDOG_TIMEOUT_MS: Long = 2_000L

        internal fun patternFor(cueType: ConvoyCueType): List<ToneSegment> = when (cueType) {
            ConvoyCueType.SIGNAL_HAZARD -> listOf(
                ToneSegment(980.0, 120, 0.55),
                ToneSegment(0.0, 70, 0.0),
                ToneSegment(980.0, 120, 0.55),
            )
            ConvoyCueType.SIGNAL_STOP -> listOf(
                ToneSegment(784.0, 120, 0.5),
                ToneSegment(0.0, 45, 0.0),
                ToneSegment(523.0, 180, 0.5),
            )
            ConvoyCueType.SIGNAL_FUEL -> listOf(
                ToneSegment(659.0, 90, 0.45),
                ToneSegment(0.0, 60, 0.0),
                ToneSegment(659.0, 90, 0.45),
            )
            ConvoyCueType.SIGNAL_WAIT -> listOf(
                ToneSegment(587.0, 180, 0.45),
            )
            ConvoyCueType.RIDER_STALE -> listOf(
                ToneSegment(440.0, 140, 0.35),
            )
            ConvoyCueType.RIDER_LOST -> listOf(
                ToneSegment(330.0, 160, 0.45),
                ToneSegment(0.0, 70, 0.0),
                ToneSegment(294.0, 190, 0.45),
            )
            ConvoyCueType.CONNECTED -> listOf(
                ToneSegment(523.0, 80, 0.38),
                ToneSegment(784.0, 110, 0.42),
            )
            ConvoyCueType.DISCONNECTED -> listOf(
                ToneSegment(523.0, 90, 0.38),
                ToneSegment(349.0, 130, 0.38),
            )
        }
    }
}

private class AndroidAudioFocusController(
    context: Context,
) : AudioFocusController {
    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var activeRequest: AudioFocusRequest? = null

    override fun requestFocus(config: AudioFocusConfig): Boolean {
        val manager = audioManager ?: return false
        val attributes = AudioAttributes.Builder()
            .setUsage(config.usage)
            .setContentType(config.contentType)
            .build()
        val request = AudioFocusRequest.Builder(config.focusGain)
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .build()
        val result = manager.requestAudioFocus(request)
        return if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            activeRequest = request
            true
        } else {
            false
        }
    }

    override fun abandonFocus() {
        val request = activeRequest ?: return
        activeRequest = null
        audioManager?.abandonAudioFocusRequest(request)
    }
}

private class AndroidAudioTrackCuePlayer : CueTonePlayer {
    private val lock = Any()
    private var currentTrack: AudioTrack? = null

    override fun play(cueType: ConvoyCueType, config: AudioFocusConfig, onComplete: () -> Unit) {
        val pcm = synthesizePcm16(ConvoyAudioCueManager.patternFor(cueType), SAMPLE_RATE_HZ)
        val attributes = AudioAttributes.Builder()
            .setUsage(config.usage)
            .setContentType(config.contentType)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val bufferBytes = pcm.size * Short.SIZE_BYTES
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        val frameCount = pcm.size
        track.write(pcm, 0, frameCount)
        track.notificationMarkerPosition = frameCount
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(t: AudioTrack?) {
                releaseTrack(t)
                onComplete()
            }

            override fun onPeriodicNotification(t: AudioTrack?) = Unit
        })

        synchronized(lock) {
            currentTrack?.let(::safeRelease)
            currentTrack = track
        }

        try {
            track.play()
        } catch (_: IllegalStateException) {
            releaseTrack(track)
            onComplete()
        }
    }

    override fun stop() {
        val track = synchronized(lock) {
            val t = currentTrack
            currentTrack = null
            t
        }
        track?.let(::safeRelease)
    }

    private fun releaseTrack(track: AudioTrack?) {
        if (track == null) return
        val shouldRelease = synchronized(lock) {
            if (currentTrack === track) {
                currentTrack = null
                true
            } else {
                false
            }
        }
        if (shouldRelease) {
            safeRelease(track)
        }
    }

    private fun safeRelease(track: AudioTrack) {
        runCatching {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.stop()
            }
            track.setPlaybackPositionUpdateListener(null)
            track.release()
        }
    }

    companion object {
        private const val SAMPLE_RATE_HZ = 22_050

        private fun synthesizePcm16(segments: List<ToneSegment>, sampleRateHz: Int): ShortArray {
            val totalSamples = segments.sumOf { (it.durationMs * sampleRateHz) / 1_000 }
            val out = ShortArray(totalSamples)
            var offset = 0
            for (segment in segments) {
                val count = (segment.durationMs * sampleRateHz) / 1_000
                val fadeSamples = min(count / 8, (sampleRateHz * 6) / 1_000)
                for (i in 0 until count) {
                    if (segment.frequencyHz <= 0.0 || segment.amplitude <= 0.0) {
                        out[offset + i] = 0
                    } else {
                        val env = when {
                            fadeSamples > 0 && i < fadeSamples -> i.toDouble() / fadeSamples
                            fadeSamples > 0 && i >= count - fadeSamples -> (count - 1 - i).toDouble() / fadeSamples
                            else -> 1.0
                        }
                        val sample = sin(2.0 * PI * segment.frequencyHz * i / sampleRateHz)
                        out[offset + i] = (sample * segment.amplitude * env * Short.MAX_VALUE)
                            .toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                            .toShort()
                    }
                }
                offset += count
            }
            return out
        }
    }
}
