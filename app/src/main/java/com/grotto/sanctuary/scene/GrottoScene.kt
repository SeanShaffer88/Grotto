package com.grotto.sanctuary.scene

import com.grotto.sanctuary.settings.GrottoSettings
import com.grotto.sanctuary.settings.MushroomPalette
import com.grotto.sanctuary.settings.Presence
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val TAU = (PI * 2).toFloat()

/**
 * The whole grotto, rendered in software into a small pixel buffer that is later scaled up
 * with nearest-neighbour sampling. Everything is procedural: no bitmaps are shipped.
 *
 * Not thread-safe: owned by a single render thread.
 */
class GrottoScene(val w: Int, val h: Int) {
    val buf = PixelBuffer(w, h)
    private val px = buf.px
    private val bg = IntArray(w * h)

    /** Waterline: everything below is the reflective pool. */
    val wl: Int = (h * 0.56f).toInt()
    private val wh: Int = h - wl

    /** Layout box so landscape screens keep the composition centred. */
    private val layoutW: Float = min(w.toFloat(), h * 0.75f)
    private val layoutX0: Float = (w - layoutW) * 0.5f
    /** Portrait-equivalent width used to size things. */
    private val unit: Float = min(w.toFloat(), h * 0.5625f)
    private val k: Float = unit / 216f

    var time = 0f
    var onDrip: ((Float) -> Unit)? = null

    private val rnd = Random(20261204)
    private var pal: ScenePalette = Palettes.of(MushroomPalette.GROTTO)
    private var builtPalette: MushroomPalette? = null
    private var builtNight = -1f
    private var builtGlow = -1f
    private var night = 0.6f
    private var glowK = 1f
    private var ripplesK = 0.3f
    private var rainK = 0f
    private var fog = 0
    private val waterBase = IntArray(wh)
    private val streak = FloatArray(128 * 64)

    private val mushrooms = ArrayList<Mushroom>()
    private val tips = ArrayList<Glint>()
    private val buds = ArrayList<Glint>()
    private val pads = ArrayList<Pad>()
    private val ripples = ArrayList<Ripple>()
    private val drips = ArrayList<Drip>()
    private val motes = ArrayList<Mote>()
    private val burst = ArrayList<Mote>()
    private val jellies = ArrayList<Jelly>()
    private val spirits = ArrayList<Spirit>()
    private val axolotls = ArrayList<Axolotl>()
    private val schools = ArrayList<School>()
    private val shimmer = ArrayList<Shimmer>()
    private var raftSpirits = 0
    private var creatureKey = ""

    private val raftX = lx(0.50f)
    private val raftY = wl + wh * 0.17f
    private val raftW = unit * 0.22f

    private fun lx(u: Float) = layoutX0 + u * layoutW

    init {
        for (j in 0 until 64) for (i in 0 until 128) {
            val a = Noise.value(i * 0.125f, j * 0.5f, 91, 16, 32)
            val b = Noise.value(i * 0.25f, j * 1.0f, 92, 32, 64)
            streak[j * 128 + i] = a * 0.7f + b * 0.3f
        }
        layoutMushrooms()
        layoutPads()
        repeat(max(30, w / 3)) {
            val dv = rnd.nextFloat()
            shimmer.add(Shimmer(rnd.nextFloat() * w, wl + 2f + wh * dv * dv * 0.95f, rnd.nextFloat() * TAU, 0.5f + rnd.nextFloat() * 1.2f))
        }
    }

    // ------------------------------------------------------------------ settings

    fun applySettings(s: GrottoSettings, clockNight: Float) {
        val n = if (s.followClock) clockNight else s.night
        if (s.palette != builtPalette || abs(n - builtNight) > 0.025f || abs(s.glow - builtGlow) > 0.02f) {
            pal = Palettes.of(s.palette)
            night = n
            glowK = (0.5f + 0.9f * s.glow) * (0.85f + 0.3f * night)
            buildBackground()
            builtPalette = s.palette
            builtNight = n
            builtGlow = s.glow
        }
        ripplesK = s.ripples
        rainK = if (s.soundOn) s.rain else 0f

        val key = "${s.axolotl}${s.spirits}${s.jellyfish}${s.minnows}${s.presence}"
        if (key != creatureKey) {
            creatureKey = key
            populate(s)
        }
        val target = (s.motes * 110f).roundToInt()
        while (motes.size < target) motes.add(newMote(anywhere = true))
        while (motes.size > target) motes.removeAt(motes.size - 1)
    }

    private fun populate(s: GrottoSettings) {
        val p = s.presence
        axolotls.clear(); jellies.clear(); spirits.clear(); schools.clear()
        if (s.axolotl) repeat(if (p == Presence.GATHERING) 2 else 1) { axolotls.add(Axolotl(rnd.nextFloat() * TAU, rnd.nextFloat() * TAU, 0.8f + it * 0.35f)) }
        if (s.jellyfish) repeat(when (p) { Presence.SOLO -> 1; Presence.CALM -> 3; Presence.GATHERING -> 6 }) {
            jellies.add(Jelly(lx(0.15f + rnd.nextFloat() * 0.7f), h * (0.12f + rnd.nextFloat() * 0.38f), (3f + rnd.nextFloat() * 2.5f) * k.coerceAtLeast(0.8f), rnd.nextInt(3), rnd.nextFloat() * TAU))
        }
        raftSpirits = if (!s.spirits) 0 else if (p == Presence.SOLO) 1 else 2
        if (s.spirits) repeat(when (p) { Presence.SOLO -> 0; Presence.CALM -> 2; Presence.GATHERING -> 4 }) {
            spirits.add(Spirit(lx(0.22f + rnd.nextFloat() * 0.56f), h * (0.24f + rnd.nextFloat() * 0.24f), rnd.nextFloat() * TAU))
        }
        if (s.minnows) {
            val (count, size) = when (p) { Presence.SOLO -> 1 to 5; Presence.CALM -> 2 to 7; Presence.GATHERING -> 3 to 9 }
            repeat(count) { schools.add(School(size, rnd.nextFloat() * TAU, rnd.nextFloat() * TAU, 0.8f + rnd.nextFloat() * 0.5f, if (it % 2 == 0) 1f else -1f, it % 3)) }
        }
    }

    // ------------------------------------------------------------------ static layout

    private fun layoutMushrooms() {
        // baseU, baseV, capU, capV, radius (of unit), stem width, tone, depth
        val defs = arrayOf(
            floatArrayOf(0.45f, 0.520f, 0.45f, 0.460f, 0.022f, 0.8f, 1f, 0.40f),
            floatArrayOf(0.39f, 0.520f, 0.38f, 0.430f, 0.020f, 0.8f, 0f, 0.40f),
            floatArrayOf(0.88f, 0.530f, 0.88f, 0.370f, 0.022f, 0.8f, 2f, 0.50f),
            floatArrayOf(0.76f, 0.500f, 0.76f, 0.180f, 0.028f, 0.9f, 1f, 0.55f),
            floatArrayOf(0.31f, 0.530f, 0.32f, 0.430f, 0.028f, 1.0f, 2f, 0.60f),
            floatArrayOf(0.15f, 0.550f, 0.17f, 0.235f, 0.030f, 1.0f, 0f, 0.65f),
            floatArrayOf(0.36f, 0.555f, 0.36f, 0.520f, 0.016f, 0.7f, 2f, 0.65f),
            floatArrayOf(0.62f, 0.556f, 0.63f, 0.510f, 0.018f, 0.7f, 2f, 0.70f),
            floatArrayOf(0.10f, 0.560f, 0.12f, 0.170f, 0.045f, 1.4f, 0f, 0.75f),
            floatArrayOf(0.08f, 0.560f, 0.08f, 0.300f, 0.055f, 1.6f, 0f, 0.82f),
            floatArrayOf(0.80f, 0.560f, 0.78f, 0.270f, 0.055f, 1.5f, 1f, 0.85f),
            floatArrayOf(0.27f, 0.552f, 0.29f, 0.470f, 0.045f, 1.3f, 2f, 0.85f),
            floatArrayOf(0.74f, 0.560f, 0.70f, 0.400f, 0.060f, 1.6f, 0f, 0.90f),
            floatArrayOf(0.20f, 0.556f, 0.22f, 0.400f, 0.075f, 1.8f, 2f, 0.92f),
            floatArrayOf(0.67f, 0.562f, 0.55f, 0.300f, 0.150f, 3.0f, 0f, 1.00f), // the great cap
        )
        for (d in defs) {
            val r = d[4] * unit * 1.25f
            mushrooms.add(
                Mushroom(
                    bx = lx(d[0]), by = d[1] * h, cx = lx(d[2]), cy = d[3] * h,
                    r = r, stemW = max(1f, d[5] * k * 2.0f), tone = d[6].toInt(), depth = d[7],
                    phase = rnd.nextFloat() * TAU, sway = 0.5f + r * 0.03f,
                )
            )
        }
    }

    private fun layoutPads() {
        // u, depth in water (0..1), radius (of unit), tone, ring
        val defs = arrayOf(
            floatArrayOf(0.10f, 0.30f, 0.040f, 0f, 0f),
            floatArrayOf(0.62f, 0.34f, 0.035f, 1f, 0f),
            floatArrayOf(0.84f, 0.44f, 0.050f, 2f, 0f),
            floatArrayOf(0.20f, 0.40f, 0.055f, 2f, 0f),
            floatArrayOf(0.40f, 0.44f, 0.075f, 0f, 1f),
            floatArrayOf(0.22f, 0.62f, 0.100f, 2f, 0f),
            floatArrayOf(0.78f, 0.68f, 0.085f, 1f, 0f),
            floatArrayOf(0.09f, 0.76f, 0.070f, 0f, 0f),
            floatArrayOf(0.30f, 0.97f, 0.090f, 1f, 0f),
            floatArrayOf(0.56f, 0.90f, 0.220f, 0f, 0f),
        )
        for (d in defs) {
            val dv = d[1]
            pads.add(
                Pad(
                    x = lx(d[0]), y = wl + wh * dv, rx = d[2] * unit, flat = 0.28f + 0.14f * dv,
                    tone = d[3].toInt(), ring = d[4] > 0.5f, phase = rnd.nextFloat() * TAU,
                    notch = rnd.nextFloat() * TAU,
                )
            )
        }
    }

    // ------------------------------------------------------------------ background

    private fun buildBackground() {
        val r = Random(7)
        val amb = 1.15f - 0.5f * night
        val voidC = Col.mul(Col.opaque(0x02030A), amb)
        val deep = Col.mul(Col.opaque(0x060A1A), amb)
        val mid = Col.mul(Col.opaque(0x0B1228), amb)
        val high = Col.mul(Col.opaque(0x131D3E), amb)
        fog = deep
        val leaves = IntArray(4) { Col.mul(pal.foliage[it], amb) }
        val tunnel = Col.mul(Col.lerp(Col.opaque(0x1A1440), pal.tunnel, night), amb * 0.85f)

        // Cave rock: flat posterised shapes (no dither), darkest at the ceiling and in the tunnel throat.
        for (y in 0 until wl) {
            val v = y / wl.toFloat()
            val row = y * w
            for (x in 0 until w) {
                val u = (x - layoutX0) / layoutW
                val n1 = Noise.fbm(x * 0.03f, y * 0.03f, 3, 1)
                val n2 = Noise.fbm(x * 0.075f + 31f, y * 0.055f + 17f, 3, 2)
                val cxu = 0.5f + 0.05f * sin(v * 4f)
                val open = 0.16f + 0.28f * v * v + 0.08f * v
                val dxn = abs(u - cxu) / open
                val wall = smooth(0.7f, 1.3f, dxn + (n1 - 0.5f) * 0.8f)
                val lvl = wall * (0.3f + 0.7f * n2) + (1f - wall) * (0.1f + 0.3f * n2 * v)
                bg[row + x] = when {
                    v < 0.02f + (n1 - 0.3f) * 0.3f -> voidC
                    lvl > 0.64f -> high
                    lvl > 0.45f -> mid
                    lvl > 0.25f -> deep
                    dxn < 0.6f && v > 0.45f && n2 > 0.58f -> tunnel
                    else -> voidC
                }
            }
        }

        // Dark trunks standing in the throat of the cave.
        repeat(4) {
            val cx = lx(0.36f + r.nextFloat() * 0.28f)
            val top = h * (0.18f + r.nextFloat() * 0.2f)
            val wd = (2.5f + r.nextFloat() * 3f) * k.coerceAtLeast(0.8f)
            for (y in top.toInt() until wl) {
                val bend = sin(y * 0.03f + it) * 1.2f
                val x0 = (cx - wd * 0.5f + bend).toInt(); val x1 = (cx + wd * 0.5f + bend).toInt()
                for (x in x0..x1) if (x in 0 until w) bg[y * w + x] = if (x == x0) deep else voidC
            }
        }

        // Pale hanging roots: wide, tapering, gently wavy.
        tips.clear()
        repeat(max(6, w / 22)) {
            val x0 = lx(-0.05f + r.nextFloat() * 1.1f)
            val y0 = r.nextFloat() * h * 0.06f
            val len = h * (0.08f + r.nextFloat() * 0.2f)
            val ph = r.nextFloat() * TAU
            val w0 = (1.5f + r.nextFloat() * 3f) * k.coerceAtLeast(0.8f)
            val col = Col.lerp(mid, high, 0.4f + r.nextFloat() * 0.6f)
            val lit = Col.lerp(col, leaves[1], 0.5f)
            var lastX = x0; var lastY = y0
            for (i in 0 until len.toInt()) {
                val y = (y0 + i).toInt()
                if (y >= wl) break
                val f = i / len
                val cx = x0 + sin(i * 0.06f + ph) * 4f * f + sin(i * 0.17f + ph * 2f) * 1.2f
                val half = max(0.5f, w0 * (1f - f * 0.8f) * 0.5f)
                val xa = (cx - half).roundToInt(); val xb = max(xa, (cx + half).roundToInt() - 1)
                for (x in xa..xb) if (x in 0 until w) bg[y * w + x] = if (x == xa && xb > xa) lit else col
                lastX = cx; lastY = y.toFloat()
            }
            tips.add(Glint(lastX, lastY, r.nextFloat() * TAU, pal.caps[0].bright))
        }

        // Leaf masses: ragged, posterised, full of holes.
        buds.clear()
        class Clump(val x: Float, val y: Float, val rad: Float, val accent: Boolean)
        val clumps = ArrayList<Clump>()
        fun clumpRow(u0: Float, u1: Float, v0: Float, v1: Float, n: Int, size: Float, accent: Boolean = false) {
            repeat(n) {
                clumps.add(Clump(lx(u0 + r.nextFloat() * (u1 - u0)), h * (v0 + r.nextFloat() * (v1 - v0)), size * unit * (0.6f + r.nextFloat() * 0.6f), accent))
            }
        }
        clumpRow(-0.12f, 0.06f, 0.08f, 0.50f, 10, 0.08f)
        clumpRow(0.86f, 1.12f, 0.08f, 0.50f, 12, 0.09f)
        clumpRow(0.70f, 1.05f, 0.40f, 0.56f, 9, 0.08f)
        clumpRow(-0.05f, 0.26f, 0.46f, 0.56f, 6, 0.06f)
        clumpRow(0.10f, 0.36f, 0.50f, 0.565f, 6, 0.045f, accent = true)
        val accentTones = intArrayOf(Col.mul(pal.caps[2].dark, amb * 0.8f), Col.mul(pal.caps[2].dark, amb * 1.2f), Col.mul(pal.caps[2].mid, amb * 0.85f), Col.mul(pal.caps[2].bright, amb * 0.8f))
        for (c in clumps) {
            val tones = if (c.accent) accentTones else leaves
            val subs = Array(6) { floatArrayOf(c.x + (r.nextFloat() - 0.5f) * c.rad * 1.5f, c.y + (r.nextFloat() - 0.5f) * c.rad * 0.8f, c.rad * (0.45f + r.nextFloat() * 0.45f)) }
            val top = c.y - c.rad
            val x0 = max(0, (c.x - c.rad * 1.6f).toInt()); val x1 = min(w - 1, (c.x + c.rad * 1.6f).toInt())
            val y0 = max(0, (c.y - c.rad * 1.3f).toInt()); val y1 = min(wl - 1, (c.y + c.rad * 1.3f).toInt())
            for (y in y0..y1) for (x in x0..x1) {
                var inside = false
                for (s in subs) {
                    val dx = x - s[0]; val dy = (y - s[1]) * 1.25f
                    if (dx * dx + dy * dy < s[2] * s[2]) { inside = true; break }
                }
                if (!inside) continue
                val leaf = Noise.value(x * 0.5f, y * 0.6f, 5) * 0.6f + Noise.value(x * 0.18f, y * 0.18f, 6) * 0.4f
                if (leaf < 0.34f) continue
                val light = 0.15f + 0.6f * (1f - ((y - top) / (c.rad * 2f)).coerceIn(0f, 1f)) + (leaf - 0.5f) * 0.9f
                bg[y * w + x] = tones[(light * 4f).toInt().coerceIn(0, 3)]
            }
            repeat(2 + r.nextInt(4)) {
                val tone = if (c.accent || r.nextFloat() < 0.3f) 2 else if (r.nextFloat() < 0.5f) 0 else 1
                buds.add(Glint(c.x + (r.nextFloat() - 0.5f) * c.rad * 2f, c.y + (r.nextFloat() - 0.6f) * c.rad * 1.4f, r.nextFloat() * TAU, pal.caps[tone].bright))
            }
        }

        // Tight halos, baked: the most expensive pixels and they barely move.
        val bgBuf = PixelBuffer(w, h, bg)
        for (m in mushrooms) {
            val dim = 0.5f + 0.5f * m.depth
            bgBuf.glow(m.cx, m.cy + m.r * 0.15f, m.r * 1.55f + 3f, pal.caps[m.tone].glow, 0.38f * glowK * dim, squash = 0.75f)
        }

        for (d in 0 until wh) {
            val df = d / wh.toFloat()
            waterBase[d] = Col.lerp(Col.mul(Col.opaque(0x060B1C), amb), Col.mul(Col.opaque(0x010206), amb), df.pow(0.6f))
        }
    }

    private fun smooth(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    // ------------------------------------------------------------------ simulation

    fun tap(x: Float, y: Float) {
        if (y >= wl) {
            ripples.add(Ripple(x, y, 0f, 5f, 6f * k.coerceAtLeast(0.7f)))
            onDrip?.invoke((x / w) * 2f - 1f)
        } else {
            repeat(10) {
                val a = rnd.nextFloat() * TAU
                val sp = 4f + rnd.nextFloat() * 10f
                burst.add(Mote(x, y, cos(a) * sp, sin(a) * sp - 4f, if (it % 4 == 0) 1 else 0, rnd.nextFloat() * TAU, 3f + rnd.nextFloat() * 3f, moteColor(if (it % 4 == 0) 1 else 0)))
            }
        }
    }

    fun update(dt: Float) {
        time += dt
        val t = time

        for (m in motes) {
            if (m.kind == 1) {
                m.vx += sin(t * 0.37f + m.phase) * 0.9f * dt
                m.x += cos(m.vx) * m.vy * dt
                m.y += sin(m.vx) * m.vy * 0.6f * dt
                if (m.x < 0 || m.x > w || m.y < h * 0.1f || m.y > wl - 2) {
                    m.vx = atan2(h * 0.4f - m.y, w * 0.5f - m.x)
                }
            } else {
                m.x += (m.vx + sin(t * 0.5f + m.phase) * 1.5f) * dt
                m.y += m.vy * dt
                if (m.y < 1f || m.x < -2f || m.x > w + 2f) respawnMote(m)
            }
        }
        var i = burst.size - 1
        while (i >= 0) {
            val m = burst[i]
            m.x += m.vx * dt; m.y += m.vy * dt
            m.vx *= 1f - 1.2f * dt; m.vy = m.vy * (1f - 1.2f * dt) - 3f * dt
            m.life -= dt
            if (m.life <= 0f) burst.removeAt(i)
            i--
        }

        for (j in jellies) {
            val pulse = sin(t * 1.3f + j.phase)
            val thrust = max(0f, pulse).let { it * it }
            j.y -= (0.7f + thrust * 3.2f) * k.coerceAtLeast(0.7f) * dt
            j.x += sin(t * 0.17f + j.phase) * 1.2f * dt
            val target = if (j.y < h * 0.1f) 0f else 1f
            j.alpha += (target - j.alpha) * min(1f, dt * 0.4f)
            if (j.y < h * 0.04f && j.alpha < 0.05f) {
                j.y = h * (0.35f + rnd.nextFloat() * 0.18f)
                j.x = lx(0.12f + rnd.nextFloat() * 0.76f)
                j.alpha = 0f
            }
        }

        for (s in spirits) {
            s.x = s.ax + sin(t * 0.09f + s.phase) * layoutW * 0.1f + sin(t * 0.23f + s.phase * 2f) * 3f
            s.y = s.ay + sin(t * 0.31f + s.phase) * 4f
            s.alpha = (0.6f + sin(t * 0.04f + s.phase) * 1.4f).coerceIn(0f, 1f)
        }

        for (a in axolotls) {
            val sp = a.speed
            val hx = lx(0.5f + 0.36f * sin(t * 0.03f * sp + a.ph))
            val hy = wl + wh * (0.5f + 0.3f * sin(t * 0.071f * sp + a.ph2))
            if (!a.placed) { for (s in 0 until Axolotl.N) { a.xs[s] = hx; a.ys[s] = hy + s } ; a.placed = true }
            a.xs[0] = hx; a.ys[0] = hy
            val spacing = 3.4f * k.coerceAtLeast(0.8f)
            for (s in 1 until Axolotl.N) {
                val dx = a.xs[s] - a.xs[s - 1]; val dy = a.ys[s] - a.ys[s - 1]
                val d = max(0.0001f, hypot(dx, dy))
                a.xs[s] = a.xs[s - 1] + dx / d * spacing
                a.ys[s] = a.ys[s - 1] + dy / d * spacing
            }
            a.surfaceTimer -= dt
            if (a.surfaceTimer <= 0f) {
                a.surfaceTimer = 9f + rnd.nextFloat() * 14f
                ripples.add(Ripple(hx, hy - 2f, 0f, 4f, 4.5f * k.coerceAtLeast(0.7f)))
            }
        }

        i = ripples.size - 1
        while (i >= 0) {
            val r = ripples[i]
            r.age += dt
            if (r.age >= r.life) ripples.removeAt(i)
            i--
        }
        val rippleRate = 0.03f + ripplesK * 0.45f
        if (rnd.nextFloat() < rippleRate * dt && ripples.size < 24) {
            ripples.add(Ripple(rnd.nextFloat() * w, wl + wh * (0.05f + rnd.nextFloat() * 0.9f), 0f, 4f + rnd.nextFloat() * 2f, (3.5f + rnd.nextFloat() * 3f) * k.coerceAtLeast(0.7f)))
        }

        val dripRate = 0.05f + rainK * 1.4f + ripplesK * 0.08f
        if (tips.isNotEmpty() && rnd.nextFloat() < dripRate * dt && drips.size < 12) {
            val tip = tips[rnd.nextInt(tips.size)]
            drips.add(Drip(tip.x, tip.y + 1f, 0f, wl + wh * (0.04f + rnd.nextFloat() * 0.6f)))
        }
        i = drips.size - 1
        while (i >= 0) {
            val d = drips[i]
            d.vy += 90f * k.coerceAtLeast(0.7f) * dt
            d.y += d.vy * dt
            if (d.y >= d.target) {
                ripples.add(Ripple(d.x, d.target, 0f, 4.5f, 5f * k.coerceAtLeast(0.7f)))
                onDrip?.invoke((d.x / w) * 2f - 1f)
                drips.removeAt(i)
            }
            i--
        }
    }

    private fun moteColor(kind: Int): Int = when (kind) {
        1 -> Col.opaque(0xFFC36A)
        2 -> Col.opaque(0xE6A8FF)
        else -> if (rnd.nextFloat() < 0.5f) Col.opaque(0xBFEFFF) else Col.opaque(0x8FC8FF)
    }

    private fun newMote(anywhere: Boolean): Mote {
        val roll = rnd.nextFloat()
        val kind = if (roll < 0.68f) 0 else if (roll < 0.88f) 1 else 2
        val m = Mote(0f, 0f, 0f, 0f, kind, rnd.nextFloat() * TAU, Float.MAX_VALUE, moteColor(kind))
        respawnMote(m)
        if (anywhere) m.y = h * 0.05f + rnd.nextFloat() * (wl - h * 0.05f - 3f)
        if (kind == 1) { m.vx = rnd.nextFloat() * TAU; m.vy = (2.5f + rnd.nextFloat() * 2.5f) * k.coerceAtLeast(0.7f) }
        return m
    }

    private fun respawnMote(m: Mote) {
        if (m.kind != 1 && tips.isNotEmpty() && rnd.nextFloat() < 0.55f) {
            val tip = tips[rnd.nextInt(tips.size)]
            m.x = tip.x + (rnd.nextFloat() - 0.5f) * 4f
            m.y = tip.y + rnd.nextFloat() * h * 0.12f
            m.vx = (rnd.nextFloat() - 0.5f) * 0.6f
            m.vy = -(0.4f + rnd.nextFloat() * 1.2f) * k.coerceAtLeast(0.7f)
            return
        }
        m.x = rnd.nextFloat() * w
        m.y = wl - 2f - rnd.nextFloat() * h * 0.2f
        m.vx = (rnd.nextFloat() - 0.5f) * 1.5f
        m.vy = -(1.2f + rnd.nextFloat() * 3.5f) * k.coerceAtLeast(0.7f)
    }

    // ------------------------------------------------------------------ rendering

    fun render() {
        System.arraycopy(bg, 0, px, 0, w * wl)
        val t = time

        for (g in tips) {
            val b = 0.5f + 0.5f * sin(t * 0.6f + g.phase)
            buf.add(g.x.toInt(), g.y.toInt(), g.color, 0.25f + 0.6f * b)
            if (b > 0.75f) buf.glow(g.x + 0.5f, g.y + 0.5f, 3f, g.color, 0.3f * glowK * (b - 0.75f) * 4f)
        }
        for (m in mushrooms) drawMushroom(m)
        for (g in buds) {
            val b = 0.5f + 0.5f * sin(t * 0.45f + g.phase)
            buf.glow(g.x, g.y, 3.5f * k.coerceAtLeast(0.8f), g.color, 0.35f * b * glowK)
            buf.set(g.x.toInt(), g.y.toInt(), g.color)
        }
        for (j in jellies) drawJelly(j)
        for (s in spirits) if (s.alpha > 0.02f) {
            val wisp = ((t * 2f + s.phase).toInt() and 1) == 0
            buf.glow(s.x, s.y, 8f, SPIRIT_GLOW, 0.22f * s.alpha)
            drawSprite(if (wisp) FLOAT_A else FLOAT_B, s.x.roundToInt() - 2, s.y.roundToInt() - 3, blink(s.phase), s.alpha)
        }
        for (m in motes) drawMote(m)
        for (m in burst) drawMote(m)

        reflect()

        for (a in axolotls) drawAxolotl(a)
        for (sc in schools) drawSchool(sc)
        for (r in ripples) drawRipple(r)
        for (p in pads) drawPad(p)
        drawRaft()
        for (d in drips) {
            buf.add(d.x.toInt(), d.y.toInt(), pal.caps[0].gill, 0.8f)
            buf.add(d.x.toInt(), d.y.toInt() - 1, pal.caps[0].bright, 0.35f)
        }
    }

    private fun blink(phase: Float): Boolean = ((time + phase * 3f) % 5.3f) < 0.16f

    private fun drawMote(m: Mote) {
        val t = time
        when (m.kind) {
            1 -> {
                val b = max(0f, sin(t * 0.6f + m.phase)).let { it * it * it }
                buf.add(m.x.toInt(), m.y.toInt(), m.color, 0.25f + b)
                if (b > 0.1f) buf.glow(m.x, m.y, 4f, m.color, b * 0.45f * glowK)
            }
            else -> {
                val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * 1.1f + m.phase))
                val fade = if (m.life < 1f) m.life else 1f
                buf.add(m.x.toInt(), m.y.toInt(), m.color, tw * 0.85f * fade)
            }
        }
    }

    private fun drawMushroom(m: Mushroom) {
        val cc = pal.caps[m.tone]
        val dim = 0.5f + 0.5f * m.depth
        val sw = sin(time * 0.33f + m.phase) * m.sway + sin(time * 0.121f + m.phase * 2.3f) * m.sway * 0.6f
        val cx = m.cx + sw
        val cy = m.cy + abs(sw) * 0.15f
        val r = m.r
        // Seen from slightly below: a thin dome on top, a broad glowing gill disc underneath.
        val ryTop = max(1.5f, r * 0.26f)
        val ryU = max(1.5f, r * 0.30f)

        val top = floor(cy - ryTop).toInt()
        val bot = ceil(cy + ryU).toInt()
        val gills = 9f + r * 0.45f
        val seed = (m.phase * 1000f).toInt()
        for (yy in top..bot) {
            val dy = yy + 0.5f - cy
            val dome = dy <= 0f
            val q = dy / (if (dome) ryTop else ryU)
            if (q * q > 1f) continue
            val hw = r * sqrt(1f - q * q)
            val xs = (cx - hw).roundToInt()
            val xe = (cx + hw).roundToInt() - 1
            for (xx in xs..xe) {
                val dx = xx + 0.5f - cx
                val col = if (dome) {
                    when {
                        dy > -1f -> cc.bright
                        Noise.hash(xx - cx.toInt(), yy, seed) > 0.86f -> cc.gill // sparkle flecks on the cap
                        xx == xs || xx == xe -> cc.mid
                        else -> if (1f + q > 0.55f) cc.mid else cc.dark
                    }
                } else {
                    val nx = dx / r
                    val d = sqrt(nx * nx + q * q)
                    if (d > 0.9f) cc.mid
                    else if (d < 0.22f) cc.gill
                    else {
                        val ang = atan2(q, nx)
                        val rib = (floor(ang * gills / PI.toFloat() + 10f).toInt() and 1) == 0
                        val v = 1f - d * 0.75f
                        if (rib) Col.lerp(cc.bright, cc.gill, v) else Col.lerp(cc.mid, cc.bright, v)
                    }
                }
                buf.set(xx, yy, Col.lerp(fog, col, dim))
            }
        }

        // Stem drawn over the disc: it meets the gills at their centre. Pale and softly lit.
        val ctrlX = m.bx + (cx - m.bx) * 0.1f + sw * 0.3f
        val ctrlY = (m.by + cy) * 0.5f
        val len = hypot(cx - m.bx, cy - m.by)
        val steps = max(4, (len * 1.4f).toInt())
        val stem = Col.lerp(cc.stem, cc.bright, 0.25f)
        val stemLit = Col.lerp(cc.stem, cc.gill, 0.55f)
        val stemDark = Col.mul(cc.stem, 0.6f)
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val it1 = 1f - t
            val x = it1 * it1 * m.bx + 2f * it1 * t * ctrlX + t * t * cx
            val y = it1 * it1 * m.by + 2f * it1 * t * ctrlY + t * t * cy
            if (t > 0.98f) break
            val wd = m.stemW * (1f - 0.25f * t)
            val x0 = (x - wd * 0.5f).roundToInt()
            val x1 = max(x0, (x + wd * 0.5f).roundToInt() - 1)
            val light = (0.5f + 0.5f * t) * dim
            for (xx in x0..x1) {
                val base = when {
                    x1 > x0 && xx == x0 -> stemLit
                    x1 > x0 && xx == x1 -> stemDark
                    else -> stem
                }
                buf.set(xx, y.toInt(), Col.lerp(fog, base, light))
            }
        }
    }

    private fun drawJelly(j: Jelly) {
        if (j.alpha < 0.02f) return
        val cc = pal.caps[j.tone]
        val pulse = sin(time * 1.3f + j.phase)
        val rx = j.size * (1f + 0.12f * pulse)
        val ry = j.size * (0.85f - 0.1f * pulse)
        val a = j.alpha
        buf.glow(j.x, j.y, j.size * 3.2f, cc.glow, 0.3f * a * glowK)
        val top = floor(j.y - ry).toInt()
        val bottom = floor(j.y).toInt()
        for (yy in top..bottom) {
            val q = (yy + 0.5f - j.y) / ry
            if (q * q > 1f) continue
            val hw = rx * sqrt(1f - q * q)
            val xs = (j.x - hw).roundToInt(); val xe = (j.x + hw).roundToInt() - 1
            for (xx in xs..xe) {
                val edge = xx == xs || xx == xe || yy == top
                when {
                    yy == bottom -> buf.blend(xx, yy, cc.gill, 0.8f * a)
                    edge -> buf.blend(xx, yy, cc.bright, 0.65f * a)
                    else -> buf.blend(xx, yy, cc.mid, 0.35f * a)
                }
            }
        }
        val len = (j.size * 2.6f).toInt()
        for (s in 0 until 4) {
            val tx0 = j.x + (s - 1.5f) * rx * 0.5f
            for (n in 1..len) {
                val tx = tx0 + sin(time * 1.6f + n * 0.35f + s) * n * 0.12f
                buf.add(tx.toInt(), bottom + n, cc.bright, a * (1f - n / (len + 1f)) * 0.55f)
            }
        }
    }

    private fun drawSprite(rows: Array<String>, x0: Int, y0: Int, closed: Boolean, alpha: Float) {
        val last = rows.size - 1
        for (ry in rows.indices) {
            val row = rows[ry]
            for (rx in row.indices) {
                val ch = row[rx]
                if (ch == '.') continue
                val col = if (ch == 'o') {
                    if (closed) SPIRIT_SHADE else SPIRIT_EYE
                } else if (rx == row.length - 1 || ry == last) SPIRIT_SHADE else SPIRIT_BODY
                buf.blend(x0 + rx, y0 + ry, col, alpha)
            }
        }
    }

    private fun reflect() {
        val t = time
        val amp = 0.35f + ripplesK * 1.8f
        val sxOff = (t * 2.2f).toInt()
        val syOff = (t * 1.3f).toInt()
        val thr = 0.36f + ripplesK * 0.08f
        for (d in 0 until wh) {
            val y = wl + d
            val df = d / wh.toFloat()
            var sy = wl - 1 - (d * 0.85f).toInt()
            if (sy < 0) sy = 0
            val a2 = amp * (0.5f + df * 2.2f)
            val shift = (sin(d * 0.5f - t * 1.25f) * a2 + sin(d * 0.17f + t * 0.6f) * a2 * 0.6f).roundToInt()
            val bright = (0.55f + 0.12f * sin(d * 0.9f - t * 0.8f)) * (1f - df * 0.45f)
            val base = waterBase[d]
            val row = y * w
            val src = sy * w
            val st = ((d + syOff) and 63) * 128
            for (x in 0 until w) {
                val n = streak[st + ((x + sxOff) and 127)]
                if (n < thr) {
                    px[row + x] = base
                    continue
                }
                var sx = x + shift
                if (sx < 0) sx = 0 else if (sx >= w) sx = w - 1
                val c = px[src + sx]
                // Only light reflects: dark rock vanishes, glows leave long shimmering streaks.
                val lum = max((c shr 16) and 255, max((c shr 8) and 255, c and 255)) / 255f
                val k2 = lum * lum * 1.6f
                px[row + x] = if (k2 < 0.02f) base else Col.add(base, c, (if (n < thr + 0.07f) 0.5f else 1f) * bright * k2)
            }
        }
        // Little shimmering dashes on the surface.
        val dash = pal.caps[0].bright
        for (s in shimmer) {
            val b = sin(t * s.speed + s.phase)
            if (b < 0.35f) continue
            val x = (s.x + sin(t * 0.2f + s.phase) * 2f).toInt()
            val len = 1 + ((b - 0.35f) * 5f).toInt()
            for (i in 0 until len) buf.add(x + i, s.y.toInt(), dash, (b - 0.3f) * 0.55f)
        }
    }

    private fun drawAxolotl(a: Axolotl) {
        if (!a.placed) return
        val kk = k.coerceAtLeast(0.8f) * 2.5f
        val body = Col.lerp(pal.caps[0].mid, pal.caps[0].bright, 0.35f)
        val belly = Col.lerp(pal.caps[0].bright, pal.caps[0].gill, 0.4f)
        val edge = pal.caps[0].dark
        val spot = pal.caps[1].bright
        val hx = a.xs[0]; val hy = a.ys[0]
        var dx = a.xs[0] - a.xs[1]; var dy = a.ys[0] - a.ys[1]
        val dl = max(0.0001f, hypot(dx, dy)); dx /= dl; dy /= dl
        val pxp = -dy; val pyp = dx

        buf.glow(a.xs[3], a.ys[3], 16f * kk, pal.caps[0].glow, 0.22f * glowK, squash = 0.6f)
        for (s in Axolotl.N - 1 downTo 0) buf.fillCircle(a.xs[s], a.ys[s], Axolotl.PROFILE[s] * kk + 0.8f, edge, 0.55f)
        for (s in Axolotl.N - 1 downTo 0) buf.fillCircle(a.xs[s], a.ys[s], Axolotl.PROFILE[s] * kk, body, 0.72f)
        for (s in Axolotl.N - 1 downTo 0) buf.fillCircle(a.xs[s] - pxp * 0.4f * kk, a.ys[s] - pyp * 0.4f * kk, Axolotl.PROFILE[s] * kk * 0.45f, belly, 0.35f)
        // Glowing spots along the spine.
        for (s in 2 until Axolotl.N - 2 step 2) {
            buf.add(a.xs[s].toInt(), a.ys[s].toInt(), spot, 0.9f)
            buf.add((a.xs[s] + pxp * 1.2f * kk).toInt(), (a.ys[s] + pyp * 1.2f * kk).toInt(), spot, 0.6f)
        }
        // Legs
        for (s in intArrayOf(3, 8)) {
            val sw = sin(time * 1.6f + s) * 1.5f * kk
            for (side in intArrayOf(-1, 1)) {
                val r0 = Axolotl.PROFILE[s] * kk
                val bx = a.xs[s] + pxp * side * r0; val by = a.ys[s] + pyp * side * r0
                buf.line(bx, by, bx + pxp * side * 2.2f * kk - dx * sw, by + pyp * side * 2.2f * kk - dy * sw, body, 0.7f)
            }
        }
        // Feathery gills
        val fl = sin(time * 1.4f) * 0.7f
        for (side in intArrayOf(-1, 1)) for (g in 0..2) {
            val bx = hx + pxp * side * 2.2f * kk - dx * (0.4f + g * 0.9f) * kk
            val by = hy + pyp * side * 2.2f * kk - dy * (0.4f + g * 0.9f) * kk
            buf.line(bx, by, bx + pxp * side * (2.6f + fl) * kk - dx * 1.8f * kk, by + pyp * side * (2.6f + fl) * kk - dy * 1.8f * kk, spot, 0.8f, additive = true)
        }
        val eye = Col.opaque(0x0A0E24)
        buf.set((hx + dx * 1.4f * kk + pxp * 1.3f * kk).toInt(), (hy + dy * 1.4f * kk + pyp * 1.3f * kk).toInt(), eye)
        buf.set((hx + dx * 1.4f * kk - pxp * 1.3f * kk).toInt(), (hy + dy * 1.4f * kk - pyp * 1.3f * kk).toInt(), eye)
    }

    private fun drawSchool(sc: School) {
        val col = if (sc.tone == 1) pal.caps[1].bright else pal.caps[0].gill
        val t = time
        fun cx(tt: Float) = lx(0.5f + 0.38f * sin(tt * 0.06f * sc.speed + sc.ph))
        fun cy(tt: Float) = wl + wh * (0.3f + 0.45f * (0.5f + 0.5f * sin(tt * 0.047f * sc.speed + sc.ph2)))
        val c0x = cx(t); val c0y = cy(t)
        val c1x = cx(t - 0.4f); val c1y = cy(t - 0.4f)
        buf.glow(c0x, c0y, 10f * k.coerceAtLeast(0.8f), col, 0.08f * glowK)
        for (i in 0 until sc.n) {
            val rr = (3f + (i % 3) * 2.2f) * k.coerceAtLeast(0.8f)
            val a0 = i * TAU / sc.n + t * 0.5f * sc.dir
            val a1 = i * TAU / sc.n + (t - 0.4f) * 0.5f * sc.dir
            val hx = c0x + cos(a0) * rr; val hy = c0y + sin(a0) * rr * 0.45f
            val tx = c1x + cos(a1) * rr; val ty = c1y + sin(a1) * rr * 0.45f
            var ddx = hx - tx; var ddy = hy - ty
            val dl = max(0.0001f, hypot(ddx, ddy)); ddx /= dl; ddy /= dl
            buf.add(hx.toInt(), hy.toInt(), col, 0.9f)
            buf.add((hx - ddx * 1.2f).toInt(), (hy - ddy * 1.2f).toInt(), col, 0.4f)
        }
    }

    private fun drawRipple(r: Ripple) {
        val rad = r.age * r.speed
        val life = r.age / r.life
        val a = (1f - life).let { it * it } * 0.55f
        val df = ((r.y - wl) / wh).coerceIn(0f, 1f)
        val flat = 0.2f + 0.22f * df
        ring(r.x, r.y, rad, flat, pal.caps[0].bright, a)
        if (rad > 4f) ring(r.x, r.y, rad * 0.55f, flat, pal.caps[0].bright, a * 0.5f)
    }

    private fun ring(cx: Float, cy: Float, rad: Float, flat: Float, c: Int, a: Float) {
        if (rad < 0.5f) { buf.add(cx.toInt(), cy.toInt(), c, a); return }
        val n = max(12, (rad * 5f).toInt())
        for (i in 0 until n) {
            val ang = i * TAU / n
            buf.add(floor(cx + cos(ang) * rad).toInt(), floor(cy + sin(ang) * rad * flat).toInt(), c, a)
        }
    }

    private fun drawPad(p: Pad) {
        val cc = pal.caps[p.tone]
        val cy = p.y + sin(time * 0.45f + p.phase) * 0.6f
        val ry = max(1f, p.rx * p.flat)
        if (p.ring) {
            val pulse = 0.5f + 0.2f * sin(time * 0.5f + p.phase)
            ring(p.x, cy, p.rx, p.flat, cc.glow, pulse * glowK * 0.8f)
            ring(p.x, cy, p.rx * 0.62f, p.flat, cc.bright, pulse * 0.35f * glowK)
            return
        }
        val fill = Col.mul(cc.dark, 0.7f)
        val stripe = Col.lerp(cc.dark, cc.mid, 0.55f)
        val fleck = Col.lerp(cc.mid, cc.bright, 0.5f)
        val top = floor(cy - ry).toInt(); val bot = ceil(cy + ry).toInt()
        val seed = (p.phase * 997f).toInt()
        for (yy in top..bot) {
            val dy = (yy + 0.5f - cy) / ry
            if (dy * dy > 1f) continue
            val hw = p.rx * sqrt(1f - dy * dy)
            val xs = (p.x - hw).roundToInt(); val xe = (p.x + hw).roundToInt() - 1
            for (xx in xs..xe) {
                val dx = (xx + 0.5f - p.x) / p.rx
                val d = sqrt(dx * dx + dy * dy)
                if (d > 0.15f) {
                    var da = abs(atan2(dy, dx) - p.notch)
                    if (da > PI) da = TAU - da
                    if (da < 0.22f) continue
                }
                val edgeRow = yy == top || xx == xs || xx == xe
                val col = when {
                    edgeRow && dy < 0.2f -> cc.bright
                    edgeRow || d > 0.9f -> cc.mid
                    Noise.hash(xx - p.x.toInt(), yy - top, seed) > 0.93f -> fleck
                    ((yy - top) and 1) == 0 -> stripe
                    else -> fill
                }
                buf.set(xx, yy, col)
            }
        }
    }

    private fun drawRaft() {
        val t = time
        val bob = sin(t * 0.6f) * 0.8f
        val cx = raftX + sin(t * 0.07f) * unit * 0.02f
        val top = (raftY + bob).roundToInt()
        val hw = raftW * 0.5f
        val flicker = 0.85f + 0.09f * sin(t * 6.1f) + 0.06f * sin(t * 11.7f + 1.3f)

        // Curved lantern pole rising from the bow, lantern hanging off its tip.
        val poleBase = cx - hw * 0.62f
        val poleH = unit * 0.12f
        var tipX = poleBase; var tipY = top.toFloat()
        val poleSteps = poleH.toInt()
        for (i in 0..poleSteps) {
            val f = i / poleSteps.toFloat()
            tipX = poleBase + f * f * hw * 0.22f
            tipY = top - f * poleH
        }
        val lanX = tipX.roundToInt() + 1
        val lanY = tipY.roundToInt() + 2 + (sin(t * 0.9f) * 0.5f).roundToInt()

        buf.glow(lanX + 0.5f, lanY + 2f, unit * 0.13f, LANTERN_GLOW, 0.42f * flicker * glowK, squash = 0.85f)
        // Lantern light trailing across the water.
        for (s in 1..20) {
            val yy = top + 5 + s * 2
            if (yy >= h) break
            val xx = lanX + sin(yy * 0.6f - t * 2.2f) * 1.4f
            val a = (1f - s / 21f) * 0.3f * flicker
            buf.add(xx.toInt(), yy, LANTERN_GLOW, a)
            buf.add(xx.toInt() + 1, yy, LANTERN_GLOW, a * 0.6f)
        }
        // Hull reflection
        for (row in 0..2) {
            val yy = top + 5 + row
            val half = hw * (0.85f - row * 0.15f)
            val sh = (sin(yy * 0.7f - t * 1.6f) * 1.2f).roundToInt()
            for (x in (cx - half).roundToInt()..(cx + half).roundToInt()) buf.blend(x + sh, yy, WOOD_DARK, 0.45f - row * 0.12f)
        }
        // Boat hull: rounded underside, curled prow and stern.
        for (row in 0..4) {
            val f = row / 4f
            val half = hw * (1f - f * f * 0.45f)
            val xs = (cx - half).roundToInt(); val xe = (cx + half).roundToInt()
            val base = when (row) { 0 -> WOOD_HI; 1 -> WOOD_MID; 2 -> WOOD_MID; else -> WOOD_DARK }
            for (x in xs..xe) {
                val near = 1f - (abs(x - lanX) / (hw * 1.3f)).coerceIn(0f, 1f)
                val c = if (row == 2 && (x - xs) % 7 == 3) WOOD_DARK else Col.add(base, LANTERN_GLOW, near * 0.2f * flicker)
                buf.set(x, top + row, c)
            }
        }
        val endL = (cx - hw).roundToInt(); val endR = (cx + hw).roundToInt()
        buf.set(endL, top - 1, WOOD_MID); buf.set(endL, top - 2, WOOD_HI); buf.set(endL + 1, top - 3, WOOD_HI)
        buf.set(endR, top - 1, WOOD_MID); buf.set(endR, top - 2, WOOD_MID); buf.set(endR - 1, top - 3, WOOD_MID)
        // Pole
        for (i in 0..poleSteps) {
            val f = i / poleSteps.toFloat()
            buf.set((poleBase + f * f * hw * 0.22f).roundToInt(), (top - f * poleH).roundToInt(), POLE)
        }
        buf.set(lanX, lanY - 1, POLE)
        // Lantern: dark cap, glowing pale body
        buf.set(lanX - 1, lanY, LANTERN_CAP); buf.set(lanX, lanY, LANTERN_CAP); buf.set(lanX + 1, lanY, LANTERN_CAP)
        for (yy in 1..3) for (xx in -1..1) buf.set(lanX + xx, lanY + yy, if (xx == 0 || yy == 2) LANTERN_CORE else LANTERN_BODY)
        buf.set(lanX, lanY + 4, LANTERN_CAP)
        buf.glow(lanX + 0.5f, lanY + 2.5f, 5f, LANTERN_CORE, 0.5f * flicker)

        if (raftSpirits >= 1) {
            val sx = (cx - hw * 0.2f).roundToInt()
            buf.glow(sx + 2.5f, top - 3f, 8f, SPIRIT_GLOW, 0.18f)
            drawSprite(SIT, sx, top - SIT.size, blink(0.3f), 1f)
        }
        if (raftSpirits >= 2) {
            val sx = (cx + hw * 0.45f).roundToInt()
            buf.glow(sx + 2.5f, top - 4f, 8f, SPIRIT_GLOW, 0.18f)
            drawSprite(STAND, sx, top - STAND.size, blink(1.9f), 1f)
        }
    }

    companion object {
        private val SIT = arrayOf("#...#", "#####", "#o#o#", "#####", "#####")
        private val STAND = arrayOf("#...#", "#####", "#o#o#", "#####", "#####", "#####", ".#.#.")
        private val FLOAT_A = arrayOf("#...#", "#####", "#o#o#", "#####", "#####", "#.#.#")
        private val FLOAT_B = arrayOf("#...#", "#####", "#o#o#", "#####", "#####", ".#.#.")
        private val SPIRIT_BODY = Col.opaque(0xE8EEFF)
        private val SPIRIT_SHADE = Col.opaque(0xAEBBE0)
        private val SPIRIT_EYE = Col.opaque(0x141A38)
        private val SPIRIT_GLOW = Col.opaque(0xBFD4FF)
        private val AXO_BODY = Col.opaque(0xF7C4E0)
        private val AXO_SPOT = Col.opaque(0xE8A6D2)
        private val AXO_OUTLINE = Col.opaque(0x8A4C86)
        private val AXO_GILL = Col.opaque(0xFF4FC4)
        private val AXO_GLOW = Col.opaque(0xFF7AD0)
        private val AXO_EYE = Col.opaque(0x201030)
        private val WOOD_HI = Col.opaque(0x9A6A3A)
        private val WOOD_MID = Col.opaque(0x6A4226)
        private val WOOD_DARK = Col.opaque(0x3A2216)
        private val POLE = Col.opaque(0x5A3A22)
        private val LANTERN_CAP = Col.opaque(0x3A2A1A)
        private val LANTERN_BODY = Col.opaque(0xFFE6B8)
        private val LANTERN_CORE = Col.opaque(0xFFF6DA)
        private val LANTERN_GLOW = Col.opaque(0xFFA448)
    }
}

private class Mushroom(
    val bx: Float, val by: Float, val cx: Float, val cy: Float, val r: Float, val stemW: Float,
    val tone: Int, val depth: Float, val phase: Float, val sway: Float,
)

private class Glint(val x: Float, val y: Float, val phase: Float, val color: Int)

private class Pad(
    val x: Float, val y: Float, val rx: Float, val flat: Float, val tone: Int, val ring: Boolean,
    val phase: Float, val notch: Float,
)

private class Ripple(val x: Float, val y: Float, var age: Float, val life: Float, val speed: Float)

private class Drip(val x: Float, var y: Float, var vy: Float, val target: Float)

/** kind 0 = spore, 1 = firefly (vx = heading, vy = speed), 2 = violet spore. */
private class Mote(
    var x: Float, var y: Float, var vx: Float, var vy: Float, val kind: Int, val phase: Float,
    var life: Float, val color: Int,
)

private class Jelly(var x: Float, var y: Float, val size: Float, val tone: Int, val phase: Float) {
    var alpha = 0f
}

private class Spirit(val ax: Float, val ay: Float, val phase: Float) {
    var x = ax; var y = ay; var alpha = 0f
}

private class Axolotl(val ph: Float, val ph2: Float, val speed: Float) {
    val xs = FloatArray(N)
    val ys = FloatArray(N)
    var placed = false
    var surfaceTimer = 6f

    companion object {
        const val N = 16
        val PROFILE = floatArrayOf(2.4f, 2.2f, 1.9f, 1.9f, 2.0f, 2.0f, 1.9f, 1.7f, 1.5f, 1.3f, 1.1f, 0.9f, 0.75f, 0.6f, 0.5f, 0.4f)
    }
}

private class School(val n: Int, val ph: Float, val ph2: Float, val speed: Float, val dir: Float, val tone: Int)

private class Shimmer(val x: Float, val y: Float, val phase: Float, val speed: Float)
