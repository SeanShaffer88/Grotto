package com.grotto.sanctuary.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import android.media.AudioFormat
import android.media.AudioTrack
import com.grotto.sanctuary.settings.SettingsStore
import com.grotto.sanctuary.settings.SleepTimer
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fully synthesised ambience (no audio files): water lapping with cave drips, a low cavern
 * resonance, soft rain and warm pads, through a small stereo reverb.
 * Each layer follows its own volume slider; the whole mix follows the sleep timer.
 */
object Soundscape {
    private const val SR = 32000

    @Volatile private var thread: Thread? = null
    @Volatile private var stopRequested = false
    private val pendingDrips = AtomicInteger(0)

    @Volatile private var appContext: Context? = null
    /** 1 = we have audio focus, 0.3 = ducking under another app, 0 = paused for a call etc. */
    @Volatile private var focusGain = 1f

    private val ATTRS: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    @Synchronized
    fun start(context: Context) {
        appContext = context.applicationContext
        stopRequested = false
        if (thread?.isAlive == true) return
        thread = Thread({ Engine().run() }, "grotto-audio").apply {
            priority = Thread.MAX_PRIORITY
            isDaemon = true
            start()
        }
    }

    /** Fades out over ~1s, then releases the audio track. */
    fun stop() {
        stopRequested = true
    }

    /** A visual drip landed in the pool. */
    fun drip(@Suppress("UNUSED_PARAMETER") pan: Float) {
        if (thread?.isAlive == true && pendingDrips.get() < 4) pendingDrips.incrementAndGet()
    }

    /** Another app took the audio for good, or headphones were unplugged: switch sound off. */
    private fun yieldSound() {
        focusGain = 0f
        SettingsStore.update { it.copy(soundOn = false) }
    }

    /** Audio focus and "becoming noisy" handling for one playback session. */
    private class FocusGuard(private val ctx: Context) {
        private val am = ctx.getSystemService(AudioManager::class.java)
        private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(ATTRS)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener({ change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> focusGain = 1f
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> focusGain = 0.3f
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> focusGain = 0f
                    AudioManager.AUDIOFOCUS_LOSS -> yieldSound()
                }
            }, Handler(Looper.getMainLooper()))
            .build()
        private val noisy = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) yieldSound()
            }
        }
        private var registered = false

        fun acquire(): Boolean {
            focusGain = 1f
            ContextCompat.registerReceiver(ctx, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
            return am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        fun release() {
            runCatching { am.abandonAudioFocusRequest(request) }
            if (registered) runCatching { ctx.unregisterReceiver(noisy) }
            registered = false
        }
    }

    private class Rng(var s: Int = 0x2F6E2B1) {
        fun next(): Float {
            s = s xor (s shl 13); s = s xor (s ushr 17); s = s xor (s shl 5)
            return (s and 0xFFFFFF) / 8388607.5f - 1f
        }
        fun unit(): Float = (next() + 1f) * 0.5f
    }

    /** Chamberlin state-variable filter, band-pass output. */
    private class Svf(fc: Float, q: Float) {
        var f = 0f; var damp = 1f / q
        var low = 0f; var band = 0f
        init { tune(fc) }
        fun tune(fc: Float) { f = (2f * sin(PI.toFloat() * fc / SR)).coerceAtMost(1.2f) }
        fun bp(x: Float): Float {
            low += f * band
            val high = x - low - damp * band
            band += f * high
            return band
        }
    }

    private class OnePole(fc: Float) {
        private val a = 1f - exp(-2f * PI.toFloat() * fc / SR)
        var y = 0f
        fun lp(x: Float): Float { y += a * (x - y); return y }
    }

    private class Comb(size: Int) {
        private val buf = FloatArray(size); private var i = 0; private var store = 0f
        fun process(x: Float, fb: Float, damp: Float): Float {
            val out = buf[i]
            store = out * (1f - damp) + store * damp
            buf[i] = x + store * fb
            if (++i >= buf.size) i = 0
            return out
        }
    }

    private class Allpass(size: Int) {
        private val buf = FloatArray(size); private var i = 0
        fun process(x: Float): Float {
            val b = buf[i]
            buf[i] = x + b * 0.5f
            if (++i >= buf.size) i = 0
            return b - x
        }
    }

    /** Follows a layer's loudness so every noise layer sits at a predictable level. */
    private class Agc(private val target: Float) {
        var ms = 1e-4f
        var k = 1f / (SR * 0.1f)
        fun gain(l: Float, r: Float): Float {
            ms += ((l * l + r * r) * 0.5f - ms) * k
            return min(200f, target / sqrt(ms + 1e-12f))
        }
    }

    private class DripVoice {
        var active = false; var phase = 0f; var freq = 0f; var rise = 1f; var riseLeft = 0
        var amp = 0f; var decay = 0f; var panL = 0.5f; var panR = 0.5f
    }

    private class Engine {
        val rng = Rng()
        val sine = FloatArray(2048) { sin(it * 2.0 * PI / 2048).toFloat() }
        val warm = FloatArray(2048) {
            val p = it * 2.0 * PI / 2048
            (sin(p) + 0.28 * sin(2 * p) + 0.12 * sin(3 * p) + 0.05 * sin(4 * p)).toFloat() / 1.3f
        }

        // Water
        val waterL = Svf(380f, 1.1f); val waterR = Svf(420f, 1.1f)
        val rumble = OnePole(140f)
        // Cavern
        val cav = arrayOf(Svf(65f, 12f), Svf(98f, 10f), Svf(147f, 9f), Svf(221f, 8f))
        // Rain
        val rainLpL = OnePole(1400f); val rainLpR = OnePole(1400f)
        val rainHiL = OnePole(6500f); val rainHiR = OnePole(6500f)
        var tickEnv = 0f; var tickPan = 0.5f
        val tickDecay = exp(-1f / (SR * 0.0018f))
        // Pads
        val chords = arrayOf(
            intArrayOf(50, 57, 64, 66),   // Dmaj9
            intArrayOf(47, 54, 61, 62),   // Bm(add9)
            intArrayOf(43, 50, 54, 61),   // Gmaj7#11
            intArrayOf(45, 52, 59, 62),   // Asus
        )
        val padPhase = Array(4) { Array(4) { FloatArray(2) } }
        val padInc = Array(4) { c -> Array(4) { n -> FloatArray(2) { o ->
            val hz = 440.0 * 2.0.pow((chords[c][n] - 69) / 12.0) * (if (o == 0) 0.9977 else 1.0023)
            (hz * 2048.0 / SR).toFloat()
        } } }
        val padLpL = OnePole(1100f); val padLpR = OnePole(1100f)
        // Drips
        val voices = Array(6) { DripVoice() }
        // Reverb
        val combsL = intArrayOf(810, 862, 927, 984).map { Comb(it) }
        val combsR = intArrayOf(827, 879, 944, 1001).map { Comb(it) }
        val apL = arrayOf(Allpass(403), Allpass(320)); val apR = arrayOf(Allpass(420), Allpass(337))

        val agcWater = Agc(0.12f); val agcCav = Agc(0.10f); val agcRain = Agc(0.06f)

        var vWater = 0f; var vCav = 0f; var vRain = 0f; var vPads = 0f; var master = 0f
        var tSec = 0.0

        fun run() {
            val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(ATTRS)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SR)
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(max(minBuf, 4096 * 2 * 4))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (e: Exception) {
                return
            }
            val frames = 512
            val out = FloatArray(frames * 2)
            // Pre-roll so the level followers settle before anything is heard.
            repeat(SR / frames) { render(out, frames, warming = true, stopping = false) }
            agcWater.k = 1f / (SR * 6f); agcCav.k = 1f / (SR * 6f); agcRain.k = 1f / (SR * 3f)
            val focus = appContext?.let { FocusGuard(it) }
            if (focus != null && !focus.acquire()) {
                // A call or another app holds the audio right now.
                focus.release()
                track.release()
                yieldSound()
                return
            }
            try {
                track.play()
                while (true) {
                    val stopping = stopRequested
                    render(out, frames, warming = false, stopping = stopping)
                    track.write(out, 0, out.size, AudioTrack.WRITE_BLOCKING)
                    if (stopping && master < 0.0005f) break
                }
            } catch (_: Exception) {
            } finally {
                runCatching { track.stop() }
                track.release()
                focus?.release()
            }
        }

        private fun triggerDrip() {
            val v = voices.firstOrNull { !it.active } ?: return
            v.active = true
            v.phase = 0f
            v.freq = 700f + rng.unit() * 1300f
            val riseTime = 0.03f
            v.riseLeft = (SR * riseTime).toInt()
            v.rise = 1.7f.pow(1f / v.riseLeft)
            v.amp = 0.45f + rng.unit() * 0.3f
            v.decay = exp(-1f / (SR * (0.05f + rng.unit() * 0.05f)))
            val p = rng.unit()
            v.panL = sqrt(1f - p); v.panR = sqrt(p)
        }

        private fun render(out: FloatArray, frames: Int, warming: Boolean, stopping: Boolean) {
            val s = SettingsStore.state.value
            val masterTarget = if (warming || stopping) 0f else SleepTimer.fade() * focusGain
            val tw = s.water; val tc = s.cavern; val tr = s.rain; val tp = s.pads
            val kVol = 1f / (SR * 0.35f)
            val kMaster = 1f / (SR * if (stopping) 0.25f else 0.9f)

            // Slow modulations, updated per block.
            val t = tSec.toFloat()
            fun swell(f: Float, ph: Float): Float {
                val a = 0.5f + 0.5f * sin(2f * PI.toFloat() * f * t + ph)
                return (0.3f + 0.7f * a * a) * (0.75f + 0.25f * sin(2f * PI.toFloat() * 0.041f * t + ph))
            }
            val envL = swell(0.17f, 0f); val envR = swell(0.13f, 1.7f)
            waterL.tune(300f + 260f * envL); waterR.tune(330f + 240f * envR)
            val cg0 = 0.6f + 0.4f * sin(2f * PI.toFloat() * 0.031f * t)
            val cg1 = 0.6f + 0.4f * sin(2f * PI.toFloat() * 0.047f * t + 1f)
            val cg2 = 0.5f + 0.5f * sin(2f * PI.toFloat() * 0.023f * t + 2f)
            val cg3 = 0.4f + 0.4f * sin(2f * PI.toFloat() * 0.061f * t + 3f)
            val drone = 0.6f + 0.4f * sin(2f * PI.toFloat() * 0.05f * t)
            val rainSwell = 0.75f + 0.25f * sin(2f * PI.toFloat() * 0.03f * t)
            val tickRate = (60f + 120f * rainSwell) / SR

            // Chord progression: 16s per chord, 6s crossfade.
            val chordLen = 16.0
            val pos = tSec / chordLen
            val cur = (pos.toLong() % 4).toInt()
            val nxt = (cur + 1) % 4
            val within = ((pos - pos.toLong()) * chordLen).toFloat()
            val xf = ((within - 10f) / 6f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
            val gCur = sqrt(1f - xf); val gNxt = sqrt(xf)
            val padLfo = 0.8f + 0.2f * sin(2f * PI.toFloat() * 0.07f * t)

            if (!warming) {
                var n = pendingDrips.getAndSet(0)
                while (n-- > 0) triggerDrip()
            }
            val spontaneous = (0.12f * (if (tw > 0.05f) 1f else 0f) + 0.5f * tr) / SR

            for (i in 0 until frames) {
                vWater += (tw - vWater) * kVol
                vCav += (tc - vCav) * kVol
                vRain += (tr - vRain) * kVol
                vPads += (tp - vPads) * kVol
                master += (masterTarget - master) * kMaster

                // --- water lapping
                val nw = rng.next()
                var wl = waterL.bp(nw) * envL
                var wr = waterR.bp(rng.next()) * envR
                val rum = rumble.lp(nw) * 0.6f
                wl += rum; wr += rum
                val gw = agcWater.gain(wl, wr)
                wl *= gw; wr *= gw

                // --- cavern resonance
                val nc = rng.next()
                val c0 = cav[0].bp(nc) * cg0; val c1 = cav[1].bp(rng.next()) * cg1
                val c2 = cav[2].bp(nc) * cg2; val c3 = cav[3].bp(rng.next()) * cg3
                val dronePh = ((tSec + i.toDouble() / SR) * 49.0 * 2048.0).toLong().toInt() and 2047
                val d = sine[dronePh] * 0.02f * drone
                var cl = c0 + c2 * 0.7f + c1 * 0.3f + d
                var cr = c1 + c3 * 0.7f + c0 * 0.3f + d
                val gc = agcCav.gain(cl, cr)
                cl *= gc; cr *= gc

                // --- soft rain
                val nl = rng.next(); val nr = rng.next()
                var rl = rainHiL.lp(nl - rainLpL.lp(nl)) * 0.6f * rainSwell
                var rr = rainHiR.lp(nr - rainLpR.lp(nr)) * 0.6f * rainSwell
                if (rng.unit() < tickRate) { tickEnv = 0.6f + rng.unit() * 0.4f; tickPan = rng.unit() }
                if (tickEnv > 0.001f) {
                    val tk = rng.next() * tickEnv
                    rl += tk * (1f - tickPan); rr += tk * tickPan
                    tickEnv *= tickDecay
                }
                val gr = agcRain.gain(rl, rr)
                rl *= gr; rr *= gr

                // --- pads
                var pl = 0f; var pr = 0f
                if (vPads > 0.0005f) {
                    for (c in intArrayOfCurNxt(cur, nxt)) {
                        val g = if (c == cur) gCur else gNxt
                        val ph = padPhase[c]; val inc = padInc[c]
                        for (nIdx in 0 until 4) {
                            for (o in 0 until 2) {
                                var p = ph[nIdx][o] + inc[nIdx][o]
                                if (p >= 2048f) p -= 2048f
                                ph[nIdx][o] = p
                                if (g > 0.001f) {
                                    val v = warm[p.toInt() and 2047] * g
                                    if (o == 0) { pl += v * 0.75f; pr += v * 0.25f } else { pl += v * 0.25f; pr += v * 0.75f }
                                }
                            }
                        }
                    }
                    pl = padLpL.lp(pl) * 0.055f * padLfo
                    pr = padLpR.lp(pr) * 0.055f * padLfo
                }

                // --- drips
                if (!warming && rng.unit() < spontaneous) triggerDrip()
                var dl = 0f; var dr = 0f
                for (v in voices) {
                    if (!v.active) continue
                    v.phase += v.freq * 2048f / SR
                    if (v.phase >= 2048f) v.phase -= 2048f
                    if (v.riseLeft > 0) { v.freq *= v.rise; v.riseLeft-- }
                    val sm = sine[v.phase.toInt() and 2047] * v.amp
                    dl += sm * v.panL; dr += sm * v.panR
                    v.amp *= v.decay
                    if (v.amp < 0.0005f) v.active = false
                }
                val dripVol = max(vWater, vRain * 0.7f) * 0.22f
                dl *= dripVol; dr *= dripVol

                // --- reverb send
                val send = (dl + dr) * 1.4f + (pl + pr) * 0.6f * vPads + (cl + cr) * 0.12f * vCav
                val rin = send * 0.03f
                var wetL = 0f; var wetR = 0f
                for (cb in combsL) wetL += cb.process(rin, 0.84f, 0.3f)
                for (cb in combsR) wetR += cb.process(rin, 0.84f, 0.3f)
                for (ap in apL) wetL = ap.process(wetL)
                for (ap in apR) wetR = ap.process(wetR)

                var l = wl * vWater + cl * vCav + rl * vRain + pl * vPads + dl + wetL * 0.9f
                var r = wr * vWater + cr * vCav + rr * vRain + pr * vPads + dr + wetR * 0.9f
                l *= master; r *= master
                out[i * 2] = softClip(l)
                out[i * 2 + 1] = softClip(r)
            }
            tSec += frames.toDouble() / SR
        }

        private val curNxt = IntArray(2)
        private fun intArrayOfCurNxt(a: Int, b: Int): IntArray { curNxt[0] = a; curNxt[1] = b; return curNxt }

        private fun softClip(x: Float): Float {
            val c = x.coerceIn(-3f, 3f)
            return c * (27f + c * c) / (27f + 9f * c * c)
        }
    }
}
