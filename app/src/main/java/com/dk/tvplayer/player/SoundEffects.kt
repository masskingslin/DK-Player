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
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow

/**
 * "DK Player Ultra" entitlement. Billing is not wired up yet, so [BILLING_ENABLED] is false and
 * everything stays unlocked. When billing is added later: set [BILLING_ENABLED] to true and call
 * [setUltra] with the purchase state — no other code needs to change.
 */
object UltraAccess {
    const val BILLING_ENABLED = false
    const val FREE_BOOST_MAX_PERCENT = 150

    private val _isUltra = MutableStateFlow(!BILLING_ENABLED)
    val isUltra: StateFlow<Boolean> = _isUltra.asStateFlow()

    /** Highest boost % the current plan allows (Ultra: 200, free: 150). */
    fun maxBoostPercent(): Int = if (_isUltra.value) BOOST_MAX_PERCENT else FREE_BOOST_MAX_PERCENT

    fun setUltra(value: Boolean) {
        _isUltra.value = value
        SoundEffectsStore.refresh()
    }
}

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
 * @property nightMode 0 = off, 1..3 = light / medium / strong dynamic-range compression
 *   (quiet dialogue lifted, loud effects tamed).
 * @property fade smooth fade-in on start/resume, fade-out at the end of a track and when the
 *   sleep timer fires.
 */
data class SoundEffectsSettings(
    val boostEnabled: Boolean = true,
    val boostPercent: Int = BOOST_MIN_PERCENT,
    val bassBoost: Int = 0,
    val surround: Int = 0,
    val balance: Float = 0f,
    val mono: Boolean = false,
    val swapChannels: Boolean = false,
    val nightMode: Int = 0,
    val fade: Boolean = false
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

/**
 * Persists [SoundEffectsSettings] (SharedPreferences, same approach as [EqualizerStore]).
 *
 * There is one set of global settings plus optional per-folder profiles: once a profile exists for
 * the folder of the file being played, [state] reflects that profile and every change is written
 * to it instead of the global settings (see [selectFor] / [setFolderProfile]).
 */
object SoundEffectsStore {
    private const val PREFS = "dk_sound_effects"
    private var appContext: Context? = null

    private var global = SoundEffectsSettings()
    private val profiles = mutableMapOf<String, SoundEffectsSettings>()
    private var activeKey: String? = null
    // The user's settings as saved (never reduced by plan limits); `state` is this, gated by plan.
    private var raw = SoundEffectsSettings()

    private val _state = MutableStateFlow(SoundEffectsSettings())
    /** The settings currently in effect (global, or the playing folder's profile). */
    val state: StateFlow<SoundEffectsSettings> = _state.asStateFlow()

    private val _folderKey = MutableStateFlow<String?>(null)
    /** Folder of the local file being played (null for streams / nothing playing). */
    val folderKey: StateFlow<String?> = _folderKey.asStateFlow()

    private val _profileActive = MutableStateFlow(false)
    /** True when [state] is the playing folder's own profile rather than the global settings. */
    val folderProfileActive: StateFlow<Boolean> = _profileActive.asStateFlow()

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val p = prefs() ?: return
        global = SoundEffectsSettings(
            boostEnabled = p.getBoolean("boostEnabled", true),
            boostPercent = p.getInt("boostPercent", BOOST_MIN_PERCENT)
                .coerceIn(BOOST_MIN_PERCENT, BOOST_MAX_PERCENT),
            bassBoost = p.getInt("bass", 0).coerceIn(0, 1000),
            surround = p.getInt("surround", 0).coerceIn(0, 1000),
            balance = p.getFloat("balance", 0f).coerceIn(-1f, 1f),
            mono = p.getBoolean("mono", false),
            swapChannels = p.getBoolean("swap", false),
            nightMode = p.getInt("night", 0).coerceIn(0, 3),
            fade = p.getBoolean("fade", false)
        )
        runCatching {
            val obj = JSONObject(p.getString("profiles", "{}") ?: "{}")
            obj.keys().forEach { key -> profiles[key] = fromJson(obj.getJSONObject(key)) }
        }
        raw = global
        _state.value = gated(raw)
    }

    /** Ultra-only parts (boost above 150 %, night mode, fades) are switched off on the free plan. */
    private fun gated(s: SoundEffectsSettings): SoundEffectsSettings =
        if (UltraAccess.isUltra.value) {
            s
        } else {
            s.copy(
                boostPercent = s.boostPercent.coerceAtMost(UltraAccess.FREE_BOOST_MAX_PERCENT),
                nightMode = 0,
                fade = false
            )
        }

    /** Re-evaluates the plan limits (called when the plan changes). */
    fun refresh() {
        _state.value = gated(raw)
    }

    /** Called whenever a new item starts: picks that folder's profile, or the global settings. */
    fun selectFor(url: String?) {
        val key = if (url != null && url.startsWith("/")) File(url).parent else null
        _folderKey.value = key
        activeKey = key?.takeIf { profiles.containsKey(it) }
        _profileActive.value = activeKey != null
        raw = activeKey?.let { profiles[it] } ?: global
        _state.value = gated(raw)
    }

    /** Turns the playing folder's own sound profile on (copying what is active now) or off. */
    fun setFolderProfile(enabled: Boolean) {
        val key = _folderKey.value ?: return
        if (enabled) {
            profiles[key] = raw
            activeKey = key
        } else {
            profiles.remove(key)
            activeKey = null
            raw = global
            _state.value = gated(raw)
        }
        _profileActive.value = enabled
        persistProfiles()
    }

    fun update(transform: (SoundEffectsSettings) -> SoundEffectsSettings) {
        val next = transform(raw)
        raw = next
        _state.value = gated(next)
        val key = activeKey
        if (key != null) {
            profiles[key] = next
            persistProfiles()
        } else {
            global = next
            persistGlobal()
        }
    }

    fun reset() = update { SoundEffectsSettings() }

    /** For settings backup. */
    fun exportJson(): JSONObject {
        val profilesJson = JSONObject()
        profiles.forEach { (k, v) -> profilesJson.put(k, toJson(v)) }
        return JSONObject().put("global", toJson(global)).put("profiles", profilesJson)
    }

    fun importJson(obj: JSONObject) {
        obj.optJSONObject("global")?.let { global = fromJson(it) }
        obj.optJSONObject("profiles")?.let { po ->
            profiles.clear()
            po.keys().forEach { key -> profiles[key] = fromJson(po.getJSONObject(key)) }
        }
        persistGlobal()
        persistProfiles()
        activeKey = _folderKey.value?.takeIf { profiles.containsKey(it) }
        _profileActive.value = activeKey != null
        raw = activeKey?.let { profiles[it] } ?: global
        _state.value = gated(raw)
    }

    private fun toJson(s: SoundEffectsSettings) = JSONObject()
        .put("boostEnabled", s.boostEnabled).put("boostPercent", s.boostPercent)
        .put("bass", s.bassBoost).put("surround", s.surround)
        .put("balance", s.balance.toDouble()).put("mono", s.mono).put("swap", s.swapChannels)
        .put("night", s.nightMode).put("fade", s.fade)

    private fun fromJson(o: JSONObject) = SoundEffectsSettings(
        boostEnabled = o.optBoolean("boostEnabled", true),
        boostPercent = o.optInt("boostPercent", BOOST_MIN_PERCENT).coerceIn(BOOST_MIN_PERCENT, BOOST_MAX_PERCENT),
        bassBoost = o.optInt("bass", 0).coerceIn(0, 1000),
        surround = o.optInt("surround", 0).coerceIn(0, 1000),
        balance = o.optDouble("balance", 0.0).toFloat().coerceIn(-1f, 1f),
        mono = o.optBoolean("mono", false),
        swapChannels = o.optBoolean("swap", false),
        nightMode = o.optInt("night", 0).coerceIn(0, 3),
        fade = o.optBoolean("fade", false)
    )

    private fun persistGlobal() {
        val s = global
        prefs()?.edit()
            ?.putBoolean("boostEnabled", s.boostEnabled)
            ?.putInt("boostPercent", s.boostPercent)
            ?.putInt("bass", s.bassBoost)
            ?.putInt("surround", s.surround)
            ?.putFloat("balance", s.balance)
            ?.putBoolean("mono", s.mono)
            ?.putBoolean("swap", s.swapChannels)
            ?.putInt("night", s.nightMode)
            ?.putBoolean("fade", s.fade)
            ?.apply()
    }

    private fun persistProfiles() {
        val obj = JSONObject()
        profiles.forEach { (k, v) -> obj.put(k, toJson(v)) }
        prefs()?.edit()?.putString("profiles", obj.toString())?.apply()
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Sample-level processor in the ExoPlayer audio sink: balance, mono mix-down and left/right swap
 * (stereo only) plus the "Night mode" dynamic-range compressor (any channel count). Works on
 * 16-bit PCM; for any other format it deactivates itself, so it can never break playback of
 * float / passthrough audio.
 */
class StereoAudioProcessor : BaseAudioProcessor() {
    @Volatile private var leftGain = 1f
    @Volatile private var rightGain = 1f
    @Volatile private var mono = false
    @Volatile private var swap = false
    @Volatile private var nightLevel = 0

    private var channels = 2
    private var attackCoef = 0.99f
    private var releaseCoef = 0.9999f
    private var smoothCoef = 0.999f
    private var env = 0f
    private var gain = 1f
    private var targetGain = 1f
    private var frameCounter = 0

    fun updateSettings(settings: SoundEffectsSettings) {
        val b = settings.balance.coerceIn(-1f, 1f)
        leftGain = if (b > 0f) 1f - b else 1f
        rightGain = if (b < 0f) 1f + b else 1f
        mono = settings.mono
        swap = settings.swapChannels
        nightLevel = settings.nightMode.coerceIn(0, 3)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.channelCount !in 1..8
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = inputAudioFormat.channelCount
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8000).toFloat()
        attackCoef = exp(-1f / (0.005f * sr))
        releaseCoef = exp(-1f / (0.25f * sr))
        smoothCoef = exp(-1f / (0.02f * sr))
        env = 0f
        gain = 1f
        targetGain = 1f
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val lg = leftGain
        val rg = rightGain
        val doMono = mono
        val doSwap = swap
        val night = nightLevel
        val ch = channels
        val channelOps = ch == 2 && (lg != 1f || rg != 1f || doMono || doSwap)

        if (!channelOps && night == 0) {
            out.put(inputBuffer)
        } else {
            val thresholdDb = NIGHT_THRESHOLD_DB[night]
            val thresholdLin = 10f.pow(thresholdDb / 20f)
            val slope = 1f - 1f / NIGHT_RATIO[night]
            val makeupDb = NIGHT_MAKEUP_DB[night]
            val frameBytes = 2 * ch
            val s = IntArray(8)
            while (inputBuffer.remaining() >= frameBytes) {
                for (c in 0 until ch) s[c] = inputBuffer.short.toInt()
                if (channelOps) {
                    var l = s[0]
                    var r = s[1]
                    if (doMono) {
                        val m = (l + r) / 2
                        l = m
                        r = m
                    } else if (doSwap) {
                        val t = l
                        l = r
                        r = t
                    }
                    s[0] = (l * lg).toInt()
                    s[1] = (r * rg).toInt()
                }
                if (night > 0) {
                    var peak = 0
                    for (c in 0 until ch) peak = maxOf(peak, abs(s[c]))
                    val level = peak / 32768f
                    env = if (level > env) {
                        attackCoef * env + (1f - attackCoef) * level
                    } else {
                        releaseCoef * env + (1f - releaseCoef) * level
                    }
                    if ((frameCounter++ and 31) == 0) {
                        val reductionDb = if (env > thresholdLin) {
                            (thresholdDb - 20f * log10(env)) * slope
                        } else {
                            0f
                        }
                        targetGain = 10f.pow((reductionDb + makeupDb) / 20f)
                    }
                    gain = smoothCoef * gain + (1f - smoothCoef) * targetGain
                    for (c in 0 until ch) s[c] = (s[c] * gain).toInt()
                }
                for (c in 0 until ch) out.putShort(s[c].coerceIn(-32768, 32767).toShort())
            }
            // Never expected (whole frames only), but never drop data if it happens.
            out.put(inputBuffer)
        }
        out.flip()
    }

    private companion object {
        // Index = night mode level (0 = off, unused): light / medium / strong.
        val NIGHT_THRESHOLD_DB = floatArrayOf(0f, -24f, -30f, -36f)
        val NIGHT_RATIO = floatArrayOf(1f, 2f, 3f, 4f)
        val NIGHT_MAKEUP_DB = floatArrayOf(0f, 3f, 6f, 9f)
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
