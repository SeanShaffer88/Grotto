package com.grotto.sanctuary.settings

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class MushroomPalette(val label: String) {
    MOONPOOL("Moonpool"),
    GROTTO("Deep blue"),
    CYAN("Cyan & indigo"),
    VIOLET("Twilight violet"),
    AMBER("Amber & moss"),
}

enum class Presence(val label: String) {
    SOLO("Solo"),
    CALM("Calm"),
    GATHERING("Gathering"),
}

enum class FrameCap(val label: String, val fps: Int) {
    LOW("30 fps", 30),
    STANDARD("60 fps", 60),
    MAX("Display max", 0),
}

data class GrottoSettings(
    // Creatures
    val axolotl: Boolean = true,
    val spirits: Boolean = true,
    val jellyfish: Boolean = true,
    val minnows: Boolean = true,
    val presence: Presence = Presence.CALM,
    // Environment & light
    val palette: MushroomPalette = MushroomPalette.MOONPOOL,
    val motes: Float = 0.5f,
    val ripples: Float = 0.3f,
    val night: Float = 0.6f,
    val followClock: Boolean = false,
    val glow: Float = 0.65f,
    // Sound
    val soundOn: Boolean = false,
    val water: Float = 0.6f,
    val cavern: Float = 0.35f,
    val rain: Float = 0f,
    val pads: Float = 0.3f,
    val sleepDims: Boolean = true,
    val backgroundAudio: Boolean = true,
    // Display
    val keepScreenOn: Boolean = true,
    val frameCap: FrameCap = FrameCap.STANDARD,
    val hideUi: Boolean = false,
    val dim: Float = 0f,
)

/** Process-wide settings shared by the activity, the renderer threads and the live wallpaper. */
object SettingsStore {
    private var prefs: SharedPreferences? = null
    private val _state = MutableStateFlow(GrottoSettings())
    val state: StateFlow<GrottoSettings> = _state.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("grotto", Context.MODE_PRIVATE)
        prefs = p
        _state.value = read(p)
    }

    fun update(transform: (GrottoSettings) -> GrottoSettings) {
        _state.update(transform)
        prefs?.let { write(it, _state.value) }
    }

    private inline fun <reified E : Enum<E>> SharedPreferences.enumOf(key: String, def: E): E =
        runCatching { enumValueOf<E>(getString(key, def.name)!!) }.getOrDefault(def)

    private fun read(p: SharedPreferences): GrottoSettings {
        val d = GrottoSettings()
        return GrottoSettings(
            axolotl = p.getBoolean("axolotl", d.axolotl),
            spirits = p.getBoolean("spirits", d.spirits),
            jellyfish = p.getBoolean("jellyfish", d.jellyfish),
            minnows = p.getBoolean("minnows", d.minnows),
            presence = p.enumOf("presence", d.presence),
            palette = p.enumOf("palette", d.palette),
            motes = p.getFloat("motes", d.motes),
            ripples = p.getFloat("ripples", d.ripples),
            night = p.getFloat("night", d.night),
            followClock = p.getBoolean("followClock", d.followClock),
            glow = p.getFloat("glow", d.glow),
            soundOn = p.getBoolean("soundOn", d.soundOn),
            water = p.getFloat("water", d.water),
            cavern = p.getFloat("cavern", d.cavern),
            rain = p.getFloat("rain", d.rain),
            pads = p.getFloat("pads", d.pads),
            sleepDims = p.getBoolean("sleepDims", d.sleepDims),
            backgroundAudio = p.getBoolean("backgroundAudio", d.backgroundAudio),
            keepScreenOn = p.getBoolean("keepScreenOn", d.keepScreenOn),
            frameCap = p.enumOf("frameCap", d.frameCap),
            hideUi = p.getBoolean("hideUi", d.hideUi),
            dim = p.getFloat("dim", d.dim),
        )
    }

    private fun write(p: SharedPreferences, s: GrottoSettings) {
        p.edit()
            .putBoolean("axolotl", s.axolotl)
            .putBoolean("spirits", s.spirits)
            .putBoolean("jellyfish", s.jellyfish)
            .putBoolean("minnows", s.minnows)
            .putString("presence", s.presence.name)
            .putString("palette", s.palette.name)
            .putFloat("motes", s.motes)
            .putFloat("ripples", s.ripples)
            .putFloat("night", s.night)
            .putBoolean("followClock", s.followClock)
            .putFloat("glow", s.glow)
            .putBoolean("soundOn", s.soundOn)
            .putFloat("water", s.water)
            .putFloat("cavern", s.cavern)
            .putFloat("rain", s.rain)
            .putFloat("pads", s.pads)
            .putBoolean("sleepDims", s.sleepDims)
            .putBoolean("backgroundAudio", s.backgroundAudio)
            .putBoolean("keepScreenOn", s.keepScreenOn)
            .putString("frameCap", s.frameCap.name)
            .putBoolean("hideUi", s.hideUi)
            .putFloat("dim", s.dim)
            .apply()
    }
}

/**
 * Gentle fade-out timer. Audio and the scene both read [fade]; when it reaches zero the
 * grotto is "asleep" until the user taps the screen.
 */
object SleepTimer {
    private val _endAt = MutableStateFlow(0L)
    val endAt: StateFlow<Long> = _endAt.asStateFlow()
    private val _asleep = MutableStateFlow(false)
    val asleep: StateFlow<Boolean> = _asleep.asStateFlow()

    @Volatile
    private var durationMs = 0L

    fun start(minutes: Int) {
        durationMs = minutes * 60_000L
        _asleep.value = false
        _endAt.value = SystemClock.elapsedRealtime() + durationMs
    }

    fun cancel() {
        _endAt.value = 0L
        durationMs = 0L
    }

    fun wake() {
        _asleep.value = false
    }

    fun remainingMs(): Long {
        val end = _endAt.value
        return if (end == 0L) 0L else (end - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    }

    /** 1 = full volume / brightness, 0 = asleep. Fades over the last few minutes. */
    fun fade(): Float {
        val end = _endAt.value
        if (end == 0L) return if (_asleep.value) 0f else 1f
        val rem = end - SystemClock.elapsedRealtime()
        if (rem <= 0L) {
            _endAt.value = 0L
            _asleep.value = true
            return 0f
        }
        val fadeLen = minOf(180_000L, durationMs / 3).coerceAtLeast(1L)
        if (rem >= fadeLen) return 1f
        val t = rem / fadeLen.toFloat()
        return t * t * (3f - 2f * t)
    }
}
