package com.grotto.sanctuary.scene

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Opaque ARGB colour helpers. Every colour written to a [PixelBuffer] must be opaque. */
object Col {
    fun opaque(hex: Int): Int = hex or 0xFF000000.toInt()

    fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    fun lerp(a: Int, b: Int, t: Float): Int {
        val ar = (a shr 16) and 255; val ag = (a shr 8) and 255; val ab = a and 255
        val br = (b shr 16) and 255; val bg = (b shr 8) and 255; val bb = b and 255
        return rgb(ar + ((br - ar) * t).toInt(), ag + ((bg - ag) * t).toInt(), ab + ((bb - ab) * t).toInt())
    }

    fun mul(c: Int, f: Float): Int =
        rgb((((c shr 16) and 255) * f).toInt(), (((c shr 8) and 255) * f).toInt(), ((c and 255) * f).toInt())

    /** Additive light: base + c * k. */
    fun add(base: Int, c: Int, k: Float): Int = rgb(
        ((base shr 16) and 255) + (((c shr 16) and 255) * k).toInt(),
        ((base shr 8) and 255) + (((c shr 8) and 255) * k).toInt(),
        (base and 255) + ((c and 255) * k).toInt(),
    )
}

/** 4x4 ordered dithering, the backbone of the chunky pixel look. */
object Dither {
    private val M = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

    fun at(x: Int, y: Int): Float = (M[((y and 3) shl 2) or (x and 3)] + 0.5f) / 16f

    /** Quantise v (0..1) into [levels] steps with ordered dithering. */
    fun level(v: Float, levels: Int, x: Int, y: Int): Int =
        floor(v * (levels - 1) + at(x, y)).toInt().coerceIn(0, levels - 1)
}

object Noise {
    fun hash(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 144269504
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 16777215f
    }

    fun value(x: Float, y: Float, seed: Int, periodX: Int = 0, periodY: Int = 0): Float {
        val xf = floor(x); val yf = floor(y)
        var x0 = xf.toInt(); var y0 = yf.toInt()
        val fx = x - xf; val fy = y - yf
        var x1 = x0 + 1; var y1 = y0 + 1
        if (periodX > 0) { x0 = Math.floorMod(x0, periodX); x1 = Math.floorMod(x1, periodX) }
        if (periodY > 0) { y0 = Math.floorMod(y0, periodY); y1 = Math.floorMod(y1, periodY) }
        val sx = fx * fx * (3f - 2f * fx)
        val sy = fy * fy * (3f - 2f * fy)
        val a = hash(x0, y0, seed); val b = hash(x1, y0, seed)
        val c = hash(x0, y1, seed); val d = hash(x1, y1, seed)
        return a + (b - a) * sx + (c - a) * sy + (a - b - c + d) * sx * sy
    }

    fun fbm(x: Float, y: Float, octaves: Int, seed: Int): Float {
        var sum = 0f; var amp = 0.5f; var f = 1f; var norm = 0f
        for (i in 0 until octaves) {
            sum += value(x * f, y * f, seed + i * 31) * amp
            norm += amp; amp *= 0.5f; f *= 2f
        }
        return sum / norm
    }
}

class PixelBuffer(val w: Int, val h: Int, val px: IntArray = IntArray(w * h)) {

    fun set(x: Int, y: Int, c: Int) {
        if (x >= 0 && y >= 0 && x < w && y < h) px[y * w + x] = c
    }

    fun blend(x: Int, y: Int, c: Int, a: Float) {
        if (x < 0 || y < 0 || x >= w || y >= h || a <= 0.004f) return
        val i = y * w + x
        px[i] = if (a >= 0.996f) c else Col.lerp(px[i], c, a)
    }

    fun add(x: Int, y: Int, c: Int, k: Float) {
        if (x < 0 || y < 0 || x >= w || y >= h || k <= 0.004f) return
        val i = y * w + x
        px[i] = Col.add(px[i], c, k)
    }

    fun fillCircle(cx: Float, cy: Float, r: Float, c: Int, a: Float = 1f) {
        val x0 = floor(cx - r).toInt(); val x1 = ceil(cx + r).toInt()
        val y0 = floor(cy - r).toInt(); val y1 = ceil(cy + r).toInt()
        val r2 = r * r
        for (y in y0..y1) {
            val dy = y + 0.5f - cy
            for (x in x0..x1) {
                val dx = x + 0.5f - cx
                if (dx * dx + dy * dy <= r2) blend(x, y, c, a)
            }
        }
    }

    fun line(x0: Float, y0: Float, x1: Float, y1: Float, c: Int, a: Float, additive: Boolean = false) {
        val dx = x1 - x0; val dy = y1 - y0
        val n = maxOf(1, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)).roundToInt())
        for (i in 0..n) {
            val t = i / n.toFloat()
            val x = floor(x0 + dx * t).toInt(); val y = floor(y0 + dy * t).toInt()
            if (additive) add(x, y, c, a) else blend(x, y, c, a)
        }
    }

    /**
     * Additive radial glow, quantised into a few dithered bands so it reads as pixel art
     * instead of a smooth airbrush. [squash] < 1 flattens it vertically.
     */
    fun glow(cx: Float, cy: Float, radius: Float, c: Int, strength: Float, squash: Float = 1f, levels: Int = 7) {
        if (strength <= 0.01f || radius < 1f) return
        val ry = radius * squash
        val x0 = maxOf(0, floor(cx - radius).toInt()); val x1 = minOf(w - 1, ceil(cx + radius).toInt())
        val y0 = maxOf(0, floor(cy - ry).toInt()); val y1 = minOf(h - 1, ceil(cy + ry).toInt())
        if (x0 > x1 || y0 > y1) return
        val invX = 1f / (radius * radius); val invY = 1f / (ry * ry)
        val cr = (c shr 16) and 255; val cg = (c shr 8) and 255; val cb = c and 255
        for (y in y0..y1) {
            val dy = y + 0.5f - cy
            val dyy = dy * dy * invY
            if (dyy >= 1f) continue
            val row = y * w
            for (x in x0..x1) {
                val dx = x + 0.5f - cx
                val d2 = dx * dx * invX + dyy
                if (d2 >= 1f) continue
                var f = 1f - d2
                f *= f
                val q = floor(f * strength * levels + Dither.at(x, y)) / levels
                if (q <= 0f) continue
                val i = row + x
                val p = px[i]
                px[i] = Col.rgb(
                    ((p shr 16) and 255) + (cr * q).toInt(),
                    ((p shr 8) and 255) + (cg * q).toInt(),
                    (p and 255) + (cb * q).toInt(),
                )
            }
        }
    }
}
