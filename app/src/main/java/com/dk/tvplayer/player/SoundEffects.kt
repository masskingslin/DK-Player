@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.dk.tvplayer.player

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Virtualizer
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import kotlin.math.log10

/** Upper end of the volume boost range: 200 % == +6 dB of software gain on top of the system volume. */
const val BOOST_MAX_PERCENT = 200
const val BOOST_MIN_PERCENT = 100

/**
 * Everything on the "Sound boost & effects" sheet.
 *
 * @property boostEnabled master switch for going past 100 % volume.
 * @property boostPercent 100..200. Applied as software gain on top of the system volume.
 * @property bassBoost 0..1000 (0 = off), Android BassBoost effect strength.
 * @property surround 0..1000 (0 = off), Android Virtualizer ("surround / widen") strength.
 * @property balance -1 (left only) .. +1 (right only), 0 = centred.
 * @property mono mix both channels down to one (useful with one earbud or a mono speaker).
 * @property swapChannels swap left and right.
 */
data class SoundEffectsSettings(
    val boostEnabled: Boolean = true,
    val boostPercent: Int = BOOST_MIN_PERCENT,
    val bassBoost: Int = 0,
    val surround: Int = 0,
    val balance: Float = 0f,
    val mono: Boolean = false,
    val swapChannels: Boolean = false
) {
    /** Extra gain in dB that the boost adds (0 when boost is off or at 100 %). */
    val boostGainDb: Float
        get() = if (!boostEnabled || boostPercent <= BOOST_MIN_PERCENT) {
            0f
        } else {
            (20.0 * log10(boostPercent.coerceAtMost(BOOST_MAX_PERCENT) / 100.0)).toFloat()
        }

    val isNeutral: Boolean
        get() = balance == 0f && !mono && !swapChannels
}

/** Persists [SoundEffectsSettings] (SharedPreferences, same approach as [EqualizerStore]). */
object SoundEffectsStore {
    private const val PREFS = "dk_sound_effects"
    private var appContext: Context? = null

    private val _state = MutableStateFlow(SoundEffectsSettings())
    val state: StateFlow<SoundEffectsSettings> = _state.asStateFlow()

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val p = prefs() ?: return
        _state.value = SoundEffectsSettings(
            boostEnabled = p.getBoolean("boostEnabled", true),
            boostPercent = p.getInt("boostPercent", BOOST_MIN_PERCENT)
                .coerceIn(BOOST_MIN_PERCENT, BOOST_MAX_PERCENT),
            bassBoost = p.getInt("bass", 0).coerceIn(0, 1000),
            surround = p.getInt("surround", 0).coerceIn(0, 1000),
            balance = p.getFloat("balance", 0f).coerceIn(-1f, 1f),
            mono = p.getBoolean("mono", false),
            swapChannels = p.getBoolean("swap", false)
        )
    }

    fun update(transform: (SoundEffectsSettings) -> SoundEffectsSettings) {
        _state.value = transform(_state.value)
        val s = _state.value
        prefs()?.edit()
            ?.putBoolean("boostEnabled", s.boostEnabled)
            ?.putInt("boostPercent", s.boostPercent)
            ?.putInt("bass", s.bassBoost)
            ?.putInt("surround", s.surround)
            ?.putFloat("balance", s.balance)
            ?.putBoolean("mono", s.mono)
            ?.putBoolean("swap", s.swapChannels)
            ?.apply()
    }

    fun reset() = update { SoundEffectsSettings() }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Channel processor that sits in the ExoPlayer audio sink: balance, mono mix-down and
 * left/right swap on 16-bit stereo PCM. For any other format it deactivates itself, so it can
 * never break playback of surround / float / passthrough audio.
 */
class StereoAudioProcessor : BaseAudioProcessor() {
    @Volatile private var leftGain = 1f
    @Volatile private var rightGain = 1f
    @Volatile private var mono = false
    @Volatile private var swap = false

    fun updateSettings(settings: SoundEffectsSettings) {
        val b = settings.balance.coerceIn(-1f, 1f)
        leftGain = if (b > 0f) 1f - b else 1f
        rightGain = if (b < 0f) 1f + b else 1f
        mono = settings.mono
        swap = settings.swapChannels
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount == 2) {
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val lg = leftGain
        val rg = rightGain
        val doMono = mono
        val doSwap = swap
        if (lg == 1f && rg == 1f && !doMono && !doSwap) {
            out.put(inputBuffer)
        } else {
            while (inputBuffer.remaining() >= 4) {
                var l = inputBuffer.short.toInt()
                var r = inputBuffer.short.toInt()
                if (doMono) {
                    val m = (l + r) / 2
                    l = m
                    r = m
                } else if (doSwap) {
                    val t = l
                    l = r
                    r = t
                }
                l = (l * lg).toInt().coerceIn(-32768, 32767)
                r = (r * rg).toInt().coerceIn(-32768, 32767)
                out.putShort(l.toShort())
                out.putShort(r.toShort())
            }
            // Never expected (frames are 4 bytes), but never drop data if it happens.
            out.put(inputBuffer)
        }
        out.flip()
    }
}

/**
 * Applies [SoundEffectsStore] to a player: pushes balance/mono/swap into the
 * [StereoAudioProcessor] and keeps the BassBoost / Virtualizer effects attached to the
 * player's audio session. The volume boost itself is folded into [ReplayGain] (they share one
 * LoudnessEnhancer, so they must be computed together).
 */
class SoundEffectsController(
    private val player: ExoPlayer,
    private val stereo: StereoAudioProcessor
) {
    private var bass: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var session = 0

    fun apply() {
        val s = SoundEffectsStore.state.value
        stereo.updateSettings(s)

        val id = player.audioSessionId
        if (id == 0) return
        if (id != session) {
            releaseEffects()
            session = id
        }

        if (s.bassBoost > 0) {
            if (bass == null) bass = runCatching { BassBoost(0, id) }.getOrNull()
            bass?.let { fx ->
                runCatching {
                    if (fx.strengthSupported) fx.setStrength(s.bassBoost.toShort())
                    fx.setEnabled(true)
                }
            }
        } else {
            bass?.let { runCatching { it.setEnabled(false) } }
        }

        if (s.surround > 0) {
            if (virtualizer == null) virtualizer = runCatching { Virtualizer(0, id) }.getOrNull()
            virtualizer?.let { fx ->
                runCatching {
                    if (fx.strengthSupported) fx.setStrength(s.surround.toShort())
                    fx.setEnabled(true)
                }
            }
        } else {
            virtualizer?.let { runCatching { it.setEnabled(false) } }
        }
    }

    private fun releaseEffects() {
        runCatching { bass?.release() }
        runCatching { virtualizer?.release() }
        bass = null
        virtualizer = null
    }

    fun release() {
        releaseEffects()
        session = 0
    }
}
